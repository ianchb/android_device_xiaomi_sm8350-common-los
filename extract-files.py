#!/usr/bin/env -S PYTHONPATH=../../../tools/extract-utils python3
#
# SPDX-FileCopyrightText: 2024 The LineageOS Project
# SPDX-License-Identifier: Apache-2.0
#

import hashlib
from pathlib import Path

from extract_utils.fixups_blob import (
    blob_fixup,
    blob_fixups_user_type,
)
from extract_utils.fixups_lib import (
    lib_fixups,
    lib_fixups_user_type,
)
from extract_utils.main import (
    ExtractUtils,
    ExtractUtilsModule,
)

namespace_imports = [
    'device/xiaomi/sm8350-common',
    'hardware/qcom-caf/sm8350',
    'hardware/qcom-caf/wlan',
    'hardware/xiaomi',
    'vendor/qcom/opensource/commonsys/display',
    'vendor/qcom/opensource/commonsys-intf/display',
    'vendor/qcom/opensource/dataservices',
    'vendor/qcom/opensource/display',
]


def lib_fixup_vendor_suffix(lib: str, partition: str, *args, **kwargs):
    return f'{lib}_{partition}' if partition == 'vendor' else None


lib_fixups: lib_fixups_user_type = {
    **lib_fixups,
    (
        'com.qualcomm.qti.dpm.api@1.0',
        'libmmosal',
        'vendor.qti.hardware.wifidisplaysession@1.0',
        'vendor.qti.imsrtpservice@3.0',
        'vendor.qti.diaghal@1.0',
        'vendor.xiaomi.hardware.misys@1.0',
        'vendor.xiaomi.hardware.misys@2.0',
        'vendor.xiaomi.hardware.misys@3.0',
        'vendor.xiaomi.hardware.misys@4.0',
    ): lib_fixup_vendor_suffix,
}


def fixup_bt_iso(ctx, file, file_path, **kwargs):
    path = Path(file_path)
    data = path.read_bytes()
    if file.dst.startswith('vendor/bin/'):
        # Redirect only the service's passthrough registration call.
        original = (b'_ZN7android8hardware40registerPassthroughServiceImplementation'
                    b'ERKNSt3__112basic_stringIcNS1_11char_traitsIcEENS1_9allocatorIcEEEES9_S9_')
        replacement = b'renoir_register_passthrough'.ljust(len(original), b'\0')
        digest = 'dfdd2cf4e6369a60d0fb808bca2df1d30e294386aa1e180bb7f82b2172c272ed'
        if replacement in data and original not in data:
            return
    else:
        # Accept the stock HAL, the UART-only fixup and the complete fixup.
        digest = hashlib.sha256(data).hexdigest()
        if digest == 'aebc10f32f47ce94001a4a617c2f89e02134e061dce19bee2461e95eafdb29f0':
            return
        if digest == '92df89de1ac02e16e3d9b9329ce54ff4c4946b159540e174a473871dabecc3f4':
            # UartController::OnDataReady inlines the H4 packet mask.
            data = data.replace(bytes.fromhex('c9 03 8a 52 08 21 c4 1a 49 02 a0 72'),
                                bytes.fromhex('c9 07 8a 52 08 21 c4 1a 49 02 a0 72'), 1)
        if hashlib.sha256(data).hexdigest() != '0017c33f6a995612b7f801f4427152d58930826e9f567c67f6bef15eca889cc2':
            raise ValueError(f'Unexpected QTI Bluetooth ABI: {file.dst}')

        # PacketBuff::AddBuffNode indexes this table by H4 type minus one.
        # ISO uses the ACL record layout (4-byte header, length at offset 2
        # with the upper two bits reserved and zero). Keep the H4 type 0x05.
        table = 0x2bf43
        patched = bytearray(data)
        patched[table + 5 - 1] = patched[table + 2 - 1]
        path.write_bytes(patched)
        return
    if hashlib.sha256(data).hexdigest() != digest or data.count(original) != 1:
        raise ValueError(f'Unexpected QTI Bluetooth ABI: {file.dst}')
    path.write_bytes(data.replace(original, replacement))


blob_fixups: blob_fixups_user_type = {
    'vendor/bin/hw/android.hardware.bluetooth@1.0-service-qti': blob_fixup()
        .call(fixup_bt_iso, need_tmp_dir=False)
        .add_needed('librenoir_bt_iso.so'),
    'vendor/lib64/hw/android.hardware.bluetooth@1.0-impl-qti.so': blob_fixup()
        .call(fixup_bt_iso, need_tmp_dir=False),
    'vendor/etc/init/netmgrd.rc': blob_fixup()
        .regex_replace(r'(?m)^    #Load rmnet_core driver\n', '')
        .regex_replace(r'(?m)^    exec [^\n]*/5\.4-gki[^\n]*\n', '')
        .regex_replace(r'(?m)^on property:persist\.vendor\.data\.perf_ko_load=[0-3]\n(?:    [^\n]*\n)*\n?', '')
        .regex_replace(r'(?m)^    exec [^\n]*modprobe[^\n]*rmnet_(?:ctl|core)[^\n]*\n', ''),
    'system/framework/WfdCommon.jar': blob_fixup()
        .apktool_patch('blob-patches/WfdCommon.patch'),
    'system_ext/lib64/libwfdservice.so': blob_fixup()
        .replace_needed('android.media.audio.common.types-V4-cpp.so', 'android.media.audio.common.types-V5-cpp.so'),
    'vendor/etc/init/vendor.xiaomi.hardware.citsensorservice@1.1-service.rc': blob_fixup()
        .add_line_if_missing('    task_profiles ServiceCapacityLow'),
    ('vendor/etc/media_lahaina/video_system_specs.json', 'vendor/etc/media_shima_v1/video_system_specs.json', 'vendor/etc/media_yupik_v1/video_system_specs.json'): blob_fixup()
        .regex_replace('"max_retry_alloc_output_timeout": 10000,', '"max_retry_alloc_output_timeout": 0,'),
    ('vendor/lib64/mediadrm/libwvdrmengine.so', 'vendor/lib64/libwvhidl.so'): blob_fixup()
        .add_needed('libcrypto_shim.so'),
    'vendor/lib64/android.hardware.secure_element@1.0-impl.so': blob_fixup()
        .remove_needed('android.hidl.base@1.0.so'),
    ('vendor/lib64/libdpps.so', 'vendor/lib64/liblearningmodule.so', 'vendor/lib64/libsnapdragoncolor-manager.so'): blob_fixup()
        .replace_needed('libtinyxml2.so', 'libtinyxml2-v34.so'),
    'vendor/lib64/libmisight.so': blob_fixup()
        .add_needed('libjsoncpp_shim.so'),
}  # fmt: skip

module = ExtractUtilsModule(
    'sm8350-common',
    'xiaomi',
    blob_fixups=blob_fixups,
    lib_fixups=lib_fixups,
    namespace_imports=namespace_imports,
)

if __name__ == '__main__':
    utils = ExtractUtils.device(module)
    utils.run()

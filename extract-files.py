#!/usr/bin/env -S PYTHONPATH=../../../tools/extract-utils python3
#
# SPDX-FileCopyrightText: 2024 The LineageOS Project
# SPDX-License-Identifier: Apache-2.0
#

import hashlib
from pathlib import Path
from zipfile import ZipFile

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
        'vendor.qti.qspmhal@1.0',
        'vendor.qti.hardware.iop@2.0',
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


def extract_misound_member(ctx, file, file_path, **kwargs):
    dest = Path(file_path)
    directory = 'lib/arm64-v8a' if dest.suffix == '.so' else 'assets'
    with ZipFile(dest) as apk:
        data = apk.read(f'{directory}/{dest.name}')
    dest.write_bytes(data)


blob_fixups: blob_fixups_user_type = {
    # Preserve the LHDC V5 version in the QTI session configuration.
    'vendor/lib/libbluetooth_audio_session_qti.so': blob_fixup()
        .sig_replace('03 28 05 d8 df e8 00 f0 02 15 17 19 01 20 15 e0', '04 28 05 d8 58 46 19 e0'),
    'vendor/lib/libbluetooth_audio_session_qti_2_1.so': blob_fixup()
        .sig_replace('03 28 05 d8 df e8 00 f0 02 15 17 19 01 20 15 e0', '04 28 05 d8 58 46 19 e0')
        .sig_replace('03 28 05 d8 df e8 00 f0 02 14 16 18 01 20 14 e0', '04 28 05 d8 38 46 18 e0')
        # Advertise 192 kHz for LHDC in the shared QTI 2.0/2.1 capability.
        .sig_replace('0f 00 00 00 01 08 03 01 03 20 01 00 00 00 00 00',
                     '2f 00 00 00 01 08 03 01 03 20 01 00 00 00 00 00')
        # Convert RATE_192000 to 192000 Hz in the two LHDC parsers.
        .sig_replace('00 95 06 20 be 49 be 4a bf 4b 79 44 7a 44 7b 44',
                     '20 2d 04 d1 4e f6 00 60 c0 f2 02 00 0a e0 0a e0')
        .sig_replace('00 95 06 20 b3 49 b3 4a b4 4b 79 44 7a 44 7b 44',
                     '20 2d 04 d1 4e f6 00 60 c0 f2 02 00 0a e0 0a e0')
        # Accept exactly one rate bit from the LHDC capability mask.
        .sig_replace('00 27 01 26 0e 42 02 d0 ff 07 07 d1 01 27 07 2e 02 d8 '
                     '76 00 8e 42 f5 d9 ff 07 47 d1',
                     '4e 1e 0e 42 0a d1 11 f0 2f 0f 07 d0 01 21 00 f0 4d b8 '
                     '76 00 8e 42 f5 d9 ff 07 47 d1')
        .sig_replace('00 27 01 26 0e 42 02 d0 ff 07 07 d1 01 27 07 2e 02 d8 '
                     '76 00 8e 42 f5 d9 ff 07 46 d1',
                     '4e 1e 0e 42 0a d1 11 f0 2f 0f 07 d0 01 21 00 f0 4c b8 '
                     '76 00 8e 42 f5 d9 ff 07 46 d1'),
    # Clear both QTI provider flags when audio_stream_open falls back to AOSP.
    'vendor/lib/btaudio_offload_if.so': blob_fixup()
        .sig_replace('2a 49 2b 4a 2b 4b 04 20 79 44 7a 44 7b 44 02 f0 22 eb',
                     '2a 49 79 44 4a 68 09 68 00 20 08 70 10 70 00 bf 00 bf')
        .sig_replace('89 e1 ff ff 8f dc ff ff e8 e1 ff ff 94 3c 00 00', 'd2 3c 00 00'),
    (
        'system_ext/etc/misound/1000hz.wav',
        'system_ext/etc/misound/2000hz.wav',
        'system_ext/etc/misound/250hz.wav',
        'system_ext/etc/misound/4000hz.wav',
        'system_ext/etc/misound/500hz.wav',
        'system_ext/etc/misound/8000hz.wav',
        'system_ext/etc/misound/NightFever220311.aac',
        'system_ext/etc/misound/RainyCity220311.aac',
        'system_ext/etc/misound/Trace220311.aac',
        'system_ext/lib64/libnative-lib.so',
    ): blob_fixup().call(extract_misound_member, need_tmp_dir=False),
    'vendor/etc/perf/perfboostsconfig.xml': blob_fixup().patch_file(
        'blob-patches/perfboostsconfig.xml.patch'
    ),
    'vendor/bin/hw/vendor.qti.hardware.perf@2.2-service': blob_fixup()
        .sig_replace('f9 ff ff d0 f8 03 04 aa fb 03 1f aa 39 03 15 91 07 00 00 14',
                     'f8 03 04 aa fb 03 1f aa 0b 00 00 14 e8 1b 01 b9 04 00 00 14')
        .sig_replace('bb 00 00 35 08 03 40 f9 08 79 7b b8 e8 1b 01 b9 f7 ff ff 17',
                     '08 03 40 f9 08 79 7b b8 9b fe ff 34 08 ff ff 34 82 12 ff 10')
        .sig_replace('1f aa e2 03 19 aa 14 0a',
                     '1f aa 1f 20 03 d5')
        .sig_replace('f7 ff ff d0 f3 03 02 aa f9 03 1f aa f7 02 15 91 07 00 00 14',
                     'f3 03 02 aa f9 03 1f aa 0b 00 00 14 e8 1b 01 b9 04 00 00 14')
        .sig_replace('eb c2 01 00 54 3f 07 00 71 20 ff ff 54 b9 00 00 35 68 02 40 f9 08 79 79 b8 e8 1b 01 b9 f7 ff ff 17 c0 00 80 52 e1 03 1f aa e2 03 17 aa 6d',
                     'eb c2 01 00 54 3f 07 00 71 20 ff ff 54 68 02 40 f9 08 79 79 b8 99 fe ff 34 08 ff ff 34 a2 fd fe 10')
        .sig_replace('1f aa e2 03 17 aa 6d 09',
                     '1f aa 1f 20 03 d5')
        .sig_replace('09 03 00 34 fa ff ff d0 fc 03 1f aa 5a 03 15 91 07 00 00 14',
                     '09 03 00 34 fc 03 1f aa 0b 00 00 14 e8 1b 01 b9 04 00 00 14')
        .sig_replace('bc 00 00 35 68 02 40 f9 08 79 7c b8 e8 1b 01 b9 f7 ff ff 17',
                     '68 02 40 f9 08 79 7c b8 9c fe ff 34 08 ff ff 34 a2 f3 fe 10')
        .sig_replace('1f aa e2 03 1a aa 1d 09',
                     '1f aa 1f 20 03 d5')
        # perfEvent carries caller IDs followed by a reserved slot and two event arguments.
        .sig_replace('f7 ff ff 90 f9 03 1f aa f7 02 15 91 07 00 00 14 68 02 40 f9 '
                     '08 79 79 b8 e8 17 01 b9 39 07 00 91 3f 43 29 eb c2 01 00 54 '
                     '3f 07 00 71 20 ff ff 54 b9 00 00 35 68 02 40 f9 08 79 79 b8 '
                     'e8 1b 01 b9 f7 ff ff 17 c0 00 80 52 e1 03 1f aa e2 03 17 aa '
                     '81 02 00 94 69 0a 40 b9 f1 ff ff 17',
                     '6a 02 40 f9 48 01 40 b9 e8 1b 01 b9 3f 09 00 71 63 02 00 54 '
                     '48 05 40 b9 e8 17 01 b9 3f 15 00 71 a1 00 00 54 48 ad 41 29 '
                     'e8 13 00 b9 eb 23 01 b9 0b 00 00 14 3f 0d 00 71 29 01 00 54 '
                     '42 20 fe 10 c0 00 80 52 e1 03 1f aa 1f 20 03 d5 1f 20 03 d5 '
                     '81 02 00 94 1f 20 03 d5 1f 20 03 d5'),
    'vendor/lib64/libqti-perfd.so': blob_fixup()
        .sig_replace('60 01 00 b0 00 80 3e 91 e1 c3 10 91 24 29 00 94 00 06 00 34',
                     'b8 00 00 35 c0 c3 16 10')
        .sig_replace('00 94 80 02 f8 37 df 0a',
                     '00 94 a0 17 f8 37')
        .sig_replace('54 60 01 00 90 00 a0 07 91 45',
                     '54 35 00 80 12 ae 00 00 14')
        .sig_replace('01 d1 01 34 00 d1 01 34',
                     '01 d1 01 d1 01')
        .sig_replace('83 ff ff b0 00 e4 00 6f 63 28 20 91',
                     '23 57 f9 30 00 e4 00 6f 64 0e 40 b9')
        .sig_replace('80 52 64 00 80 52 ff e3',
                     '80 52 65 00 80 52')
        .sig_replace('f7 ff 97 83 ff ff 90 00 e4 00 6f 63 28 20 91 e0 03 00',
                     'f7 ff 97 a3 4d f9 30 00 e4 00 6f 64 0e 40 b9')
        .sig_replace('b9 e0 03 00 91 c1 12 80 52 c2 12 80 52 e4 03 1f 2a ff e3 08 f8 e0 83 03 ad e0 83 02 ad e0',
                     'b9 e0 03 00 91 c1 12 80 52 c2 12 80 52 e5 03 1f 2a')
        .sig_replace('fd f6 ff 97 83 ff ff 90 00 e4 00 6f 63 28 20 91 e0 03 00 91',
                     'fd f6 ff 97 63 43 f9 30 00 e4 00 6f 64 0e 40 b9')
        .sig_replace('b9 e0 03 00 91 c1 12 80 52 c2 12 80 52 24 00 80 52 ff e3 08 f8 e0 83 03 ad e0 83 02 ad e0',
                     'b9 e0 03 00 91 c1 12 80 52 c2 12 80 52 25 00 80 52'),
    'vendor/etc/init/vendor.qti.hardware.perf@2.2-service.rc': blob_fixup()
        .regex_replace(r'(?m)^    group root readproc oem_2907$', '    group root readproc oem_2907 oem_2920'),
    'vendor/etc/lm/AdaptLaunchFeature.xml': blob_fixup().patch_file(
        'blob-patches/AdaptLaunchFeature.xml.patch'
    ),
    'vendor/lib64/libadaptlaunch.so': blob_fixup()
        .sig_replace('40 b9 1f 05 00 71 a1 00',
                     '40 b9 1f 95 01 71'),
    'vendor/lib64/liblmutils-ns.so': blob_fixup()
        .binary_regex_replace(b'TASKSTATS\x00', b'SYSSTATS\x00\x00')
        .binary_regex_replace(b'nla_memcpy\x00', b'lms_memcpy\x00')
        .sig_replace('df 04 00 71 c0 05 00 54 df 1c 00 71 60 01 00 54 df 0c 00 71',
                     'df 10 00 71 c0 05 00 54 df 0c 00 71 60 01 00 54 df 04 00 71')
        .sig_replace('17 01 80 52 3a 00 80 52 39 00 80 52',
                     '77 00 80 52 3a 00 80 52 59 00 80 52')
        .sig_replace('f8 00 80 52 77 00 80 52',
                     '58 00 80 52 37 00 80 52')
        .sig_replace('00 14 77 00 80 52 59 00',
                     '00 14 37 00 80 52')
        .add_needed('librenoir_lmstats.so'),
    'vendor/lib64/libgplaf.so': blob_fixup()
        .binary_regex_replace(b'__addtf3\x00', b'lmaddtf3\x00')
        .binary_regex_replace(b'__floatditf\x00', b'lmfloatditf\x00')
        .binary_regex_replace(b'__lttf2\x00', b'lmlttf2\x00')
        .binary_regex_replace(b'__multf3\x00', b'lmmultf3\x00')
        .add_needed('librenoir_gplaf_builtins.so'),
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
    'system_ext/etc/init/wfdservice.rc': blob_fixup()
        .regex_replace(r'(?ms)^service wfdservice64 .*?(?=^on property:)', '')
        .regex_replace(r'(?m)^    (start|stop) wfdservice64$', r'    \1 wfdservice')
        .regex_replace(r'(?m)^service wfdservice /system_ext/bin/wfdservice$(?!\n    interface aidl wfdservice)', r'\g<0>\n    interface aidl wfdservice'),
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

// SPDX-License-Identifier: Apache-2.0
#define LOG_TAG "RenoirIsoHci"
#include "CigParameters.h"
#include "IsoFrame.h"

#include <android/hardware/bluetooth/1.1/IBluetoothHci.h>
#include <android/hardware/bluetooth/1.1/IBluetoothHciCallbacks.h>
#include <cstring>
#include <dlfcn.h>
#include <hidl/LegacySupport.h>
#include <log/log.h>
#include <mutex>

#define QTI_PACKETIZER "_ZN7android8hardware9bluetooth4V1_014implementation13HciPacketizer11OnDataReadyEi13HciPacketType"

namespace {
namespace bt = android::hardware::bluetooth;
using android::hardware::Return;
using android::hardware::Void;
using android::sp;
using Packet = android::hardware::hidl_vec<uint8_t>;
using Callback = bt::V1_1::IBluetoothHciCallbacks;
constexpr int kIso = 5;

void* implementation() {
    static void* handle = dlopen("/vendor/lib64/hw/android.hardware.bluetooth@1.0-impl-qti.so",
                                 RTLD_NOW | RTLD_LOCAL);
    return handle;
}

using Packetizer = void (*)(void*, int, int);
Packetizer originalPacketizer() {
    static auto fn = reinterpret_cast<Packetizer>(dlsym(implementation(), QTI_PACKETIZER));
    return fn;
}

std::mutex rxLock;
sp<Callback> receiver;
renoir::IsoFrame frame;

void setReceiver(const sp<Callback>& cb) {
    std::lock_guard lock(rxLock);
    receiver = cb;
    frame.reset();
}

using Send = void (*)(void*, int, const Packet&);
class IsoHci final : public bt::V1_1::IBluetoothHci {
    sp<bt::V1_0::IBluetoothHci> legacy;
    Send send;

  public:
    IsoHci(bt::V1_0::IBluetoothHci* hci, Send tx) : legacy(hci), send(tx) {}

    Return<void> initialize(const sp<bt::V1_0::IBluetoothHciCallbacks>& cb) override {
        setReceiver(nullptr);
        return legacy->initialize(cb);
    }
    Return<void> initialize_1_1(const sp<Callback>& cb) override {
        setReceiver(cb);
        auto status = legacy->initialize(cb);
        if (!status.isOk()) setReceiver(nullptr);
        return status;
    }
    Return<void> sendHciCommand(const Packet& p) override {
        if (!renoir::needsPlaybackInterval(p.data(), p.size())) return legacy->sendHciCommand(p);
        Packet adjusted = p;
        memcpy(adjusted.data() + 7, p.data() + 4, 3);
        return legacy->sendHciCommand(adjusted);
    }
    Return<void> sendAclData(const Packet& p) override { return legacy->sendAclData(p); }
    Return<void> sendScoData(const Packet& p) override { return legacy->sendScoData(p); }
    Return<void> sendIsoData(const Packet& p) override {
        if (p.size() >= renoir::kHeader && p.size() == renoir::frameSize(p.data())) {
            send(legacy.get(), kIso, p);
        } else {
            ALOGE("Invalid ISO packet length %zu", p.size());
        }
        return Void();
    }
    Return<void> close() override {
        setReceiver(nullptr);
        return legacy->close();
    }
};
}  // namespace

extern "C" void onData(void*, int, int) asm(QTI_PACKETIZER);
extern "C" void onData(void* packetizer, int fd, int type) {
    if (type != kIso) {
        originalPacketizer()(packetizer, fd, type);
        return;
    }
    Packet packet;
    sp<Callback> cb;
    {
        std::lock_guard lock(rxLock);
        auto result = frame.readFrom(fd);
        if (result == renoir::IsoFrame::Result::Partial) return;
        // QTI UART controller stores the current H4 type at +0x208
        // and the packetizer at +0x210. Resume reading H4 indicators.
        uint32_t idle = 0;
        memcpy(static_cast<uint8_t*>(packetizer) - 8, &idle, sizeof(idle));
        if (result == renoir::IsoFrame::Result::Complete && receiver) {
            cb = receiver;
            packet.resize(frame.size());
            memcpy(packet.data(), frame.data(), frame.size());
        }
        frame.reset();
    }
    if (cb && !cb->isoDataReceived(packet).isOk()) ALOGE("ISO callback failed");
}

extern "C" android::status_t renoir_register_passthrough(
        const std::string& iface, const std::string& expected, const std::string& instance) {
    if (iface != bt::V1_0::IBluetoothHci::descriptor) {
        return android::hardware::registerPassthroughServiceImplementation(iface, expected, instance);
    }
    if (!implementation()) {
        ALOGE("Cannot load QTI HCI: %s", dlerror());
        return android::NO_INIT;
    }
    using Fetch = bt::V1_0::IBluetoothHci* (*)(const char*);
    auto fetch = reinterpret_cast<Fetch>(dlsym(implementation(), "HIDL_FETCH_IBluetoothHci"));
    auto tx = reinterpret_cast<Send>(dlsym(implementation(),
        "_ZN7android8hardware9bluetooth4V1_014implementation12BluetoothHci20sendDataToControllerE13HciPacketTypeRKNS0_8hidl_vecIhEE"));
    if (!fetch || !tx || !originalPacketizer() || originalPacketizer() == onData) {
        ALOGE("QTI HCI ABI mismatch");
        return android::NO_INIT;
    }
    auto* hci = fetch(instance.c_str());
    if (!hci) return android::NO_INIT;
    return sp<IsoHci>::make(hci, tx)->registerAsService(instance);
}

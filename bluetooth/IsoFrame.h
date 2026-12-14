// SPDX-License-Identifier: Apache-2.0
#pragma once

#include <array>
#include <cerrno>
#include <cstdint>
#include <unistd.h>

namespace renoir {
constexpr size_t kHeader = 4;
constexpr size_t kLengthMask = 0x3fff;

inline size_t frameSize(const uint8_t* p) {
    return kHeader + ((p[2] | (p[3] << 8)) & kLengthMask);
}

// The QTI watcher handles IBS and all other H4 types. Leave the next
// packet's indicator in the fd, even when multiple packets are queued.
class IsoFrame {
    std::array<uint8_t, kHeader + kLengthMask> bytes_{};
    size_t used_ = 0;

  public:
    enum class Result { Partial, Complete, Error };
    Result readFrom(int fd) {
        size_t end = used_ < kHeader ? kHeader : frameSize(bytes_.data());
        ssize_t n;
        do {
            n = read(fd, bytes_.data() + used_, end - used_);
        } while (n < 0 && errno == EINTR);
        if (n < 0 && (errno == EAGAIN || errno == EWOULDBLOCK)) return Result::Partial;
        if (n <= 0) return Result::Error;
        used_ += n;
        if (used_ < kHeader || used_ < frameSize(bytes_.data())) return Result::Partial;
        return Result::Complete;
    }
    const uint8_t* data() const { return bytes_.data(); }
    size_t size() const { return used_; }
    void reset() { used_ = 0; }
};
}  // namespace renoir

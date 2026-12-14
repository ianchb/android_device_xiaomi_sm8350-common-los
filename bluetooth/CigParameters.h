// SPDX-License-Identifier: Apache-2.0
#pragma once

#include <cstddef>
#include <cstdint>

namespace renoir {
// QCA6490 rejects a zero P-to-C SDU interval even for playback-only CISes.
// HCI command bytes here exclude the H4 indicator.
inline bool needsPlaybackInterval(const uint8_t* p, size_t size) {
    constexpr size_t firstCis = 18;
    constexpr size_t cisSize = 9;
    if (size < firstCis || p[0] != 0x62 || p[1] != 0x20 || p[2] != size - 3 ||
        size != firstCis + p[17] * cisSize || !(p[4] | p[5] | p[6]) ||
        (p[7] | p[8] | p[9])) {
        return false;
    }
    bool playback = false;
    for (size_t i = firstCis; i < size; i += cisSize) {
        if (p[i + 3] || p[i + 4]) return false;  // Max_SDU_P_To_C
        playback |= (p[i + 1] || p[i + 2]);
    }
    return playback;
}
}  // namespace renoir

// SPDX-License-Identifier: Apache-2.0
#include <stdint.h>

struct attr {
    uint16_t length, type;
    unsigned char payload[];
};

// Convert Qualcomm SYSSTATS v2 replies to the layout expected by StatsProvider.
int lms_memcpy(void *dst, const struct attr *attr, int size) {
    if (attr->type == 4 && size == 296 && attr->length == 292) {
        uint64_t mem[36];
        __builtin_memcpy(mem, attr->payload, sizeof(mem));
        uint64_t old[37] = {
            1, mem[0], mem[7], mem[1], mem[3], mem[4], mem[5], mem[2],
            mem[6], mem[9], mem[10], mem[11], mem[12], mem[8],
        };
        __builtin_memcpy(old + 14, mem + 13, 23 * sizeof(uint64_t));
        __builtin_memcpy(dst, old, sizeof(old));
        return sizeof(old);
    }
    if ((attr->type == 1 || attr->type == 3) && size == 152 && attr->length == 156) {
        const unsigned char *task = attr->payload;
        uint16_t version = 2;
        unsigned char *out = dst;
        __builtin_memcpy(out, &version, sizeof(version));
        __builtin_memcpy(out + 2, task + 72, 2); // oom_score
        __builtin_memcpy(out + 4, task + 76, 4); // pid
        __builtin_memcpy(out + 8, task, 72); // RSS and CPU counters
        __builtin_memcpy(out + 80, task + 80, 72);
        return size;
    }
    return 0;
}

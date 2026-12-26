/* The matrix product with ARM's dot product instructions; built for processors that have them. */
#include "sense.h"
#if defined(__aarch64__)
#include <arm_neon.h>

void sense_dot_sdot(const int8_t *w, const int8_t *x, const float *scale, const float *ws, const float *bias,
                    float *y, int tokens, int in, int out, int from, int to)
{
    const int chunks = in / 4;
    for (int g = from; g < to; g++) {
        for (int t = 0; t < tokens; t += 4) {
            const int8_t *wp = w + (size_t)g * chunks * 32, *xp = x + (size_t)t / 4 * chunks * 16;
            int32x4_t a0 = vdupq_n_s32(0), a1 = a0, b0 = a0, b1 = a0, c0 = a0, c1 = a0, d0 = a0, d1 = a0;
            for (int k = 0; k < chunks; k++, wp += 32, xp += 16) {
                const int8x16_t lo = vld1q_s8(wp), hi = vld1q_s8(wp + 16), v = vld1q_s8(xp);
                a0 = vdotq_laneq_s32(a0, lo, v, 0); a1 = vdotq_laneq_s32(a1, hi, v, 0);
                b0 = vdotq_laneq_s32(b0, lo, v, 1); b1 = vdotq_laneq_s32(b1, hi, v, 1);
                c0 = vdotq_laneq_s32(c0, lo, v, 2); c1 = vdotq_laneq_s32(c1, hi, v, 2);
                d0 = vdotq_laneq_s32(d0, lo, v, 3); d1 = vdotq_laneq_s32(d1, hi, v, 3);
            }
            const float32x4_t s0 = vld1q_f32(ws + g * 8), s1 = vld1q_f32(ws + g * 8 + 4);
            const float32x4_t e0 = vld1q_f32(bias + g * 8), e1 = vld1q_f32(bias + g * 8 + 4);
            const int32x4_t sums[4][2] = {{a0, a1}, {b0, b1}, {c0, c1}, {d0, d1}};
            for (int r = 0; r < 4; r++) {
                float *to_y = y + (size_t)(t + r) * out + g * 8;
                vst1q_f32(to_y, vfmaq_f32(e0, vcvtq_f32_s32(sums[r][0]), vmulq_n_f32(s0, scale[t + r])));
                vst1q_f32(to_y + 4, vfmaq_f32(e1, vcvtq_f32_s32(sums[r][1]), vmulq_n_f32(s1, scale[t + r])));
            }
        }
    }
}
#endif

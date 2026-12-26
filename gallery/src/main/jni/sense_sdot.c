/* The matrix product with ARM's dot product instructions; built for processors that have them. */
#include "sense.h"
#if defined(__aarch64__)
#include <arm_neon.h>

void sense_dot_sdot(const uint8_t *w, const int8_t *x, const float *sx, float *y, int tokens, int in, int out, int from, int to)
{
    const int runs = in / RUN;
    for (int g = from; g < to; g++) {
        for (int t = 0; t < tokens; t += 4) {
            const uint8_t *wp = w + (size_t)g * runs * BLOCK;
            const int8_t *xp = x + (size_t)t / 4 * (in / 4) * 16;
            float32x4_t f[4][2];
            for (int r = 0; r < 4; r++) f[r][0] = f[r][1] = vdupq_n_f32(0);
            for (int run = 0; run < runs; run++, wp += BLOCK) {
                int32x4_t a0 = vdupq_n_s32(0), a1 = a0, b0 = a0, b1 = a0, c0 = a0, c1 = a0, d0 = a0, d1 = a0;
                for (int k = 0; k < RUN / 4; k++, xp += 16) {
                    const int8x16_t both = vreinterpretq_s8_u8(vld1q_u8(wp + k * 16)), v = vld1q_s8(xp);
                    const int8x16_t lo = vshrq_n_s8(vshlq_n_s8(both, 4), 4), hi = vshrq_n_s8(both, 4);
                    a0 = vdotq_laneq_s32(a0, lo, v, 0); a1 = vdotq_laneq_s32(a1, hi, v, 0);
                    b0 = vdotq_laneq_s32(b0, lo, v, 1); b1 = vdotq_laneq_s32(b1, hi, v, 1);
                    c0 = vdotq_laneq_s32(c0, lo, v, 2); c1 = vdotq_laneq_s32(c1, hi, v, 2);
                    d0 = vdotq_laneq_s32(d0, lo, v, 3); d1 = vdotq_laneq_s32(d1, hi, v, 3);
                }
                const float16x8_t half = vreinterpretq_f16_u8(vld1q_u8(wp + 256));
                const float32x4_t s0 = vcvt_f32_f16(vget_low_f16(half)), s1 = vcvt_f32_f16(vget_high_f16(half));
                const int32x4_t sums[4][2] = {{a0, a1}, {b0, b1}, {c0, c1}, {d0, d1}};
                for (int r = 0; r < 4; r++) {
                    const float k = sx[(size_t)(t + r) * runs + run];
                    f[r][0] = vfmaq_f32(f[r][0], vcvtq_f32_s32(sums[r][0]), vmulq_n_f32(s0, k));
                    f[r][1] = vfmaq_f32(f[r][1], vcvtq_f32_s32(sums[r][1]), vmulq_n_f32(s1, k));
                }
            }
            for (int r = 0; r < 4; r++) {
                float *to_y = y + (size_t)(t + r) * out + g * 8;
                vst1q_f32(to_y, f[r][0]);
                vst1q_f32(to_y + 4, f[r][1]);
            }
        }
    }
}
#endif

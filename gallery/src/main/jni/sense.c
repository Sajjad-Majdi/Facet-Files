/*
 * A small engine for one net: EmbeddingGemma 2, a picture tower of 16 layers and a word tower of 24, that put
 * photos and questions into the same 768 numbers. The weights of the layers are 4 bits, one scale for every
 * run of 64, and are used where they lie in the mapped file; each token of a layer's source is brought to
 * 8 bits, again with one scale for every run of 64.
 */
#include <math.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdlib.h>
#include <string.h>
#if defined(__aarch64__)
#include <arm_neon.h>
#include <sys/auxv.h>
#elif defined(__x86_64__)
#include <immintrin.h>
#endif
#include "sense.h"

typedef float f8 __attribute__((ext_vector_type(8), aligned(4)));
typedef int i8x __attribute__((ext_vector_type(8), aligned(4)));

#define SEEING 16
#define READING 24
#define ROWS 632                /* patches, rounded up to fours */
#define WORDS (TOKENS + 16)     /* the most the word side gets */
#define SEE_HEADS 12
#define SEE_PER 64
#define READ_HEADS 4

typedef struct { const uint8_t *w; int in, out; } Lin;
typedef struct { const float *scale; const int8_t *w; int in, out; } Plain;
typedef struct { const float *in, *q, *k, *after, *before, *last; Lin qm, km, vm, om, gate, up, down; } Seen;
typedef struct {
    const float *in, *q, *k, *after, *before, *last, *ple_norm, *scalar;
    Lin qm, km, vm, om, gate, up, down, ple_gate, ple_out;
    int head, kv_heads;
} Read;

struct Sense {
    Plain patch, bridge;
    const uint16_t *pos_x, *pos_y;
    Seen see[SEEING];
    const float *table_scale, *ple_each, *text_norm;
    const uint8_t *table;
    Lin ple, project;
    Read read[READING];
    int words;
    Dot dot;

    /* the workers */
    pthread_t thread[8];
    int threads, stop, round, open, busy, parts, step;
    atomic_int next;
    void (*job)(void *, int, int);
    void *arg;
    pthread_mutex_t lock;
    pthread_cond_t wake, done;

    /* room for one layer, the largest there is */
    float *x, *y, *z, *q, *k, *v, *mixed, *mixed_wide, *ple_all, *sx;
    int8_t *packed;
};

/* ---- the workers: a job is [parts] pieces, taken a few at a time ---- */

/* Takes pieces of the open job until none is left: a strong core takes more of them than a weak one. */
static void take_part(Sense *s)
{
    void (*const job)(void *, int, int) = s->job;
    void *const arg = s->arg;
    const int parts = s->parts, step = s->step;
    for (;;) {
        const int from = atomic_fetch_add(&s->next, step);
        if (from >= parts) return;
        job(arg, from, from + step < parts ? from + step : parts);
    }
}

static void *work(void *arg)
{
    Sense *s = arg;
    int seen = 0;
    pthread_mutex_lock(&s->lock);
    for (;;) {
        while (!s->stop && s->round == seen) pthread_cond_wait(&s->wake, &s->lock);
        if (s->stop) break;
        seen = s->round;
        if (!s->open) continue; /* it came too late: the others have done it */
        s->busy++;
        pthread_mutex_unlock(&s->lock);
        take_part(s);
        pthread_mutex_lock(&s->lock);
        if (--s->busy == 0) pthread_cond_signal(&s->done);
    }
    pthread_mutex_unlock(&s->lock);
    return 0;
}

static void run(Sense *s, int parts, void (*job)(void *, int, int), void *arg)
{
    if (s->threads < 2 || parts < 2) { job(arg, 0, parts); return; }
    pthread_mutex_lock(&s->lock);
    s->job = job;
    s->arg = arg;
    s->parts = parts;
    s->step = parts / (s->threads * 6) > 1 ? parts / (s->threads * 6) : 1;
    atomic_store(&s->next, 0);
    s->open = 1;
    s->round++;
    pthread_cond_broadcast(&s->wake);
    pthread_mutex_unlock(&s->lock);
    take_part(s); /* the caller works too */
    pthread_mutex_lock(&s->lock);
    s->open = 0;
    /* only those that began are waited for, not one the phone has not woken yet */
    while (s->busy) pthread_cond_wait(&s->done, &s->lock);
    pthread_mutex_unlock(&s->lock);
}

/* ---- the matrix product, for processors without the dot product instructions ---- */

#if defined(__aarch64__)
static void dot_plain(const uint8_t *w, const int8_t *x, const float *sx, float *y, int tokens, int in, int out, int from, int to)
{
    const int runs = in / RUN;
    for (int g = from; g < to; g++) {
        for (int t = 0; t < tokens; t++) {
            const uint8_t *wp = w + (size_t)g * runs * BLOCK;
            const int8_t *xp = x + (size_t)t / 4 * (in / 4) * 16 + (t % 4) * 4;
            float32x4_t fa = vdupq_n_f32(0), fb = fa;
            for (int run = 0; run < runs; run++, wp += BLOCK) {
                int32x4_t a = vdupq_n_s32(0), b = a;
                for (int k = 0; k < RUN / 4; k++, xp += 16) {
                    int32_t four;
                    memcpy(&four, xp, 4);
                    const int8x8_t v = vreinterpret_s8_s32(vdup_n_s32(four));
                    const int8x16_t both = vreinterpretq_s8_u8(vld1q_u8(wp + k * 16));
                    const int8x16_t lo = vshrq_n_s8(vshlq_n_s8(both, 4), 4), hi = vshrq_n_s8(both, 4);
                    a = vaddq_s32(a, vpaddq_s32(vpaddlq_s16(vmull_s8(vget_low_s8(lo), v)), vpaddlq_s16(vmull_s8(vget_high_s8(lo), v))));
                    b = vaddq_s32(b, vpaddq_s32(vpaddlq_s16(vmull_s8(vget_low_s8(hi), v)), vpaddlq_s16(vmull_s8(vget_high_s8(hi), v))));
                }
                const float16x8_t half = vreinterpretq_f16_u8(vld1q_u8(wp + 256));
                const float k = sx[(size_t)t * runs + run];
                fa = vfmaq_f32(fa, vcvtq_f32_s32(a), vmulq_n_f32(vcvt_f32_f16(vget_low_f16(half)), k));
                fb = vfmaq_f32(fb, vcvtq_f32_s32(b), vmulq_n_f32(vcvt_f32_f16(vget_high_f16(half)), k));
            }
            vst1q_f32(y + (size_t)t * out + g * 8, fa);
            vst1q_f32(y + (size_t)t * out + g * 8 + 4, fb);
        }
    }
}
#elif defined(__x86_64__)
/* for the emulator, and to check the net on a computer */
__attribute__((target("avx2,fma,f16c"))) static void dot_avx(const uint8_t *w, const int8_t *x, const float *sx, float *y,
                                                             int tokens, int in, int out, int from, int to)
{
    const int runs = in / RUN;
    const __m256i ones = _mm256_set1_epi16(1);
    const __m128i low = _mm_set1_epi8(15), eight = _mm_set1_epi8(8);
    for (int g = from; g < to; g++) {
        for (int t = 0; t < tokens; t += 4) {
            const uint8_t *wp = w + (size_t)g * runs * BLOCK;
            const int8_t *xp = x + (size_t)t / 4 * (in / 4) * 16;
            __m256 f[4] = {_mm256_setzero_ps(), _mm256_setzero_ps(), _mm256_setzero_ps(), _mm256_setzero_ps()};
            for (int run = 0; run < runs; run++, wp += BLOCK) {
                __m256i a = _mm256_setzero_si256(), b = a, c = a, d = a;
                for (int k = 0; k < RUN / 4; k++, xp += 16) {
                    const __m128i both = _mm_loadu_si128((const __m128i *)(wp + k * 16));
                    const __m128i lo = _mm_sub_epi8(_mm_xor_si128(_mm_and_si128(both, low), eight), eight);
                    const __m128i hi = _mm_sub_epi8(_mm_xor_si128(_mm_and_si128(_mm_srli_epi16(both, 4), low), eight), eight);
                    const __m256i v = _mm256_set_m128i(hi, lo);
                    int32_t four[4];
                    memcpy(four, xp, 16);
#define ONE(acc, i) { const __m256i s = _mm256_set1_epi32(four[i]); \
    acc = _mm256_add_epi32(acc, _mm256_madd_epi16(_mm256_maddubs_epi16(_mm256_abs_epi8(s), _mm256_sign_epi8(v, s)), ones)); }
                    ONE(a, 0) ONE(b, 1) ONE(c, 2) ONE(d, 3)
#undef ONE
                }
                const __m256 scale = _mm256_cvtph_ps(_mm_loadu_si128((const __m128i *)(wp + 256)));
                const __m256i sums[4] = {a, b, c, d};
                for (int r = 0; r < 4; r++)
                    f[r] = _mm256_fmadd_ps(_mm256_cvtepi32_ps(sums[r]), _mm256_mul_ps(scale, _mm256_set1_ps(sx[(size_t)(t + r) * runs + run])), f[r]);
            }
            for (int r = 0; r < 4; r++) _mm256_storeu_ps(y + (size_t)(t + r) * out + g * 8, f[r]);
        }
    }
}
#endif

/* ---- layers ---- */

typedef struct { Sense *s; const Lin *l; const float *x; float *y; int tokens; } Product;

static void quantize(void *arg, int from, int to)
{
    Product *p = arg;
    const int in = p->l->in, chunks = in / 4, runs = in / RUN;
    for (int t = from; t < to; t++) {
        const float *x = p->x + (size_t)t * in;
        int8_t bytes[4096];
        for (int r = 0; r < runs; r++) {
            float most = 0;
            for (int i = 0; i < RUN; i++) most = fmaxf(most, fabsf(x[r * RUN + i]));
            p->s->sx[(size_t)t * runs + r] = most / 127;
            const float k = most > 0 ? 127 / most : 0;
            for (int i = 0; i < RUN; i++) {
                const float v = x[r * RUN + i] * k;
                bytes[r * RUN + i] = (int8_t)(v + (v < 0 ? -.5f : .5f));
            }
        }
        int8_t *to_x = p->s->packed + (size_t)t / 4 * chunks * 16 + (t % 4) * 4;
        for (int c = 0; c < chunks; c++) memcpy(to_x + c * 16, bytes + c * 4, 4);
    }
}

static void product(void *arg, int from, int to)
{
    Product *p = arg;
    p->s->dot(p->l->w, p->s->packed, p->s->sx, p->y, p->tokens, p->l->in, p->l->out, from, to);
}

/* y = x * weights, for [tokens] rows. The rows are taken in fours: x and y must have room for that. */
static void linear(Sense *s, const Lin *l, float *x, float *y, int tokens)
{
    const int four = (tokens + 3) & ~3;
    memset(x + (size_t)tokens * l->in, 0, (size_t)(four - tokens) * l->in * sizeof(float));
    Product p = {s, l, x, y, four};
    run(s, four, quantize, &p);
    run(s, l->out / 8, product, &p);
}

static inline float sum8(f8 v)
{
    return v[0] + v[1] + v[2] + v[3] + v[4] + v[5] + v[6] + v[7];
}

/* the two small layers whose weights have 8 bits, worked out in floats */
typedef struct { const Plain *l; const float *x; float *y; } Straight;

static void straight_rows(void *arg, int from, int to)
{
    const Straight *a = arg;
    const int in = a->l->in, out = a->l->out;
    for (int t = from; t < to; t++) {
        const float *x = a->x + (size_t)t * in;
        for (int r = 0; r < out; r++) {
            const int8_t *w = a->l->w + (size_t)r * in;
            f8 sum = 0;
            for (int i = 0; i < in; i += 8) {
                typedef int8_t b8 __attribute__((ext_vector_type(8), aligned(1)));
                sum += __builtin_convertvector(*(const b8 *)(w + i), f8) * *(const f8 *)(x + i);
            }
            a->y[(size_t)t * out + r] = sum8(sum) * a->l->scale[r];
        }
    }
}

static void straight(Sense *s, const Plain *l, const float *x, float *y, int tokens)
{
    Straight a = {l, x, y};
    run(s, tokens, straight_rows, &a);
}

/* root mean square norm of rows of [wide]; [w] may be null */
static void norm(const float *w, const float *x, float *y, int tokens, int wide)
{
    for (int t = 0; t < tokens; t++, x += wide, y += wide) {
        float square = 0;
        for (int i = 0; i < wide; i++) square += x[i] * x[i];
        const float k = 1 / sqrtf(square / wide + 1e-6f);
        if (w) for (int i = 0; i < wide; i++) y[i] = x[i] * k * w[i];
        else for (int i = 0; i < wide; i++) y[i] = x[i] * k;
    }
}

static inline f8 fast_exp(f8 v)
{
    v = __builtin_elementwise_max(v, (f8)-87.f);
    v = __builtin_elementwise_min(v, (f8)87.f);
    const f8 a = v * 1.44269504088896341f;
    const f8 whole = __builtin_elementwise_floor(a + .5f);
    const f8 r = a - whole;
    const f8 poly = 1 + r * (0.6931472f + r * (0.2402265f + r * (0.0555041f + r * (0.0096181f + r * 0.0013333f))));
    const i8x power = (__builtin_convertvector(whole, i8x) + 127) << 23;
    return poly * (f8)power;
}

typedef struct { float *y; const float *by; } Gelu;

/* y = gelu(y) * by, gelu as 0.5 x (1 + tanh(sqrt(2/pi) (x + 0.044715 x^3))), the form the net was trained with */
static void gelu(void *arg, int from, int to)
{
    const Gelu *g = arg;
    for (size_t i = (size_t)from * 8; i < (size_t)to * 8; i += 8) {
        const f8 x = *(const f8 *)(g->y + i);
        const f8 z = 0.7978845608f * (x + 0.044715f * x * x * x);
        /* (1 + tanh z) / 2 = 1 / (1 + exp(-2z)) */
        *(f8 *)(g->y + i) = x / (1 + fast_exp(-2 * z)) * *(const f8 *)(g->by + i);
    }
}

static void add(float *to, const float *what, size_t n)
{
    for (size_t i = 0; i < n; i++) to[i] += what[i];
}

/*
 * Attention of every token to every token. q: [n][heads * per], k and v: [n][kv * per]; out: [n][heads * per].
 * There is no 1 / sqrt(per): q and k are normed, the net was trained without it.
 */
typedef struct { const float *q, *k, *v; float *out; int n, heads, kv, per; } Attend;

static void attend(void *arg, int from, int to)
{
    const Attend *a = arg;
    const int n = a->n, per = a->per, eights = (n + 7) & ~7;
    float *keys = calloc((size_t)eights * per, sizeof(float)); /* [per][eights] */
    float *values = malloc((size_t)n * per * sizeof(float));
    float *w = malloc((size_t)eights * 4 * sizeof(float));
    for (int h = from; h < to; h++) {
        const int of = h / (a->heads / a->kv);
        for (int i = 0; i < n; i++) {
            for (int c = 0; c < per; c++) keys[(size_t)c * eights + i] = a->k[(size_t)i * a->kv * per + of * per + c];
            memcpy(values + (size_t)i * per, a->v + (size_t)i * a->kv * per + of * per, per * sizeof(float));
        }
        for (int t = 0; t < n; t += 4) {
            const float *q[4];
            for (int r = 0; r < 4; r++) q[r] = a->q + (size_t)(t + r < n ? t + r : n - 1) * a->heads * per + h * per;
            for (int i = 0; i < eights; i += 8) {
                f8 s0 = 0, s1 = 0, s2 = 0, s3 = 0;
                for (int c = 0; c < per; c++) {
                    const f8 key = *(const f8 *)(keys + (size_t)c * eights + i);
                    s0 += key * q[0][c];
                    s1 += key * q[1][c];
                    s2 += key * q[2][c];
                    s3 += key * q[3][c];
                }
                *(f8 *)(w + i) = s0;
                *(f8 *)(w + eights + i) = s1;
                *(f8 *)(w + 2 * eights + i) = s2;
                *(f8 *)(w + 3 * eights + i) = s3;
            }
            for (int r = 0; r < 4 && t + r < n; r++) {
                float *row = w + (size_t)r * eights;
                float top = -1e30f;
                for (int i = 0; i < n; i++) top = fmaxf(top, row[i]);
                for (int i = n; i < eights; i++) row[i] = -1e30f;
                f8 totals = 0;
                for (int i = 0; i < eights; i += 8) {
                    f8 e = fast_exp(*(const f8 *)(row + i) - top);
                    for (int j = n - i; j < 8; j++) e[j] = 0;
                    totals += e;
                    *(f8 *)(row + i) = e;
                }
                const float total = sum8(totals);
                f8 out[512 / 8] = {0};
                for (int i = 0; i < n; i++) {
                    const float share = row[i] / total;
                    for (int c = 0; c < per / 8; c++) out[c] += share * *(const f8 *)(values + (size_t)i * per + c * 8);
                }
                memcpy(a->out + (size_t)(t + r) * a->heads * per + h * per, out, per * sizeof(float));
            }
        }
    }
    free(keys);
    free(values);
    free(w);
}

/* turns the pairs (a[i], b[i]) by the angles whose cosines and sines are c and s */
static void turn(float *a, float *b, const float *c, const float *s, int n)
{
    for (int i = 0; i < n; i++) {
        const float x = a[i], y = b[i];
        a[i] = x * c[i] - y * s[i];
        b[i] = y * c[i] + x * s[i];
    }
}

static float half_to_float(uint16_t h)
{
    const uint32_t sign = (uint32_t)(h & 0x8000) << 16, e = h >> 10 & 31, m = h & 1023;
    union { uint32_t u; float f; } v;
    if (e == 0) { v.f = (float)m / 16777216; v.u |= sign; }
    else v.u = sign | ((e == 31 ? 255 : e + 112) << 23) | (m << 13);
    return v.f;
}

static void unit(float *v)
{
    float square = 0;
    for (int i = 0; i < WIDE; i++) square += v[i] * v[i];
    const float k = 1 / sqrtf(square + 1e-12f);
    for (int i = 0; i < WIDE; i++) v[i] *= k;
}

/*
 * The size the picture is brought to: its own shape, sides in steps of 48 (3 patches), at most PATCHES patches.
 */
static void fit(int w, int h, int *tw, int *th)
{
    const double k = sqrt((double)PATCHES * 256 / ((double)w * h));
    *th = (int)(k * h / 48) * 48;
    *tw = (int)(k * w / 48) * 48;
    const int most = PATCHES / 9 * 48;
    if (*th == 0) { *th = 48; *tw = w / h * 48 < most ? w / h * 48 : most; }
    if (*tw == 0) { *tw = 48; *th = h / w * 48 < most ? h / w * 48 : most; }
}

/* Every pixel of the new size the mean of the area it stands for, as -1..1, patch after patch. */
static void squeeze(const uint32_t *argb, int w, int h, int tw, int th, float *patches)
{
    const double sx = (double)w / tw, sy = (double)h / th;
    const int across = tw / 16;
    for (int y = 0; y < th; y++) {
        const double top = y * sy, bottom = top + sy;
        for (int x = 0; x < tw; x++) {
            const double left = x * sx, right = left + sx;
            double sum[3] = {0, 0, 0}, area = 0;
            for (int j = (int)top; j < h && j < bottom; j++) {
                const double up = fmin(bottom, j + 1) - fmax(top, j);
                for (int i = (int)left; i < w && i < right; i++) {
                    const double a = up * (fmin(right, i + 1) - fmax(left, i));
                    const uint32_t c = argb[(size_t)j * w + i];
                    sum[0] += a * (c >> 16 & 255);
                    sum[1] += a * (c >> 8 & 255);
                    sum[2] += a * (c & 255);
                    area += a;
                }
            }
            float *to = patches + ((size_t)(y / 16) * across + x / 16) * WIDE + ((y % 16) * 16 + x % 16) * 3;
            for (int c = 0; c < 3; c++) to[c] = (float)(sum[c] / area / 127.5 - 1);
        }
    }
}

/* the picture tower; leaves the soft tokens, TEXT numbers each, in [soft] and returns how many */
static int look(Sense *s, const uint32_t *argb, int w, int h, float *soft)
{
    int tw, th;
    fit(w, h, &tw, &th);
    const int across = tw / 16, down = th / 16, n = across * down;
    squeeze(argb, w, h, tw, th, s->y);
    straight(s, &s->patch, s->y, s->x, n);
    for (int t = 0; t < n; t++) {
        const uint16_t *px = s->pos_x + (size_t)(t % across) * WIDE, *py = s->pos_y + (size_t)(t / across) * WIDE;
        for (int i = 0; i < WIDE; i++) s->x[(size_t)t * WIDE + i] += half_to_float(px[i]) + half_to_float(py[i]);
    }

    /* turns of q and k by the place in the picture: the first half of a head by the column, the second by the row */
    float (*cs)[2][16] = malloc((size_t)(across > down ? across : down) * sizeof(*cs));
    for (int p = 0; p < (across > down ? across : down); p++)
        for (int i = 0; i < 16; i++) {
            const float angle = p * powf(100, -i / 16.f);
            cs[p][0][i] = cosf(angle);
            cs[p][1][i] = sinf(angle);
        }

    const Seen *l = s->see;
    for (int layer = 0; layer < SEEING; layer++, l++) {
        norm(l->in, s->x, s->y, n, WIDE);
        linear(s, &l->qm, s->y, s->q, n);
        linear(s, &l->km, s->y, s->k, n);
        linear(s, &l->vm, s->y, s->v, n);
        norm(l->q, s->q, s->q, n * SEE_HEADS, SEE_PER);
        norm(l->k, s->k, s->k, n * SEE_HEADS, SEE_PER);
        norm(0, s->v, s->v, n * SEE_HEADS, SEE_PER);
        for (int t = 0; t < n; t++) {
            const int x = t % across, y = t / across;
            for (int head = 0; head < SEE_HEADS; head++)
                for (int m = 0; m < 2; m++) {
                    float *at = (m ? s->k : s->q) + ((size_t)t * SEE_HEADS + head) * SEE_PER;
                    turn(at, at + 16, cs[x][0], cs[x][1], 16);
                    turn(at + 32, at + 48, cs[y][0], cs[y][1], 16);
                }
        }
        Attend a = {s->q, s->k, s->v, s->mixed, n, SEE_HEADS, SEE_HEADS, SEE_PER};
        run(s, SEE_HEADS, attend, &a);
        linear(s, &l->om, s->mixed, s->y, n);
        norm(l->after, s->y, s->y, n, WIDE);
        add(s->x, s->y, (size_t)n * WIDE);

        norm(l->before, s->x, s->y, n, WIDE);
        linear(s, &l->gate, s->y, s->z, n);
        linear(s, &l->up, s->y, s->mixed_wide, n);
        Gelu g = {s->z, s->mixed_wide};
        run(s, n * l->up.out / 8, gelu, &g);
        linear(s, &l->down, s->z, s->y, n);
        norm(l->last, s->y, s->y, n, WIDE);
        add(s->x, s->y, (size_t)n * WIDE);
    }
    free(cs);

    /* every 3 x 3 patches become one soft token */
    const int wide = across / 3, out = wide * (down / 3);
    memset(s->y, 0, (size_t)out * WIDE * sizeof(float));
    for (int t = 0; t < n; t++)
        add(s->y + (size_t)((t % across) / 3 + wide * (t / across / 3)) * WIDE, s->x + (size_t)t * WIDE, WIDE);
    norm(0, s->y, s->y, out, WIDE);
    straight(s, &s->bridge, s->y, soft, out);
    return out;
}

/* the word tower over [n] rows of TEXT numbers in s->x; leaves the answer in [out] */
static void read_over(Sense *s, int n, float *out)
{
    /* what every layer gets of the token itself */
    linear(s, &s->ple, s->x, s->ple_all, n);
    for (size_t i = 0; i < (size_t)n * READING * TEXT; i++) s->ple_all[i] *= 0.044194173824159216f; /* 1 / sqrt(512) */
    norm(s->ple_each, s->ple_all, s->ple_all, n * READING, TEXT);

    const Read *l = s->read;
    for (int layer = 0; layer < READING; layer++, l++) {
        const int head = l->head, half = head / 2, q_wide = READ_HEADS * head, kv_wide = l->kv_heads * head;
        norm(l->in, s->x, s->y, n, TEXT);
        linear(s, &l->qm, s->y, s->q, n);
        linear(s, &l->km, s->y, s->k, n);
        linear(s, &l->vm, s->y, s->v, n);
        norm(l->q, s->q, s->q, n * READ_HEADS, head);
        norm(l->k, s->k, s->k, n * l->kv_heads, head);
        norm(0, s->v, s->v, n * l->kv_heads, head);
        /* every sixth layer looks at the whole text and turns by another base */
        const float base = layer % 6 == 5 ? 1000000 : 10000;
        for (int t = 1; t < n; t++) {
            float c[256], w[256];
            for (int i = 0; i < half; i++) {
                const float angle = t * powf(base, -2.f * i / head);
                c[i] = cosf(angle);
                w[i] = sinf(angle);
            }
            for (int h = 0; h < READ_HEADS; h++) {
                float *at = s->q + (size_t)t * q_wide + h * head;
                turn(at, at + half, c, w, half);
            }
            for (int h = 0; h < l->kv_heads; h++) {
                float *at = s->k + (size_t)t * kv_wide + h * head;
                turn(at, at + half, c, w, half);
            }
        }
        Attend a = {s->q, s->k, s->v, s->mixed, n, READ_HEADS, l->kv_heads, head};
        run(s, READ_HEADS, attend, &a);
        linear(s, &l->om, s->mixed, s->y, n);
        norm(l->after, s->y, s->y, n, TEXT);
        add(s->x, s->y, (size_t)n * TEXT);

        norm(l->before, s->x, s->y, n, TEXT);
        linear(s, &l->gate, s->y, s->z, n);
        linear(s, &l->up, s->y, s->mixed_wide, n);
        Gelu g = {s->z, s->mixed_wide};
        run(s, n * l->up.out / 8, gelu, &g);
        linear(s, &l->down, s->z, s->y, n);
        norm(l->last, s->y, s->y, n, TEXT);
        add(s->x, s->y, (size_t)n * TEXT);

        linear(s, &l->ple_gate, s->x, s->z, n);
        float *mine = s->mixed_wide;
        for (int t = 0; t < n; t++) memcpy(mine + (size_t)t * TEXT, s->ple_all + ((size_t)t * READING + layer) * TEXT, TEXT * sizeof(float));
        Gelu p = {s->z, mine};
        run(s, n * TEXT / 8, gelu, &p);
        linear(s, &l->ple_out, s->z, s->y, n);
        norm(l->ple_norm, s->y, s->y, n, TEXT);
        add(s->x, s->y, (size_t)n * TEXT);
        for (size_t i = 0; i < (size_t)n * TEXT; i++) s->x[i] *= *l->scalar;
    }
    norm(s->text_norm, s->x, s->x, n, TEXT);

    /* the mean of all tokens, then into the common 768 (the same as the other way round) */
    float mean[4 * TEXT] = {0}, answer[4 * WIDE];
    for (int t = 0; t < n; t++)
        for (int i = 0; i < TEXT; i++) mean[i] += s->x[(size_t)t * TEXT + i] / n;
    linear(s, &s->project, mean, answer, 1);
    memcpy(out, answer, WIDE * sizeof(float));
    unit(out);
}

/* a row of the word table, as the net takes it */
static void word(const Sense *s, int id, float *out)
{
    if (id < 0 || id >= s->words) id = 0;
    const uint8_t *row = s->table + (size_t)id * (TEXT / 2);
    const float k = s->table_scale[id] * 22.627416997969522f; /* sqrt(512) */
    for (int i = 0; i < TEXT / 2; i++) {
        out[2 * i] = ((int)((row[i] & 15) ^ 8) - 8) * k;
        out[2 * i + 1] = ((int)((row[i] >> 4) ^ 8) - 8) * k;
    }
}

/* rows 0..5 of the table: pad, end, start, start of a picture, end of a picture, unknown */
#define END 1
#define START 2
#define SEE_FROM 3
#define SEE_TO 4

void sense_image(Sense *s, const uint32_t *argb, int w, int h, float *out)
{
    float soft[(PATCHES / 9) * TEXT];
    const int n = look(s, argb, w, h, soft);
    word(s, START, s->x);
    word(s, SEE_FROM, s->x + TEXT);
    memcpy(s->x + 2 * TEXT, soft, (size_t)n * TEXT * sizeof(float));
    word(s, SEE_TO, s->x + (size_t)(n + 2) * TEXT);
    word(s, END, s->x + (size_t)(n + 3) * TEXT);
    read_over(s, n + 4, out);
}

/* [ids]: [n] rows of the table, without start and end */
void sense_text(Sense *s, const int32_t *ids, int n, float *out)
{
    if (n > TOKENS) n = TOKENS;
    word(s, START, s->x);
    for (int t = 0; t < n; t++) word(s, ids[t], s->x + (size_t)(t + 1) * TEXT);
    word(s, END, s->x + (size_t)(n + 1) * TEXT);
    read_over(s, n + 2, out);
}

/* ---- the file ---- */

typedef struct { const uint8_t *base; size_t at, size; int broken; } Reader;

static const void *take(Reader *r, size_t n)
{
    r->at = (r->at + 15) & ~(size_t)15;
    if (r->broken || r->at + n > r->size) { r->broken = 1; return r->base; }
    const void *p = r->base + r->at;
    r->at += n;
    return p;
}

static Lin lin(Reader *r, int in, int out)
{
    Lin l = {0};
    l.in = in;
    l.out = out;
    l.w = take(r, (size_t)out / 8 * (in / RUN) * BLOCK);
    return l;
}

static Plain plain(Reader *r, int in, int out)
{
    Plain l = {0};
    l.in = in;
    l.out = out;
    l.scale = take(r, out * sizeof(float));
    l.w = take(r, (size_t)in * out);
    return l;
}

static const float *floats(Reader *r, int n) { return take(r, n * sizeof(float)); }

static float *room(size_t floats)
{
    void *p = 0;
    return posix_memalign(&p, 64, floats * sizeof(float)) ? 0 : p;
}

Sense *sense_open(const void *map, size_t size, int threads)
{
    uint32_t head[5];
    if (size < 64 || memcmp(map, "SNG1", 4)) return 0;
    memcpy(head, map, sizeof(head));
    Sense *s = calloc(1, sizeof(Sense));
    if (!s) return 0;
    s->words = (int)head[1];
    if (head[4] != WIDE || s->words <= 6) { free(s); return 0; }
    Reader r = {map, 64, size, 0};
    s->patch = plain(&r, WIDE, WIDE);
    s->pos_x = take(&r, (size_t)PATCHES * WIDE * 2);
    s->pos_y = take(&r, (size_t)PATCHES * WIDE * 2);
    for (int i = 0; i < SEEING; i++) {
        Seen *l = &s->see[i];
        l->in = floats(&r, WIDE);
        l->qm = lin(&r, WIDE, WIDE);
        l->km = lin(&r, WIDE, WIDE);
        l->vm = lin(&r, WIDE, WIDE);
        l->q = floats(&r, SEE_PER);
        l->k = floats(&r, SEE_PER);
        l->om = lin(&r, WIDE, WIDE);
        l->after = floats(&r, WIDE);
        l->before = floats(&r, WIDE);
        l->gate = lin(&r, WIDE, 4 * WIDE);
        l->up = lin(&r, WIDE, 4 * WIDE);
        l->down = lin(&r, 4 * WIDE, WIDE);
        l->last = floats(&r, WIDE);
    }
    s->bridge = plain(&r, WIDE, TEXT);
    s->table_scale = floats(&r, s->words);
    s->table = take(&r, (size_t)s->words * (TEXT / 2));
    s->ple = lin(&r, TEXT, READING * TEXT);
    s->ple_each = floats(&r, TEXT);
    for (int i = 0; i < READING; i++) {
        Read *l = &s->read[i];
        /* every sixth layer has heads twice as wide and one for keys and values */
        l->head = i % 6 == 5 ? 512 : 256;
        l->kv_heads = i % 6 == 5 ? 1 : 2;
        l->in = floats(&r, TEXT);
        l->qm = lin(&r, TEXT, READ_HEADS * l->head);
        l->km = lin(&r, TEXT, l->kv_heads * l->head);
        l->vm = lin(&r, TEXT, l->kv_heads * l->head);
        l->q = floats(&r, l->head);
        l->k = floats(&r, l->head);
        l->om = lin(&r, READ_HEADS * l->head, TEXT);
        l->after = floats(&r, TEXT);
        l->before = floats(&r, TEXT);
        l->gate = lin(&r, TEXT, 4 * TEXT);
        l->up = lin(&r, TEXT, 4 * TEXT);
        l->down = lin(&r, 4 * TEXT, TEXT);
        l->last = floats(&r, TEXT);
        l->ple_gate = lin(&r, TEXT, TEXT);
        l->ple_out = lin(&r, TEXT, TEXT);
        l->ple_norm = floats(&r, TEXT);
        l->scalar = floats(&r, 1);
    }
    s->text_norm = floats(&r, TEXT);
    s->project = lin(&r, TEXT, WIDE);

    /* at most 632 tokens (a multiple of four) of at most 3072 numbers; the word side has at most WORDS of them */
    s->x = room(ROWS * WIDE);
    s->y = room(ROWS * 4 * WIDE);
    s->z = room(ROWS * 4 * WIDE);
    s->mixed_wide = room(ROWS * 4 * WIDE);
    s->q = room(ROWS * WIDE);
    s->k = room(ROWS * WIDE);
    s->v = room(ROWS * WIDE);
    s->mixed = room(ROWS * WIDE);
    s->ple_all = room((size_t)WORDS * READING * TEXT);
    s->sx = room(ROWS * (4 * WIDE / RUN));
    s->packed = (int8_t *)room(ROWS * WIDE); /* 632 x 3072 bytes */
    if (r.broken || !s->x || !s->y || !s->z || !s->mixed_wide || !s->q || !s->k || !s->v || !s->mixed || !s->ple_all || !s->sx || !s->packed) {
        sense_close(s);
        return 0;
    }

#if defined(__aarch64__)
    s->dot = getauxval(AT_HWCAP) & (1 << 20) /* HWCAP_ASIMDDP */ ? sense_dot_sdot : dot_plain;
#else
    if (!__builtin_cpu_supports("avx2") || !__builtin_cpu_supports("fma")) { sense_close(s); return 0; }
    s->dot = dot_avx;
#endif
    pthread_mutex_init(&s->lock, 0);
    pthread_cond_init(&s->wake, 0);
    pthread_cond_init(&s->done, 0);
    s->threads = threads < 1 ? 1 : threads > 8 ? 8 : threads;
    for (int i = 1; i < s->threads; i++) {
        if (pthread_create(&s->thread[i], 0, work, s)) { s->threads = i; break; }
    }
    return s;
}

#if defined(__aarch64__) && defined(SENSE_ALONE)
void sense_force_plain(Sense *s) { s->dot = dot_plain; }
#endif

void sense_close(Sense *s)
{
    if (!s) return;
    if (s->threads > 1) {
        pthread_mutex_lock(&s->lock);
        s->stop = 1;
        pthread_cond_broadcast(&s->wake);
        pthread_mutex_unlock(&s->lock);
        for (int i = 1; i < s->threads; i++) pthread_join(s->thread[i], 0);
    }
    free(s->x);
    free(s->y);
    free(s->z);
    free(s->mixed_wide);
    free(s->q);
    free(s->k);
    free(s->v);
    free(s->mixed);
    free(s->ple_all);
    free(s->sx);
    free(s->packed);
    free(s);
}

#if defined(__ANDROID__) && !defined(SENSE_ALONE)
#include <jni.h>
#include <sys/mman.h>
#include <unistd.h>

typedef struct { Sense *s; void *map; size_t mapped; } Open;

/* [fd] may be the app's own package: the model starts at [offset] in it. */
JNIEXPORT jlong JNICALL Java_com_sm_ganjeh_gallery_SenseNet_open(JNIEnv *env, jobject me, jint fd, jlong offset, jlong length, jint threads)
{
    const long page = sysconf(_SC_PAGESIZE);
    const off_t start = (off_t)(offset / page * page);
    const size_t lead = (size_t)(offset - start), mapped = lead + (size_t)length;
    void *map = mmap(0, mapped, PROT_READ, MAP_SHARED, fd, start);
    if (map == MAP_FAILED) return 0;
    Open *o = calloc(1, sizeof(Open));
    if (o) o->s = sense_open((const char *)map + lead, (size_t)length, threads);
    if (!o || !o->s) { free(o); munmap(map, mapped); return 0; }
    o->map = map;
    o->mapped = mapped;
    return (jlong)(intptr_t)o;
}

JNIEXPORT void JNICALL Java_com_sm_ganjeh_gallery_SenseNet_image(JNIEnv *env, jobject me, jlong handle, jintArray pixels, jint w, jint h, jfloatArray out)
{
    Open *o = (Open *)(intptr_t)handle;
    if (w <= 0 || h <= 0 || (*env)->GetArrayLength(env, pixels) < (jlong)w * h) return;
    jint *p = (*env)->GetIntArrayElements(env, pixels, 0);
    if (!p) return;
    float v[WIDE];
    sense_image(o->s, (const uint32_t *)p, w, h, v);
    (*env)->ReleaseIntArrayElements(env, pixels, p, JNI_ABORT);
    (*env)->SetFloatArrayRegion(env, out, 0, WIDE, v);
}

JNIEXPORT void JNICALL Java_com_sm_ganjeh_gallery_SenseNet_text(JNIEnv *env, jobject me, jlong handle, jintArray ids, jfloatArray out)
{
    Open *o = (Open *)(intptr_t)handle;
    jint t[TOKENS];
    jsize n = (*env)->GetArrayLength(env, ids);
    if (n > TOKENS) n = TOKENS;
    (*env)->GetIntArrayRegion(env, ids, 0, n, t);
    float v[WIDE];
    sense_text(o->s, t, n, v);
    (*env)->SetFloatArrayRegion(env, out, 0, WIDE, v);
}

JNIEXPORT void JNICALL Java_com_sm_ganjeh_gallery_SenseNet_close(JNIEnv *env, jobject me, jlong handle)
{
    Open *o = (Open *)(intptr_t)handle;
    sense_close(o->s);
    munmap(o->map, o->mapped);
    free(o);
}
#endif

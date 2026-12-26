/*
 * A small engine for one net: SigLIP 2 B/16, two transformers of 12 layers, one for pictures and one for
 * words, that put both into the same 768 numbers. The weights are 8 bits and are used where they lie in the
 * mapped file; each token of a layer's source is brought to 8 bits with its own scale.
 */
#include <math.h>
#include <pthread.h>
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

typedef struct { const float *scale, *bias; const int8_t *w; int in, out; } Lin;
typedef struct { const float *scale, *bias; } Norm;
typedef struct { Norm n0, n1; Lin qkv, mix, up, down; } Block;

struct Sense {
    Lin patch, head_q, head_kv, head_mix, head_up, head_down, word_head;
    const float *picture_pos, *probe, *word_scale, *word_pos;
    const int8_t *word_table;
    Block picture[12], word[12];
    Norm picture_norm, head_norm, word_norm;
    int words;
    Dot dot;

    /* the workers */
    pthread_t thread[8];
    int threads, stop, round, busy, parts;
    void (*job)(void *, int, int);
    void *arg;
    pthread_mutex_t lock;
    pthread_cond_t wake, done;

    /* room for one layer, the largest there is */
    float *x, *y, *z, *qkv, *mixed, *scales;
    int8_t *packed;
};

/* ---- the workers: a job is [parts] pieces, taken in runs ---- */

typedef struct { Sense *s; int me; } Who;

static void *work(void *arg)
{
    Who who = *(Who *)arg;
    free(arg);
    Sense *s = who.s;
    int seen = 0;
    pthread_mutex_lock(&s->lock);
    for (;;) {
        while (!s->stop && s->round == seen) pthread_cond_wait(&s->wake, &s->lock);
        if (s->stop) break;
        seen = s->round;
        const int from = s->parts * who.me / s->threads, to = s->parts * (who.me + 1) / s->threads;
        pthread_mutex_unlock(&s->lock);
        if (to > from) s->job(s->arg, from, to);
        pthread_mutex_lock(&s->lock);
        if (--s->busy == 0) pthread_cond_signal(&s->done);
    }
    pthread_mutex_unlock(&s->lock);
    return 0;
}

static void run(Sense *s, int parts, void (*job)(void *, int, int), void *arg)
{
    if (s->threads < 2) { job(arg, 0, parts); return; }
    pthread_mutex_lock(&s->lock);
    s->job = job;
    s->arg = arg;
    s->parts = parts;
    s->busy = s->threads - 1;
    s->round++;
    pthread_cond_broadcast(&s->wake);
    pthread_mutex_unlock(&s->lock);
    job(arg, 0, parts / s->threads); /* the caller is the first worker */
    pthread_mutex_lock(&s->lock);
    while (s->busy) pthread_cond_wait(&s->done, &s->lock);
    pthread_mutex_unlock(&s->lock);
}

/* ---- the matrix product, for processors without the dot product instructions ---- */

#if defined(__aarch64__)
static void dot_plain(const int8_t *w, const int8_t *x, const float *scale, const float *ws, const float *bias,
                      float *y, int tokens, int in, int out, int from, int to)
{
    const int chunks = in / 4;
    for (int g = from; g < to; g++) {
        for (int t = 0; t < tokens; t++) {
            const int8_t *wp = w + (size_t)g * chunks * 32, *xp = x + (size_t)t / 4 * chunks * 16 + (t % 4) * 4;
            int32x4_t a = vdupq_n_s32(0), b = a;
            for (int k = 0; k < chunks; k++, wp += 32, xp += 16) {
                int32_t four;
                memcpy(&four, xp, 4);
                const int8x8_t v = vreinterpret_s8_s32(vdup_n_s32(four));
                const int8x16_t lo = vld1q_s8(wp), hi = vld1q_s8(wp + 16);
                a = vaddq_s32(a, vpaddq_s32(vpaddlq_s16(vmull_s8(vget_low_s8(lo), v)), vpaddlq_s16(vmull_s8(vget_high_s8(lo), v))));
                b = vaddq_s32(b, vpaddq_s32(vpaddlq_s16(vmull_s8(vget_low_s8(hi), v)), vpaddlq_s16(vmull_s8(vget_high_s8(hi), v))));
            }
            float *to_y = y + (size_t)t * out + g * 8;
            vst1q_f32(to_y, vfmaq_f32(vld1q_f32(bias + g * 8), vcvtq_f32_s32(a), vmulq_n_f32(vld1q_f32(ws + g * 8), scale[t])));
            vst1q_f32(to_y + 4, vfmaq_f32(vld1q_f32(bias + g * 8 + 4), vcvtq_f32_s32(b), vmulq_n_f32(vld1q_f32(ws + g * 8 + 4), scale[t])));
        }
    }
}
#elif defined(__x86_64__)
/* for the emulator, and to check the net on a computer */
__attribute__((target("avx2,fma"))) static void dot_avx(const int8_t *w, const int8_t *x, const float *scale, const float *ws, const float *bias,
                                                        float *y, int tokens, int in, int out, int from, int to)
{
    const int chunks = in / 4;
    const __m256i ones = _mm256_set1_epi16(1);
    for (int g = from; g < to; g++) {
        for (int t = 0; t < tokens; t += 4) {
            const int8_t *wp = w + (size_t)g * chunks * 32, *xp = x + (size_t)t / 4 * chunks * 16;
            __m256i a = _mm256_setzero_si256(), b = a, c = a, d = a;
            for (int k = 0; k < chunks; k++, wp += 32, xp += 16) {
                const __m256i v = _mm256_loadu_si256((const __m256i *)wp);
                int32_t four[4];
                memcpy(four, xp, 16);
#define ONE(acc, i) { const __m256i s = _mm256_set1_epi32(four[i]); \
    acc = _mm256_add_epi32(acc, _mm256_madd_epi16(_mm256_maddubs_epi16(_mm256_abs_epi8(s), _mm256_sign_epi8(v, s)), ones)); }
                ONE(a, 0) ONE(b, 1) ONE(c, 2) ONE(d, 3)
#undef ONE
            }
            const __m256i sums[4] = {a, b, c, d};
            for (int r = 0; r < 4; r++)
                _mm256_storeu_ps(y + (size_t)(t + r) * out + g * 8, _mm256_fmadd_ps(_mm256_cvtepi32_ps(sums[r]),
                    _mm256_mul_ps(_mm256_loadu_ps(ws + g * 8), _mm256_set1_ps(scale[t + r])), _mm256_loadu_ps(bias + g * 8)));
        }
    }
}
#endif

/* ---- layers ---- */

typedef struct { Sense *s; const Lin *l; const float *x; float *y; int tokens; } Product;

static void quantize(void *arg, int from, int to)
{
    Product *p = arg;
    const int in = p->l->in, chunks = in / 4;
    for (int t = from; t < to; t++) {
        const float *x = p->x + (size_t)t * in;
        float most = 0;
        for (int i = 0; i < in; i++) most = fmaxf(most, fabsf(x[i]));
        p->s->scales[t] = most / 127;
        const float k = most > 0 ? 127 / most : 0;
        int8_t bytes[4096];
        for (int i = 0; i < in; i++) {
            const float v = x[i] * k;
            bytes[i] = (int8_t)(v + (v < 0 ? -.5f : .5f));
        }
        int8_t *to_x = p->s->packed + (size_t)t / 4 * chunks * 16 + (t % 4) * 4;
        for (int c = 0; c < chunks; c++) memcpy(to_x + c * 16, bytes + c * 4, 4);
    }
}

static void product(void *arg, int from, int to)
{
    Product *p = arg;
    Sense *s = p->s;
    s->dot(p->l->w, s->packed, s->scales, p->l->scale, p->l->bias, p->y, p->tokens, p->l->in, p->l->out, from, to);
}

/* y = x * weights + bias, for [tokens] rows. The rows are taken in fours: x and y must have room for that. */
static void linear(Sense *s, const Lin *l, float *x, float *y, int tokens)
{
    const int four = (tokens + 3) & ~3;
    memset(x + (size_t)tokens * l->in, 0, (size_t)(four - tokens) * l->in * sizeof(float));
    Product p = {s, l, x, y, four};
    run(s, four, quantize, &p);
    run(s, l->out / 8, product, &p);
}

static void norm(const Norm *n, const float *x, float *y, int tokens)
{
    for (int t = 0; t < tokens; t++, x += WIDE, y += WIDE) {
        float sum = 0;
        for (int i = 0; i < WIDE; i++) sum += x[i];
        const float mean = sum / WIDE;
        float square = 0;
        for (int i = 0; i < WIDE; i++) square += (x[i] - mean) * (x[i] - mean);
        const float k = 1 / sqrtf(square / WIDE + 1e-6f);
        for (int i = 0; i < WIDE; i++) y[i] = (x[i] - mean) * k * n->scale[i] + n->bias[i];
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

typedef struct { float *y; int from_tokens; } Gelu;

/* 0.5 x (1 + tanh(sqrt(2/pi) (x + 0.044715 x^3))), the form the net was trained with */
static void gelu(void *arg, int from, int to)
{
    float *y = ((Gelu *)arg)->y;
    for (size_t i = (size_t)from * 8; i < (size_t)to * 8; i += 8) {
        const f8 x = *(const f8 *)(y + i);
        const f8 z = 0.7978845608f * (x + 0.044715f * x * x * x);
        /* (1 + tanh z) / 2 = 1 / (1 + exp(-2z)) */
        *(f8 *)(y + i) = x / (1 + fast_exp(-2 * z));
    }
}

typedef struct {
    const float *qkv; /* [n][q, k, v] of the askers, or [n][q] and, in [kv], [m][k, v] */
    const float *kv;
    int n, m, q_wide, kv_wide, k_at, v_at;
    float *out; /* [n][WIDE] */
} Attend;

static void attend(void *arg, int from, int to)
{
    const Attend *a = arg;
    float *w = malloc((size_t)(a->m + 8) * sizeof(float));
    float *keys = malloc((size_t)a->m * PER * sizeof(float)), *values = malloc((size_t)a->m * PER * sizeof(float));
    for (int h = from; h < to; h++) {
        for (int i = 0; i < a->m; i++) {
            memcpy(keys + (size_t)i * PER, a->kv + (size_t)i * a->kv_wide + a->k_at + h * PER, PER * sizeof(float));
            memcpy(values + (size_t)i * PER, a->kv + (size_t)i * a->kv_wide + a->v_at + h * PER, PER * sizeof(float));
        }
        for (int t = 0; t < a->n; t++) {
            const float *q = a->qkv + (size_t)t * a->q_wide + h * PER;
            float top = -1e30f;
            for (int i = 0; i < a->m; i++) {
                const float *k = keys + (size_t)i * PER;
                f8 sum = 0;
                for (int c = 0; c < PER; c += 8) sum += *(const f8 *)(q + c) * *(const f8 *)(k + c);
                w[i] = (sum[0] + sum[1] + sum[2] + sum[3] + sum[4] + sum[5] + sum[6] + sum[7]) / 8; /* 8 = sqrt(PER) */
                top = fmaxf(top, w[i]);
            }
            for (int i = a->m; i < a->m + 8; i++) w[i] = -1e30f;
            float total = 0;
            for (int i = 0; i < a->m; i += 8) {
                f8 e = fast_exp(*(const f8 *)(w + i) - top);
                for (int j = 0; j < 8; j++) {
                    if (i + j >= a->m) e[j] = 0;
                    total += e[j];
                }
                *(f8 *)(w + i) = e;
            }
            f8 out[PER / 8] = {0};
            for (int i = 0; i < a->m; i++) {
                const float k = w[i] / total;
                for (int c = 0; c < PER / 8; c++) out[c] += k * *(const f8 *)(values + (size_t)i * PER + c * 8);
            }
            memcpy(a->out + (size_t)t * WIDE + h * PER, out, sizeof(out));
        }
    }
    free(w);
    free(keys);
    free(values);
}

static void add(float *to, const float *what, int n)
{
    for (int i = 0; i < n; i++) to[i] += what[i];
}

/* y = x + mlp(norm(x)), the second half of a layer */
static void feed(Sense *s, const Norm *n, const Lin *up, const Lin *down, float *x, int tokens)
{
    norm(n, x, s->y, tokens);
    linear(s, up, s->y, s->z, tokens);
    Gelu g = {s->z, tokens};
    run(s, tokens * up->out / 8, gelu, &g);
    linear(s, down, s->z, s->y, tokens);
    add(x, s->y, tokens * WIDE);
}

static void layers(Sense *s, const Block *b, float *x, int tokens)
{
    for (int i = 0; i < 12; i++, b++) {
        norm(&b->n0, x, s->y, tokens);
        linear(s, &b->qkv, s->y, s->qkv, tokens);
        Attend a = {s->qkv, s->qkv, tokens, tokens, 3 * WIDE, 3 * WIDE, WIDE, 2 * WIDE, s->mixed};
        run(s, HEADS, attend, &a);
        linear(s, &b->mix, s->mixed, s->y, tokens);
        add(x, s->y, tokens * WIDE);
        feed(s, &b->n1, &b->up, &b->down, x, tokens);
    }
}

static void unit(float *v)
{
    float square = 0;
    for (int i = 0; i < WIDE; i++) square += v[i] * v[i];
    const float k = 1 / sqrtf(square + 1e-12f);
    for (int i = 0; i < WIDE; i++) v[i] *= k;
}

/* The picture squeezed to 224 x 224, every pixel the mean of the area it stands for, as -1..1. */
static void squeeze(const uint32_t *argb, int w, int h, float *patches)
{
    const double sx = (double)w / SIDE, sy = (double)h / SIDE;
    for (int y = 0; y < SIDE; y++) {
        const double top = y * sy, bottom = top + sy;
        for (int x = 0; x < SIDE; x++) {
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
            float *to = patches + ((y / 16) * 14 + x / 16) * WIDE + ((y % 16) * 16 + x % 16) * 3;
            for (int c = 0; c < 3; c++) to[c] = (float)(sum[c] / area / 127.5 - 1);
        }
    }
}

void sense_image(Sense *s, const uint32_t *argb, int w, int h, float *out)
{
    squeeze(argb, w, h, s->y);
    linear(s, &s->patch, s->y, s->x, PATCHES);
    add(s->x, s->picture_pos, PATCHES * WIDE);
    layers(s, s->picture, s->x, PATCHES);
    norm(&s->picture_norm, s->x, s->x, PATCHES);

    /* one asker, the probe, reads all patches */
    float probe[4 * WIDE], asked[4 * WIDE], mixed[4 * WIDE], answer[4 * WIDE];
    memcpy(probe, s->probe, WIDE * sizeof(float));
    linear(s, &s->head_q, probe, asked, 1);
    linear(s, &s->head_kv, s->x, s->qkv, PATCHES);
    Attend a = {asked, s->qkv, 1, PATCHES, WIDE, 2 * WIDE, 0, WIDE, mixed};
    run(s, HEADS, attend, &a);
    linear(s, &s->head_mix, mixed, answer, 1);
    feed(s, &s->head_norm, &s->head_up, &s->head_down, answer, 1);
    memcpy(out, answer, WIDE * sizeof(float));
    unit(out);
}

void sense_text(Sense *s, const int32_t *ids, float *out)
{
    for (int t = 0; t < WORDS; t++) {
        const int id = ids[t] >= 0 && ids[t] < s->words ? ids[t] : 0;
        const int8_t *row = s->word_table + (size_t)id * WIDE;
        for (int i = 0; i < WIDE; i++) s->x[t * WIDE + i] = row[i] * s->word_scale[id] + s->word_pos[t * WIDE + i];
    }
    layers(s, s->word, s->x, WORDS);
    norm(&s->word_norm, s->x, s->x, WORDS);
    float last[4 * WIDE], answer[4 * WIDE];
    memcpy(last, s->x + (WORDS - 1) * WIDE, WIDE * sizeof(float));
    linear(s, &s->word_head, last, answer, 1);
    memcpy(out, answer, WIDE * sizeof(float));
    unit(out);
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
    l.scale = take(r, out * sizeof(float));
    l.bias = take(r, out * sizeof(float));
    l.w = take(r, (size_t)in * out);
    return l;
}

static Norm normal(Reader *r)
{
    Norm n;
    n.scale = take(r, WIDE * sizeof(float));
    n.bias = take(r, WIDE * sizeof(float));
    return n;
}

static void block(Reader *r, Block *b)
{
    b->n0 = normal(r);
    b->qkv = lin(r, WIDE, 3 * WIDE);
    b->mix = lin(r, WIDE, WIDE);
    b->n1 = normal(r);
    b->up = lin(r, WIDE, 4 * WIDE);
    b->down = lin(r, 4 * WIDE, WIDE);
}

static float *room(size_t floats)
{
    void *p = 0;
    return posix_memalign(&p, 64, floats * sizeof(float)) ? 0 : p;
}

Sense *sense_open(const void *map, size_t size, int threads)
{
    uint32_t head[5];
    if (size < 64 || memcmp(map, "SNS1", 4)) return 0;
    memcpy(head, map, sizeof(head));
    Sense *s = calloc(1, sizeof(Sense));
    if (!s) return 0;
    s->words = (int)head[1];
    if (head[4] != WIDE || s->words <= 0) { free(s); return 0; }
    Reader r = {map, 64, size, 0};
    s->patch = lin(&r, WIDE, WIDE);
    s->picture_pos = take(&r, PATCHES * WIDE * sizeof(float));
    for (int i = 0; i < 12; i++) block(&r, &s->picture[i]);
    s->picture_norm = normal(&r);
    s->probe = take(&r, WIDE * sizeof(float));
    s->head_q = lin(&r, WIDE, WIDE);
    s->head_kv = lin(&r, WIDE, 2 * WIDE);
    s->head_mix = lin(&r, WIDE, WIDE);
    s->head_norm = normal(&r);
    s->head_up = lin(&r, WIDE, 4 * WIDE);
    s->head_down = lin(&r, 4 * WIDE, WIDE);
    s->word_scale = take(&r, s->words * sizeof(float));
    s->word_table = take(&r, (size_t)s->words * WIDE);
    s->word_pos = take(&r, WORDS * WIDE * sizeof(float));
    for (int i = 0; i < 12; i++) block(&r, &s->word[i]);
    s->word_norm = normal(&r);
    s->word_head = lin(&r, WIDE, WIDE);

    /* at most 196 tokens (a multiple of four) of at most 3072 numbers */
    s->x = room(PATCHES * WIDE);
    s->y = room(PATCHES * 4 * WIDE);
    s->z = room(PATCHES * 4 * WIDE);
    s->qkv = room(PATCHES * 3 * WIDE);
    s->mixed = room(PATCHES * WIDE);
    s->scales = room(PATCHES);
    s->packed = (int8_t *)room(PATCHES * WIDE); /* 196 x 3072 bytes */
    if (r.broken || !s->x || !s->y || !s->z || !s->qkv || !s->mixed || !s->scales || !s->packed) { sense_close(s); return 0; }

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
        Who *who = malloc(sizeof(Who));
        if (who) *who = (Who){s, i};
        if (!who || pthread_create(&s->thread[i], 0, work, who)) { free(who); s->threads = i; break; }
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
    free(s->qkv);
    free(s->mixed);
    free(s->scales);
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
    jint t[WORDS];
    (*env)->GetIntArrayRegion(env, ids, 0, WORDS, t);
    float v[WIDE];
    sense_text(o->s, t, v);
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

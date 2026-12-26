/*
 * The layers of the face net, written once and built for half and for single precision (REAL, SUFFIX, TILE).
 *
 * A buffer of h x w x channels lies as planes of 8 channels each: [channels / 8][h][w][8]. So a whole 8 is one register, a filter
 * over the neighbours of a pixel runs inside one plane, and a convolution of 1 x 1 is a small matrix product.
 */
#include <math.h>
#include <stdint.h>
#include <string.h>
#include "face.h"

#define CAT2(a, b) a##b
#define CAT(a, b) CAT2(a, b)
#define FN(name) CAT(name, SUFFIX)

typedef REAL FN(vec_) __attribute__((ext_vector_type(8)));
#define V FN(vec_)
#define INLINE static inline __attribute__((always_inline))

INLINE V FN(all_)(REAL x) { return (V){x, x, x, x, x, x, x, x}; }
INLINE V FN(relu_)(V x) { return __builtin_elementwise_max(x, FN(all_)(0)); }

/* 1 x 1: [np] pixels by [nv] planes of the result at once. [w]: for every channel of the source, [nv] vectors. */
INLINE void FN(point_tile_)(const REAL *x, size_t xp, const V *w, int ci, const V *bias, const REAL *add, REAL *out, size_t op, const int np, const int nv, const int relu)
{
    V acc[TILE][4];
#pragma unroll
    for (int p = 0; p < np; p++)
#pragma unroll
        for (int v = 0; v < nv; v++) acc[p][v] = bias[v];
    for (int c = 0; c < ci; c++) {
        V in[TILE];
#pragma unroll
        for (int p = 0; p < np; p++) in[p] = ((const V *)(x + c * xp))[p];
#define LANE(l)                                                               \
        _Pragma("unroll")                                                     \
        for (int v = 0; v < nv; v++) {                                        \
            const V k = w[(c * 8 + l) * nv + v];                              \
            _Pragma("unroll")                                                 \
            for (int p = 0; p < np; p++) acc[p][v] += k * FN(all_)(in[p][l]); \
        }
        LANE(0) LANE(1) LANE(2) LANE(3) LANE(4) LANE(5) LANE(6) LANE(7)
#undef LANE
    }
#pragma unroll
    for (int v = 0; v < nv; v++) {
#pragma unroll
        for (int p = 0; p < np; p++) {
            V r = acc[p][v];
            if (add) r += ((const V *)(add + v * op))[p];
            if (relu) r = FN(relu_)(r);
            ((V *)(out + v * op))[p] = r;
        }
    }
}

INLINE void FN(point_group_)(const REAL *x, int pixels, const V *w, int ci, const V *bias, const REAL *add, REAL *out, const int nv, const int relu)
{
    const size_t plane = (size_t)pixels * 8;
    int p = 0;
    for (; p + TILE <= pixels; p += TILE)
        FN(point_tile_)(x + p * 8, plane, w, ci, bias, add ? add + p * 8 : 0, out + p * 8, plane, TILE, nv, relu);
    for (; p < pixels; p++)
        FN(point_tile_)(x + p * 8, plane, w, ci, bias, add ? add + p * 8 : 0, out + p * 8, plane, 1, nv, relu);
}

static void FN(point_)(const Op *o, const REAL *x, const REAL *add, REAL *out, const V *w, const V *bias)
{
    const int pixels = o->h * o->w;
    const size_t plane = (size_t)pixels * 8;
    for (int g = 0; g < o->co; g += 4) {
        const V *gw = w + (size_t)g * o->ci * 8;
        const int nv = o->co - g < 4 ? o->co - g : 4;
        const REAL *a = add ? add + g * plane : 0;
        REAL *to = out + g * plane;
#define GROUP(n)                                                                                     \
        case n:                                                                                      \
            if (o->relu) FN(point_group_)(x, pixels, gw, o->ci, bias + g, a, to, n, 1);              \
            else FN(point_group_)(x, pixels, gw, o->ci, bias + g, a, to, n, 0);                      \
            break;
        switch (nv) { GROUP(1) GROUP(2) GROUP(3) GROUP(4) }
#undef GROUP
    }
}

/* 3 x 3 over one plane each, with a border of one pixel of zeros around the source. */
INLINE void FN(depth_tile_)(const V *r, int row, int stride, const V *w, V bias, V *out, const int np)
{
    V acc[4];
#pragma unroll
    for (int p = 0; p < np; p++) acc[p] = bias;
#pragma unroll
    for (int ky = 0; ky < 3; ky++)
#pragma unroll
        for (int kx = 0; kx < 3; kx++) {
            const V k = w[ky * 3 + kx];
#pragma unroll
            for (int p = 0; p < np; p++) acc[p] += k * r[ky * row + p * stride + kx];
        }
#pragma unroll
    for (int p = 0; p < np; p++) out[p] = acc[p];
}

static void FN(depth_)(const Op *o, const REAL *x, REAL *out, const V *w, const V *bias, REAL *scratch)
{
    /* the source of this op is as large as its result, or twice as large */
    const int ih = o->h * o->stride, iw = o->w * o->stride, row = iw + 2;
    V *pad = (V *)scratch;
    memset(pad, 0, (size_t)(ih + 2) * row * sizeof(V));
    for (int c = 0; c < o->co; c++) {
        const V *src = (const V *)x + (size_t)c * ih * iw;
        V *to = (V *)out + (size_t)c * o->h * o->w;
        for (int y = 0; y < ih; y++) memcpy(pad + (y + 1) * row + 1, src + y * iw, iw * sizeof(V));
        for (int y = 0; y < o->h; y++) {
            const V *r = pad + (size_t)y * o->stride * row;
            int p = 0;
            for (; p + 4 <= o->w; p += 4) FN(depth_tile_)(r + p * o->stride, row, o->stride, w + c * 9, bias[c], to + y * o->w + p, 4);
            for (; p < o->w; p++) FN(depth_tile_)(r + p * o->stride, row, o->stride, w + c * 9, bias[c], to + y * o->w + p, 1);
        }
    }
}

/* The first convolution: 3 x 3, stride 2, from the three colours. */
static void FN(first_)(const Op *o, const uint32_t *argb, REAL *out, const V *w, const V *bias, REAL *scratch)
{
    const int side = o->h * 2, row = side + 2;
    REAL *colour = scratch;
    memset(colour, 0, (size_t)row * row * 3 * sizeof(REAL));
    for (int y = 0; y < side; y++)
        for (int x = 0; x < side; x++) {
            const uint32_t c = argb[y * side + x];
            const size_t at = (size_t)(y + 1) * row + x + 1;
            colour[at] = (REAL)(((int)(c >> 16 & 255)) / 127.5f - 1.f);
            colour[at + (size_t)row * row] = (REAL)(((int)(c >> 8 & 255)) / 127.5f - 1.f);
            colour[at + (size_t)row * row * 2] = (REAL)(((int)(c & 255)) / 127.5f - 1.f);
        }
    for (int j = 0; j < o->co; j++) {
        const V *k = w + j * 27;
        V *to = (V *)out + (size_t)j * o->h * o->w;
        for (int y = 0; y < o->h; y++)
            for (int x = 0; x < o->w; x += 4) { /* the width is a multiple of 4 */
                V acc[4] = {bias[j], bias[j], bias[j], bias[j]};
                for (int ky = 0; ky < 3; ky++)
                    for (int kx = 0; kx < 3; kx++)
                        for (int i = 0; i < 3; i++) {
                            const V kv = k[(ky * 3 + kx) * 3 + i];
                            const REAL *r = colour + (size_t)i * row * row + (size_t)(2 * y + ky) * row + 2 * x + kx;
#pragma unroll
                            for (int p = 0; p < 4; p++) acc[p] += kv * FN(all_)(r[2 * p]);
                        }
#pragma unroll
                for (int p = 0; p < 4; p++) to[y * o->w + x + p] = o->relu ? FN(relu_)(acc[p]) : acc[p];
            }
    }
}

static void FN(add_)(const Op *o, const REAL *a, const REAL *b, REAL *out)
{
    const size_t n = (size_t)o->co * o->h * o->w;
    const V *x = (const V *)a, *y = (const V *)b;
    V *to = (V *)out;
    for (size_t i = 0; i < n; i++) to[i] = o->relu ? FN(relu_)(x[i] + y[i]) : x[i] + y[i];
}

/* Twice as large, bilinear with the centres of the pixels in the middle. */
static void FN(up_)(const Op *o, const REAL *x, REAL *out)
{
    const int ih = o->h / 2, iw = o->w / 2;
    const V far = FN(all_)((REAL)0.25f), near = FN(all_)((REAL)0.75f);
    for (int c = 0; c < o->co; c++) {
        const V *src = (const V *)x + (size_t)c * ih * iw;
        V *to = (V *)out + (size_t)c * o->h * o->w;
        for (int y = 0; y < o->h; y++) {
            int y1 = y / 2 + (y & 1 ? 1 : -1);
            y1 = y1 < 0 ? 0 : y1 >= ih ? ih - 1 : y1;
            const V *a = src + (size_t)(y / 2) * iw, *b = src + (size_t)y1 * iw;
            for (int i = 0; i < o->w; i++) {
                int x1 = i / 2 + (i & 1 ? 1 : -1);
                x1 = x1 < 0 ? 0 : x1 >= iw ? iw - 1 : x1;
                to[(size_t)y * o->w + i] = near * (near * a[i / 2] + far * a[x1]) + far * (near * b[i / 2] + far * b[x1]);
            }
        }
    }
}

/* Loads the weights of one op (half precision in the file) in the precision of this build. */
void FN(face_weights_)(const uint16_t *from, void *to, size_t n)
{
    REAL *t = to;
    for (size_t i = 0; i < n; i++) {
        __fp16 h;
        memcpy(&h, from + i, 2);
        t[i] = (REAL)h;
    }
}

static void FN(run_)(const Net *net, const uint32_t *argb, int from, int to)
{
    REAL *m = net->memory, *scratch = net->scratch;
    for (int i = from; i < to; i++) {
        const Op *o = &net->op[i];
        const V *w = (const V *)((const REAL *)net->weights + o->weights);
        const size_t n = o->count / 8;
        REAL *out = m + o->out;
        switch (o->type) {
        case FIRST: FN(first_)(o, argb, out, w, w + n - o->co, scratch); break;
        case POINT: FN(point_)(o, m + o->in, o->add == NONE ? 0 : m + o->add, out, w, w + n - o->co); break;
        case DEPTH: FN(depth_)(o, m + o->in, out, w, w + n - o->co, scratch); break;
        case ADD: FN(add_)(o, m + o->in, m + o->add, out); break;
        case UP: FN(up_)(o, m + o->in, out); break;
        }
    }
}

/* A value of a buffer: channel [c] of pixel [p]. */
INLINE float FN(at_)(const REAL *buffer, int pixels, int c, int p) { return (float)buffer[(size_t)(c / 8) * pixels * 8 + p * 8 + c % 8]; }

#define MOST 64

/*
 * The net looks for a face at 2 x 2 places in every square of its grid. The scores of the four places are four channels, the
 * boxes four times sixteen: middle (from the place), width and height in pixels of the source, then points of the face.
 */
int FN(face_run_)(const Net *net, const uint32_t *argb, float least, float *found, int room)
{
    FN(run_)(net, argb, 0, net->scored);
    const int grid = net->grid, pixels = grid * grid, side = net->op[0].h * 2;
    /* the sigmoid turned round: compare before it */
    const float line = logf(least / (1.f - least));
    int place[MOST], n = 0;
    float score[MOST];
    const REAL *s = (const REAL *)net->memory + net->scores;
    for (int p = 0; p < pixels; p++)
        for (int d = 0; d < 4; d++) {
            const float v = FN(at_)(s, pixels, d, p);
            if (v < line) continue;
            int i = n < MOST ? n++ : -1;
            if (i < 0) { /* the weakest goes */
                i = 0;
                for (int k = 1; k < MOST; k++)
                    if (score[k] < score[i]) i = k;
                if (score[i] >= v) continue;
            }
            score[i] = v;
            place[i] = p * 4 + d;
        }
    if (!n) return 0;
    FN(run_)(net, argb, net->scored, net->ops);
    const REAL *b = (const REAL *)net->memory + net->boxes;
    if (n > room) n = room;
    for (int i = 0; i < n; i++) {
        const int p = place[i] / 4, d = place[i] % 4;
        const float ax = (2 * (p % grid) + d % 2 + .5f) / (2 * grid), ay = (2 * (p / grid) + d / 2 + .5f) / (2 * grid);
        float *to = found + i * 5;
        to[0] = 1.f / (1.f + expf(-score[i]));
        to[1] = ax + FN(at_)(b, pixels, d * 16, p) / side;
        to[2] = ay + FN(at_)(b, pixels, d * 16 + 1, p) / side;
        to[3] = FN(at_)(b, pixels, d * 16 + 2, p) / side;
        to[4] = FN(at_)(b, pixels, d * 16 + 3, p) / side;
    }
    return n;
}

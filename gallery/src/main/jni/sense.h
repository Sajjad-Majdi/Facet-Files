#include <stddef.h>
#include <stdint.h>

/* The engine of the photo search: SigLIP 2 B/16 as tools/sense_model.py writes it. */
#define WIDE 768
#define HEADS 12
#define PER 64 /* channels of a head */
#define SIDE 224
#define PATCHES 196
#define WORDS 64

/*
 * [out]/8 blocks of results, of which this does [from]..[to]. [x] holds the sources as bytes, four tokens
 * side by side: [tokens/4][in/4][4 tokens][4 sources]. [w]: [out/8][in/4][8 results][4 sources].
 * y[token][result] = scale[token] * ws[result] * sum + bias[result].
 */
typedef void (*Dot)(const int8_t *w, const int8_t *x, const float *scale, const float *ws, const float *bias,
                    float *y, int tokens, int in, int out, int from, int to);

void sense_dot_sdot(const int8_t *, const int8_t *, const float *, const float *, const float *, float *, int, int, int, int, int);

typedef struct Sense Sense;

Sense *sense_open(const void *map, size_t size, int threads);
void sense_image(Sense *s, const uint32_t *argb, int w, int h, float *out);
void sense_text(Sense *s, const int32_t *ids, float *out);
void sense_close(Sense *s);
void sense_force_plain(Sense *s); /* only in the test programs */

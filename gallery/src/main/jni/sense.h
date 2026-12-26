#include <stddef.h>
#include <stdint.h>

/* The engine of the photo search: EmbeddingGemma 2 (pictures and words) as tools/sense_model.py writes it. */
#define WIDE 768    /* numbers of the answer, and of a channel row of the picture side */
#define TEXT 512    /* of the word side */
#define PATCHES 630 /* 70 soft tokens of 3 x 3 patches of 16 x 16 pixels */
#define TOKENS 64   /* of a question */
#define RUN 64      /* sources that share a scale */
#define BLOCK 272   /* bytes of 8 results x RUN sources: 256 of weights, then 8 half-float scales */

/*
 * [out]/8 blocks of results, of which this does [from]..[to]. [x] holds the sources as bytes, four tokens
 * side by side: [tokens/4][in/4][4 tokens][4 sources]. [sx]: the scale of every token and run of its sources,
 * [tokens][in/RUN]. [w]: [out/8][in/RUN][BLOCK bytes].
 * y[token][result] = sum over runs of ws[result] * sx[token] * sum of weight * x.
 */
typedef void (*Dot)(const uint8_t *w, const int8_t *x, const float *sx, float *y, int tokens, int in, int out, int from, int to);

void sense_dot_sdot(const uint8_t *, const int8_t *, const float *, float *, int, int, int, int, int);

typedef struct Sense Sense;

Sense *sense_open(const void *map, size_t size, int threads);
void sense_image(Sense *s, const uint32_t *argb, int w, int h, float *out);
void sense_text(Sense *s, const int32_t *ids, int n, float *out);
void sense_close(Sense *s);
void sense_force_plain(Sense *s); /* only in the test programs */

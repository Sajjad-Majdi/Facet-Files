#include <stddef.h>
#include <stdint.h>

/* The kinds of layers, as tools/face_model.py writes them. */
enum { FIRST, POINT, DEPTH, ADD, UP };
#define NONE 0xFFFFFFFFu

/* One layer as it stands in the file, its weights behind it. */
typedef struct {
    uint8_t type, relu, stride, unused;
    uint16_t h, w, ci, co; /* size of the result; channels of source and result in eights */
    uint32_t in, add, out, count; /* places in the memory; count of weights */
    uint32_t weights; /* where they start in [Net.weights]; filled at load */
} Op;

typedef struct {
    int ops, scored, grid, half; /* [scored]: the first ops, which give the scores; the rest gives the boxes */
    uint32_t scores, boxes;
    Op *op;
    void *weights, *memory, *scratch;
} Net;

void face_weights_32(const uint16_t *from, void *to, size_t n);
int face_run_32(const Net *net, const uint32_t *argb, float least, float *found, int room);
void face_weights_16(const uint16_t *from, void *to, size_t n);
int face_run_16(const Net *net, const uint32_t *argb, float least, float *found, int room);

Net *face_open(const uint8_t *file, size_t size);
/* Faces with a score of at least [least] in [argb] (side x side): five numbers each into [found] (score, middle x and y, width, height, all 0..1). Returns how many. */
int face_find(const Net *net, const uint32_t *argb, float least, float *found, int room);
void face_close(Net *net);
int face_side(const Net *net);

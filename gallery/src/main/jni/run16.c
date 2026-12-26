/* Half precision: twice as many numbers per instruction. For processors since about 2018 (ARMv8.2), see face.c. */
#if defined(__aarch64__)
#define REAL _Float16
#define SUFFIX 16
#define TILE 4
#include "kernels.h"
#endif

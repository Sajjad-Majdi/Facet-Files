/*
 * A small engine for one net: BlazeFace, full range. It says how likely a picture of 192 x 192 has a face in it.
 * The net is read from assets/face.net, made by tools/face_model.py. One [Net] is used by one thread at a time.
 */
#include <math.h>
#include <stdlib.h>
#include <string.h>
#include "face.h"

#if defined(__aarch64__)
#include <sys/auxv.h>
#ifndef HWCAP_ASIMDHP
#define HWCAP_ASIMDHP (1 << 10)
#endif
static int has_half(void) { return (getauxval(AT_HWCAP) & HWCAP_ASIMDHP) != 0; }
#else
static int has_half(void) { return 0; }
#endif

static void *aligned(size_t bytes)
{
    void *p = 0;
    return posix_memalign(&p, 64, bytes) ? 0 : p;
}

#define HEAD 28  /* magic, ops, ops of the scores, memory, places of scores and boxes, side of the grid */
#define LAYER 28 /* an Op in the file: without [weights] */

Net *face_open(const uint8_t *file, size_t size)
{
    uint32_t h[7];
    if (size < HEAD || memcmp(file, "FNET", 4)) return 0;
    memcpy(h, file, HEAD);
    Net *net = calloc(1, sizeof(Net));
    if (!net) return 0;
    net->ops = (int)h[1];
    net->scored = (int)h[2];
    net->scores = h[4];
    net->boxes = h[5];
    net->grid = (int)h[6];
    net->half = has_half();
    const size_t one = net->half ? 2 : 4;
    net->op = calloc(net->ops, sizeof(Op));
    size_t at = HEAD, total = 0, scratch = 0;
    for (int i = 0; net->op && i < net->ops; i++) {
        Op *o = &net->op[i];
        if (at + LAYER > size) goto broken;
        memcpy(o, file + at, LAYER);
        o->weights = (uint32_t)total;
        total += o->count;
        at += LAYER + (size_t)o->count * 2;
        if (at > size) goto broken;
        /* the largest padded copy any layer asks for: a plane of eights, or three planes of colour */
        size_t need = o->type == DEPTH ? (size_t)(o->h * o->stride + 2) * (o->w * o->stride + 2) * 8 : o->type == FIRST ? (size_t)(o->h * 2 + 2) * (o->w * 2 + 2) * 3 : 0;
        if (need > scratch) scratch = need;
    }
    net->weights = aligned(total * one + 64);
    net->memory = aligned((size_t)h[3] * one + 64);
    net->scratch = aligned(scratch * one + 64);
    if (!net->op || !net->weights || !net->memory || !net->scratch) goto broken;
    at = HEAD;
    for (int i = 0; i < net->ops; i++) {
        const Op *o = &net->op[i];
        void *to = (char *)net->weights + o->weights * one;
        const uint16_t *from = (const uint16_t *)(file + at + LAYER);
#if defined(__aarch64__)
        if (net->half) face_weights_16(from, to, o->count);
        else
#endif
            face_weights_32(from, to, o->count);
        at += LAYER + (size_t)o->count * 2;
    }
    return net;
broken:
    face_close(net);
    return 0;
}

int face_side(const Net *net) { return net->op[0].h * 2; }

int face_find(const Net *net, const uint32_t *argb, float least, float *found, int room)
{
#if defined(__aarch64__)
    if (net->half) return face_run_16(net, argb, least, found, room);
#endif
    return face_run_32(net, argb, least, found, room);
}

void face_close(Net *net)
{
    if (!net) return;
    free(net->op);
    free(net->weights);
    free(net->memory);
    free(net->scratch);
    free(net);
}

#if defined(__ANDROID__) && !defined(FACE_ALONE)
#include <jni.h>

JNIEXPORT jlong JNICALL Java_com_sm_ganjeh_gallery_FaceNet_open(JNIEnv *env, jobject thiz, jbyteArray file)
{
    const jsize n = (*env)->GetArrayLength(env, file);
    jbyte *bytes = (*env)->GetByteArrayElements(env, file, 0);
    if (!bytes) return 0;
    Net *net = face_open((const uint8_t *)bytes, (size_t)n);
    (*env)->ReleaseByteArrayElements(env, file, bytes, JNI_ABORT);
    return (jlong)(intptr_t)net;
}

JNIEXPORT jint JNICALL Java_com_sm_ganjeh_gallery_FaceNet_find(JNIEnv *env, jobject thiz, jlong handle, jintArray pixels, jfloat least, jfloatArray found)
{
    const Net *net = (const Net *)(intptr_t)handle;
    if (!net || (*env)->GetArrayLength(env, pixels) < face_side(net) * face_side(net)) return 0;
    jint *p = (*env)->GetIntArrayElements(env, pixels, 0);
    if (!p) return 0;
    float out[64 * 5];
    int room = (*env)->GetArrayLength(env, found) / 5;
    const int n = face_find(net, (const uint32_t *)p, least, out, room < 64 ? room : 64);
    (*env)->ReleaseIntArrayElements(env, pixels, p, JNI_ABORT);
    (*env)->SetFloatArrayRegion(env, found, 0, n * 5, out);
    return n;
}

JNIEXPORT void JNICALL Java_com_sm_ganjeh_gallery_FaceNet_close(JNIEnv *env, jobject thiz, jlong handle)
{
    face_close((Net *)(intptr_t)handle);
}
#endif

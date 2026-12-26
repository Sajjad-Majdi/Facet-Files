#!/usr/bin/env python3
"""Turns the BlazeFace model (face.tflite: full range, sparse, of MediaPipe, Apache 2.0) into the file that src/main/jni reads.

    pip install ai-edge-litert tflite numpy
    python3 face_model.py face.tflite ../src/main/assets/face.net

The layers for the boxes come last, to be run only when there is a face, zeros of the sparse weights are written out, a sum
after a convolution is made part of it, and every buffer gets its place in one block of memory.
"""
import struct, sys
import numpy as np
import ai_edge_litert.interpreter as litert
import tflite

FIRST, POINT, DEPTH, ADD, UP = range(5)

src, dst = sys.argv[1], sys.argv[2]
net = litert.Interpreter(model_path=src, experimental_op_resolver_type=litert.OpResolverType.BUILTIN_WITHOUT_DEFAULT_DELEGATES, experimental_preserve_all_tensors=True)
net.allocate_tensors()
net.set_tensor(net.get_input_details()[0]['index'], np.zeros((1, 192, 192, 3), np.float32))
net.invoke()
shape = {t['index']: [int(n) for n in t['shape']] for t in net.get_tensor_details()}
value = lambda i: net.get_tensor(i)
model = tflite.Model.GetRootAsModel(open(src, 'rb').read(), 0)
graph = model.Subgraphs(0)

names = {v: k for k, v in vars(tflite.BuiltinOperator).items() if not k.startswith('_')}
ops = []
for k in range(graph.OperatorsLength()):
    o = graph.Operators(k)
    code = model.OperatorCodes(o.OpcodeIndex())
    name = names[max(code.BuiltinCode(), code.DeprecatedBuiltinCode())]
    ins = [int(o.Inputs(i)) for i in range(o.InputsLength())]
    out = int(o.Outputs(0))
    opt = o.BuiltinOptions()

    def read(kind):
        x = kind()
        x.Init(opt.Bytes, opt.Pos)
        return x

    extra = {}
    if name == 'CONV_2D':
        x = read(tflite.Conv2DOptions)
        extra = dict(relu=x.FusedActivationFunction() == 1, stride=x.StrideW())
    elif name == 'DEPTHWISE_CONV_2D':
        x = read(tflite.DepthwiseConv2DOptions)
        assert x.FusedActivationFunction() == 0
        extra = dict(relu=False, stride=x.StrideW())
    elif name == 'ADD':
        extra = dict(relu=read(tflite.AddOptions).FusedActivationFunction() == 1)
    elif name == 'RESIZE_BILINEAR':
        assert read(tflite.ResizeBilinearOptions).HalfPixelCenters()
    elif name == 'PAD':
        assert value(ins[1]).tolist() == [[0, 0], [1, 1], [1, 1], [0, 0]]
    ops.append(dict(name=name, ins=ins, out=out, **extra))

# PAD is part of the convolution that follows it
padded = {o['out']: o['ins'][0] for o in ops if o['name'] == 'PAD'}
for o in ops:
    if o['name'] in ('CONV_2D', 'DEPTHWISE_CONV_2D') and o['ins'][0] in padded:
        o['ins'][0] = padded[o['ins'][0]]

# the two outputs, and backwards from them: first all that the scores need, then what only the boxes need
made = {o['out']: o for o in ops}

def before_shuffle(width):
    t = next(t['index'] for t in net.get_output_details() if t['shape'][-1] == width)
    while made[t]['name'] in ('RESHAPE', 'DEPTH_TO_SPACE'):
        t = made[t]['ins'][0]
    return t

def path(last, had):
    need, keep = {last}, []
    for o in reversed(ops):
        if o['out'] in need and o['name'] != 'PAD':
            if o['out'] not in had:
                keep.append(o)
            need.update(o['ins'][:2] if o['name'] == 'ADD' else o['ins'][:1])
    return keep[::-1]

scores, boxes = before_shuffle(1), before_shuffle(16)
first = path(scores, set())
keep = first + path(boxes, {o['out'] for o in first})

# a sum that is the only reader of a pointwise convolution is made by it
reads = {}
for o in keep:
    for i in (o['ins'][:2] if o['name'] == 'ADD' else o['ins'][:1]):
        reads[i] = reads.get(i, 0) + 1
done = []
scored = 0   # how many ops give the scores
for o in keep:
    if o is keep[len(first)]:
        scored = len(done)
    if o['name'] == 'ADD':
        conv = next((c for c in done if c['out'] in o['ins'][:2] and c['name'] == 'CONV_2D' and reads[c['out']] == 1 and not c['relu'] and c.get('plus') is None and value(c['ins'][1]).shape[1] == 1), None)
        if conv is not None:
            other = o['ins'][1] if o['ins'][0] == conv['out'] else o['ins'][0]
            conv.update(plus=other, relu=o['relu'], out=o['out'])
            continue
    done.append(o)

blocks = lambda c: (c + 7) // 8
def size(t):
    _, h, w, c = shape[t]
    return h * w * blocks(c) * 8

# one block of memory: a buffer lives from the op that writes it to the last one that reads it
born, dies = {}, {}
for n, o in enumerate(done):
    born[o['out']] = n
    for t in (o['ins'][:2] if o['name'] == 'ADD' else o['ins'][:1]) + ([o['plus']] if o.get('plus') is not None else []):
        dies[t] = n
# the scores are read before the boxes are made; the boxes at the end
dies[scores], dies[boxes] = scored, len(done)
place, live, peak = {}, [], 0
for n, o in enumerate(done):
    t = o['out']
    live = [(a, b, u) for a, b, u in live if dies[u] >= n]
    at = 0
    for a, b, _ in sorted(live):
        if at + size(t) <= a:
            break
        at = max(at, b)
    place[t] = at
    live.append((at, at + size(t), t))
    peak = max(peak, at + size(t))

def wide(a, n):
    """the last axis filled with zeros up to n"""
    return np.pad(a, [(0, 0)] * (a.ndim - 1) + [(0, n - a.shape[-1])])

NONE = 0xFFFFFFFF
out = bytearray()
for o in done:
    name = o['name']
    _, oh, ow, oc = shape[o['out']]
    x = o['ins'][0]
    _, ih, iw, ic = shape[x]
    if name == 'CONV_2D' and x == net.get_input_details()[0]['index']:
        kind = FIRST
        w, b = value(o['ins'][1]), value(o['ins'][2])          # co,3,3,3
        co = blocks(oc)
        w = wide(w.transpose(1, 2, 3, 0), co * 8)              # ky,kx,ic,co
        weights = [w.reshape(27, co, 8).transpose(1, 0, 2), wide(b, co * 8)]
    elif name == 'CONV_2D':
        kind = POINT
        w, b = value(o['ins'][1]), value(o['ins'][2])          # co,1,1,ci
        assert w.shape[1] == w.shape[2] == 1 and (oh, ow) == (ih, iw)
        co, ci = blocks(oc), blocks(ic)
        w = wide(wide(w[:, 0, 0, :], ci * 8).T, co * 8)        # ci,co
        weights = [w[:, g * 8:(g + 4) * 8] for g in range(0, co, 4)] + [wide(b, co * 8)]
    elif name == 'DEPTHWISE_CONV_2D':
        kind = DEPTH
        w, b = value(o['ins'][1]), value(o['ins'][2])          # 1,3,3,c
        co = blocks(oc)
        w = wide(w[0], co * 8).reshape(9, co, 8).transpose(1, 0, 2)
        weights = [w, wide(b, co * 8)]
    elif name == 'ADD':
        kind, weights = ADD, []
        assert shape[o['ins'][0]] == shape[o['ins'][1]]
    else:
        assert name == 'RESIZE_BILINEAR' and (oh, ow) == (2 * ih, 2 * iw), name
        kind, weights = UP, []
    other = o['ins'][1] if kind == ADD else o.get('plus')
    data = b''.join(np.ascontiguousarray(a, np.float16).tobytes() for a in weights)
    out += struct.pack('<4B4H4I', kind, int(o.get('relu', False)), o.get('stride', 1), 0, oh, ow, blocks(ic), blocks(oc),
                       0 if kind == FIRST else place[x], NONE if other is None else place[other], place[o['out']], len(data) // 2)
    out += data
_, lh, lw, _ = shape[scores]
assert shape[scores][-1] == 4 and shape[boxes] == [1, lh, lw, 64]
open(dst, 'wb').write(struct.pack('<4s6I', b'FNET', len(done), scored, peak, place[scores], place[boxes], lh) + out)
print(len(done), 'ops,', len(out), 'bytes,', peak, 'numbers of memory')

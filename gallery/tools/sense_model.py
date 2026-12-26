"""Makes gemma.facet, the file of the photo search: EmbeddingGemma 2 (Google, Apache 2.0), its picture and word
sides with 4-bit weights and only the word pieces that English and Persian need.

usage: python3 sense_model.py model.safetensors tokenizer.model gemma.facet     (needs numpy, sentencepiece, wordfreq)
  https://huggingface.co/google/embeddinggemma-2/resolve/main/model.safetensors
  https://huggingface.co/google/embeddinggemma-2/resolve/main/tokenizer.model

Layout (little end first): a header of 64 bytes, then the parts in the order in which jni/sense.c reads them,
each one starting at a multiple of 16, and the word pieces at the end.
A 4-bit linear layer: for every block of 8 results and every run of 64 sources, the weights (256 bytes) and the
8 scales as half floats. A block's weights lie as 16 steps of 4 sources; a step is 16 bytes, byte j holding the
weight j (of results 0..3) in its low half and the weight j (of results 4..7) in its high half.
"""
import json
import struct
import sys

import numpy as np
import sentencepiece
from wordfreq import top_n_list

weights_file, words_file, out_file = sys.argv[1:4]
PATCHES = 630  # 70 soft tokens of 3 x 3 patches: no picture has a column or row beyond this
QUERY = 'task: search result | query: '

f = open(weights_file, 'rb')
start = struct.unpack('<Q', f.read(8))[0]
index = json.loads(f.read(start))


def get(name):
    a, b = index[name]['data_offsets']
    f.seek(8 + start + a)
    raw = f.read(b - a)
    assert index[name]['dtype'] == 'BF16'
    wide = np.frombuffer(raw, np.uint16).astype(np.uint32) << 16
    return wide.view(np.float32).reshape(index[name]['shape'])


body = bytearray()


def put(data):
    body.extend(b'\0' * (-len(body) % 16))
    body.extend(data)


def floats(a):
    put(np.ascontiguousarray(a, np.float32).tobytes())


def halves(a):
    put(np.ascontiguousarray(a, np.float16).tobytes())


def four_bits(w, size):
    """w: rows x (runs * size). One scale for each run, the clip chosen by the smallest error."""
    rows, wide = w.shape
    g = w.reshape(rows, wide // size, size)
    top = np.abs(g).max(axis=2, keepdims=True) + 1e-12
    best = err = scale = None
    for share in (1.0, .9, .8, .72, .65):
        s = (top * share / 7).astype(np.float16).astype(np.float32) + 1e-9
        q = np.clip(np.round(g / s), -8, 7)
        e = ((q * s - g) ** 2).sum(axis=2, keepdims=True)
        if best is None:
            best, err, scale = q, e, s
        else:
            better = e < err
            best = np.where(better, q, best)
            scale = np.where(better, s, scale)
            err = np.minimum(e, err)
    return best.astype(np.int8), scale[:, :, 0]


def linear(name):
    """results x sources"""
    w = get(name)
    out, into = w.shape
    assert out % 8 == 0 and into % 64 == 0
    q, s = four_bits(w, 64)
    runs = into // 64
    # block, run, step, result, source
    b = q.reshape(out // 8, 8, runs, 16, 4).transpose(0, 2, 3, 1, 4).reshape(out // 8, runs, 16, 32)
    u = b.astype(np.uint8) & 15
    packed = u[..., :16] | (u[..., 16:] << 4)
    scales = s.reshape(out // 8, 8, runs).transpose(0, 2, 1).astype(np.float16)
    record = np.zeros((out // 8, runs, 272), np.uint8)
    record[:, :, :256] = packed.reshape(out // 8, runs, 256)
    record[:, :, 256:] = np.ascontiguousarray(scales).view(np.uint8).reshape(out // 8, runs, 16)
    put(record.tobytes())


def eight_bits(name):
    w = get(name)
    scale = np.abs(w).max(axis=1) / 127 + 1e-12
    floats(scale)
    put(np.round(w / scale[:, None]).astype(np.int8).tobytes())


# the words: what BPE makes while it puts common words together, and every single sign
sp = sentencepiece.SentencePieceProcessor(model_file=words_file)
count = sp.get_piece_size()
normal = {sp.id_to_piece(i): i for i in range(count) if not (sp.is_control(i) or sp.is_byte(i) or sp.is_unused(i) or sp.is_unknown(i))}
score = {p: sp.get_score(i) for p, i in normal.items()}
keep = {p for p in normal if len(p.lstrip('\u2581')) <= 1}
done = set()


def pieces_on_the_way(text):
    s = list(text)
    made = set(s)
    while len(s) > 1:
        best, at = None, -1
        for k in range(len(s) - 1):
            v = score.get(s[k] + s[k + 1])
            if v is not None and (best is None or v > best):
                best, at = v, k
        if best is None:
            break
        s[at:at + 2] = [s[at] + s[at + 1]]
        made.add(s[at])
    return made


for word in [QUERY] + top_n_list('en', 40000) + top_n_list('fa', 40000):
    for w in (word, '\u2581' + word):
        keep |= {p for p in pieces_on_the_way(w.replace(' ', '\u2581')) if p in normal}
# pad, end, start, start and end of a picture, unknown, the 256 bytes, then the pieces, the earlier merge first
first = ['<pad>', '<eos>', '<bos>']
ids = [sp.piece_to_id(p) for p in first] + [255999, 258882, sp.unk_id()]
ids += [sp.piece_to_id('<0x%02X>' % b) for b in range(256)]
ids += [normal[p] for p in sorted(keep, key=lambda p: (-score[p], normal[p]))]
words = len(ids)

V = 'vision_tower.'
eight_bits(V + 'patch_embedder.input_proj.weight')
table = get(V + 'patch_embedder.position_embedding_table')
halves(table[0, :PATCHES])
halves(table[1, :PATCHES])
for i in range(16):
    at = V + f'encoder.layers.{i}.'
    floats(get(at + 'input_layernorm.weight'))
    for n in ('q', 'k', 'v'):
        linear(at + f'self_attn.{n}_proj.linear.weight')
    floats(get(at + 'self_attn.q_norm.weight'))
    floats(get(at + 'self_attn.k_norm.weight'))
    linear(at + 'self_attn.o_proj.linear.weight')
    floats(get(at + 'post_attention_layernorm.weight'))
    floats(get(at + 'pre_feedforward_layernorm.weight'))
    for n in ('gate', 'up', 'down'):
        linear(at + f'mlp.{n}_proj.linear.weight')
    floats(get(at + 'post_feedforward_layernorm.weight'))
eight_bits('embed_vision.embedding_projection.weight')

L = 'language_model.'
rows = get(L + 'embed_tokens.weight')[ids]
q, s = four_bits(rows, 512)  # one run a row
u = q.reshape(words, 512).astype(np.uint8) & 15
floats(s[:, 0])
put((u[:, 0::2] | (u[:, 1::2] << 4)).tobytes())
linear(L + 'ple.per_layer_model_projection.weight')
floats(get(L + 'ple.per_layer_projection_norm.weight'))
for i in range(24):
    at = L + f'layers.{i}.'
    floats(get(at + 'input_layernorm.weight'))
    for n in ('q', 'k', 'v'):
        linear(at + f'self_attn.{n}_proj.weight')
    floats(get(at + 'self_attn.q_norm.weight'))
    floats(get(at + 'self_attn.k_norm.weight'))
    linear(at + 'self_attn.o_proj.weight')
    floats(get(at + 'post_attention_layernorm.weight'))
    floats(get(at + 'pre_feedforward_layernorm.weight'))
    for n in ('gate', 'up', 'down'):
        linear(at + f'mlp.{n}_proj.weight')
    floats(get(at + 'post_feedforward_layernorm.weight'))
    linear(at + 'ple_block.per_layer_input_gate.weight')
    linear(at + 'ple_block.per_layer_projection.weight')
    floats(get(at + 'ple_block.post_per_layer_input_norm.weight'))
    floats(get(at + 'layer_scalar'))
floats(get(L + 'norm.weight'))
linear(L + 'embedding_projection.weight')

put(b'')
words_at = 64 + len(body)
listed = bytearray()
for i in ids:
    p = sp.id_to_piece(i).encode()
    listed.append(len(p))
    listed.extend(p)

header = struct.pack('<4sIIII', b'SNG1', words, words_at, len(listed), 768)
with open(out_file, 'wb') as o:
    o.write(header.ljust(64, b'\0'))
    o.write(body)
    o.write(listed)
print(words, 'word pieces,', (64 + len(body) + len(listed)) // 1_000_000, 'MB,', 64 + len(body) + len(listed), 'bytes')

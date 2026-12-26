"""Makes siglip2.facet, the file of the photo search: SigLIP 2 B/16 (Google, Apache 2.0) with 8-bit weights and
only the words that English and Persian need.

usage: python3 sense_model.py siglip2_b16_224.npz gemma_tokenizer.model siglip2.facet     (needs numpy, sentencepiece, wordfreq)
  https://storage.googleapis.com/big_vision/siglip2/siglip2_b16_224.npz
  https://storage.googleapis.com/big_vision/gemma_tokenizer.model

Layout (little end first): a header of 64 bytes, then the layers in the order in which jni/sense.c reads them,
each one starting at a multiple of 16, and the word pieces at the end. A linear layer: a scale and a bias of
every result, then the weights in blocks of 8 results x 4 sources, as the processor multiplies them.
"""
import re
import struct
import sys

import numpy as np
import sentencepiece
from wordfreq import top_n_list

weights_file, words_file, out_file = sys.argv[1:4]
z = np.load(weights_file)


def get(name, layer=None):
    a = z['params/' + name]
    return a if layer is None else a[layer]


body = bytearray()


def put(data):
    body.extend(b'\0' * (-len(body) % 16))
    body.extend(data)


def floats(a):
    put(np.ascontiguousarray(a, np.float32).tobytes())


def linear(kernel, bias):
    """kernel: sources x results"""
    k = np.asarray(kernel, np.float32).T
    out, into = k.shape
    assert out % 8 == 0 and into % 4 == 0
    scale = np.abs(k).max(axis=1) / 127 + 1e-12
    q = np.round(k / scale[:, None]).astype(np.int8)
    floats(scale)
    floats(bias)
    put(np.ascontiguousarray(q.reshape(out // 8, 8, into // 4, 4).transpose(0, 2, 1, 3)).tobytes())


def norm(name, layer=None):
    floats(get(name + '/scale', layer))
    floats(get(name + '/bias', layer))


def dense(name, layer=None):
    linear(get(name + '/kernel', layer), get(name + '/bias', layer))


def parts(name, layer, names):
    """query, key and value as one layer"""
    kernel = np.concatenate([get(f'{name}/{n}/kernel', layer).reshape(768, 768) for n in names], axis=1)
    bias = np.concatenate([get(f'{name}/{n}/bias', layer).reshape(768) for n in names])
    linear(kernel, bias)


def attention_out(name, layer=None):
    linear(get(name + '/out/kernel', layer).reshape(768, 768), get(name + '/out/bias', layer))


def blocks(tower):
    for i in range(12):
        at = tower + '/encoderblock'
        norm(at + '/LayerNorm_0', i)
        parts(at + '/MultiHeadDotProductAttention_0', i, ['query', 'key', 'value'])
        attention_out(at + '/MultiHeadDotProductAttention_0', i)
        norm(at + '/LayerNorm_1', i)
        dense(at + '/MlpBlock_0/Dense_0', i)
        dense(at + '/MlpBlock_0/Dense_1', i)
    norm(tower + '/encoder_norm')


# the words
sp = sentencepiece.SentencePieceProcessor(model_file=words_file)
count = sp.get_piece_size()
normal = {sp.id_to_piece(i): i for i in range(count) if not (sp.is_control(i) or sp.is_byte(i) or sp.is_unused(i) or sp.is_unknown(i))}


def pieces_on_the_way(word):
    """every piece that sentencepiece's BPE makes while it puts [word] together"""
    s = list(word)
    made = set(s)
    while len(s) > 1:
        best, at = None, -1
        for k in range(len(s) - 1):
            i = normal.get(s[k] + s[k + 1])
            if i is not None and (best is None or i < best):
                best, at = i, k
        if best is None:
            break
        s[at:at + 2] = [s[at] + s[at + 1]]
        made.add(s[at])
    return made


arabic = re.compile('[\u0600-\u06ff\ufb50-\ufefc\u200c]')
keep = {p for p in normal if len(p.lstrip('\u2581')) <= 1 or arabic.search(p)}  # every single sign, with and without its space
for word in top_n_list('en', 40000) + top_n_list('fa', 40000):
    for w in (word, '\u2581' + word):
        keep |= {p for p in pieces_on_the_way(w) if p in normal}
ids = [sp.piece_to_id(p) for p in ('<pad>', '<eos>', '<bos>', '<unk>')] + [sp.piece_to_id('<0x%02X>' % b) for b in range(256)]
ids += sorted(normal[p] for p in keep)
words = len(ids)

# the picture side
linear(get('img/embedding/kernel').reshape(768, 768), get('img/embedding/bias'))
floats(get('img/pos_embedding'))
blocks('img/Transformer')
head = 'img/MAPHead_0'
floats(get(head + '/probe'))
parts(head + '/MultiHeadDotProductAttention_0', None, ['query'])
parts(head + '/MultiHeadDotProductAttention_0', None, ['key', 'value'])
attention_out(head + '/MultiHeadDotProductAttention_0')
norm(head + '/LayerNorm_0')
dense(head + '/MlpBlock_0/Dense_0')
dense(head + '/MlpBlock_0/Dense_1')

# the word side
table = get('txt/Embed_0/embedding')[ids]
scale = np.abs(table).max(axis=1) / 127 + 1e-12
floats(scale)
put(np.round(table / scale[:, None]).astype(np.int8).tobytes())
floats(get('txt/pos_embedding'))
blocks('txt/Encoder_0')
dense('txt/head')

put(b'')
words_at = 64 + len(body)
listed = bytearray()
for i in ids:
    p = sp.id_to_piece(i).encode()
    listed.append(len(p))
    listed.extend(p)

header = struct.pack('<4sIIIIff', b'SNS1', words, words_at, len(listed), 768, float(np.exp(get('t')[0])), float(get('b')[0]))
with open(out_file, 'wb') as f:
    f.write(header.ljust(64, b'\0'))
    f.write(body)
    f.write(listed)
print(words, 'word pieces,', (64 + len(body) + len(listed)) // 1_000_000, 'MB')

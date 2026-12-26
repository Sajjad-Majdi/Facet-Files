"""Writes gallery/src/main/assets/kinds.bin: what the search model makes of the words that SenseKinds.kt sorts photos by.
usage: python sense_kinds.py <gemma.facet> <engine> <kinds.bin>
<engine>: jni/sense.c built for this computer (-DSENSE_ALONE) with a small main that reads records (2, n, 0, n ids) from
argv[2] and writes sense_text's 768 floats of each to argv[3]; argv[1] is the model, argv[4] the number of threads.
File: three bytes (how many words in each group), the scale as a big-endian float, then 768 signed bytes a word."""
import struct, subprocess, sys, os, tempfile
import numpy as np
D = None
f=open(sys.argv[1],'rb'); h=struct.unpack('<4sIII',f.read(16)); f.seek(h[2]); b=f.read(h[3])
P=[];i=0
while i<len(b) and len(P)<h[1]:
    n=b[i]; P.append(b[i+1:i+1+n].decode('utf-8','replace')); i+=n+1
AT={p:i for i,p in enumerate(P) if i>=262}
def ids(q,pre="task: search result | query: "):
    t=list((pre+q.lower()).replace(' ','\u2581'))
    while len(t)>1:
        m=min(((AT.get(t[k]+t[k+1],1<<30),k) for k in range(len(t)-1)))
        if m[0]==1<<30: break
        t[m[1]:m[1]+2]=[t[m[1]]+t[m[1]+1]]
    o=[]
    for p in t:
        if p in AT:o.append(AT[p])
        else:o+= [6+x for x in p.replace('\u2581',' ').encode()]
    return o[:64]

PAPERS = ['document','identity card','passport','receipt','invoice','handwritten letter','form','certificate','bank card','page of text']
PEOPLE = ['person','people','portrait of a person','group of people','man','woman','child','selfie']
OTHER = ['animal','landscape','food','building','car','street','flower','room','object','sky','furniture','poster','sign','book cover','screenshot',
         'electronic device','bird','sports field','toy','drawing','screenshot of an app','chat messages on a phone','website','meme','painting','statue','map']
words = PAPERS + PEOPLE + OTHER
with tempfile.TemporaryDirectory() as d:
    a, b = os.path.join(d, 'in'), os.path.join(d, 'out')
    with open(a, 'wb') as g:
        for w in words:
            x = ids(w); g.write(struct.pack('<3i', 2, len(x), 0) + np.array(x, '<i4').tobytes())
    subprocess.run([sys.argv[2], sys.argv[1], a, b, '8'], check=True)
    t = np.fromfile(b, '<f4').reshape(len(words), 768)
k = np.abs(t).max() / 127
open(sys.argv[3], 'wb').write(struct.pack('>3bf', len(PAPERS), len(PEOPLE), len(OTHER), float(k)) + np.round(t / k).astype('i1').tobytes())

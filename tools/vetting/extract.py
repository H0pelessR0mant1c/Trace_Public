import sys, io, random, pyarrow.parquet as pq, soundfile as sf, numpy as np, os
src, out, n = sys.argv[1], sys.argv[2], int(sys.argv[3])
t = pq.read_table(src).to_pylist()
random.Random(7).shuffle(t)
refs = open(os.path.join(out, 'refs.tsv'), 'w')
k = 0
for row in t:
    a, sr = sf.read(io.BytesIO(row['audio']['bytes']), dtype='float32')
    if not (3 <= len(a) / sr <= 20): continue
    name = f"{row['id']}.wav"; sf.write(os.path.join(out, name), a, sr, subtype='PCM_16')
    refs.write(f"{name}\t{row['text']}\n"); k += 1
    if k >= n: break
print(k, 'clips')

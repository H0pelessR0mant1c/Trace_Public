"""Speak passages.tsv with offline piper voices (sherpa-onnx TTS) -> wavs + refs. Test-only.
usage: synth.py <tts-dir> <passages.tsv> <out-dir>"""
import sys, os, random, numpy as np, soundfile as sf, sherpa_onnx
tts_dir, src, out = sys.argv[1:4]
os.makedirs(out, exist_ok=True)
voices = sorted(d for d in os.listdir(tts_dir) if os.path.isdir(os.path.join(tts_dir, d)))
def load(v):
    d = os.path.join(tts_dir, v); onnx = [f for f in os.listdir(d) if f.endswith('.onnx')][0]
    cfg = sherpa_onnx.OfflineTtsConfig(model=sherpa_onnx.OfflineTtsModelConfig(vits=sherpa_onnx.OfflineTtsVitsModelConfig(
        model=os.path.join(d, onnx), tokens=os.path.join(d, 'tokens.txt'), data_dir=os.path.join(d, 'espeak-ng-data')), num_threads=4))
    return sherpa_onnx.OfflineTts(cfg)
tts = {v: load(v) for v in voices}
rows = [l.rstrip('\n').split('\t') for l in open(src)]
rng = random.Random(3)
def say(v, text, speed):
    a = tts[v].generate(text, sid=0, speed=speed)
    x = np.array(a.samples, dtype=np.float32)
    if a.sample_rate != 16000:
        idx = np.arange(0, len(x), a.sample_rate / 16000); x = np.interp(idx, np.arange(len(x)), x).astype(np.float32)
    return x
refs = open(os.path.join(out, 'refs.tsv'), 'w')
for i, (cat, text) in enumerate(rows):
    v = voices[i % len(voices)]; sp = rng.choice([0.95, 1.0, 1.1])
    x = say(v, text, sp)
    x = np.concatenate([np.zeros(3200, np.float32), x, np.zeros(4000, np.float32)])
    name = f'{i:02d}-{cat}.wav'; sf.write(os.path.join(out, name), x, 16000, subtype='PCM_16')
    refs.write(f'{name}\t{cat}\t{text}\n')
# long dictations: 5 passages of ~1–2 min, sentences joined with natural pauses (0.25–0.9 s)
long_src = [t for c, t in rows if c in ('ramble', 'email', 'message', 'aside', 'mixed')]
for k in range(5):
    pick = rng.sample(long_src, 9); v = voices[k % len(voices)]; parts = []
    for t in pick:
        parts.append(say(v, t, 1.0)); parts.append(np.zeros(int(16000 * rng.uniform(0.25, 0.9)), np.float32))
    x = np.concatenate(parts); name = f'long{k}.wav'; sf.write(os.path.join(out, name), x, 16000, subtype='PCM_16')
    refs.write(f'{name}\tlong\t{" ".join(pick)}\n')
print('done', len(rows) + 5, 'files')

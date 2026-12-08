"""Parakeet v2 int8 over the synthesized passages, splitting long audio like ParakeetEngine (20–28 s, quietest 400 ms).
Also records each seam's pause length. usage: transcribe.py <parakeet-dir> <audio-dir> <out.tsv>"""
import sys, os, json, numpy as np, soundfile as sf, sherpa_onnx
d, adir, out = sys.argv[1:4]
LEAD = float(sys.argv[4]) if len(sys.argv) > 4 else 0.0  # seconds of silence before each pass
rec = sherpa_onnx.OfflineRecognizer.from_transducer(encoder=f"{d}/encoder.int8.onnx", decoder=f"{d}/decoder.int8.onnx",
    joiner=f"{d}/joiner.int8.onnx", tokens=f"{d}/tokens.txt", num_threads=4, model_type="nemo_transducer")
def dec(x):
    s = rec.create_stream(); s.accept_waveform(16000, np.concatenate([np.zeros(int(16000 * LEAD), np.float32), x, np.zeros(9600, np.float32)])); rec.decode_stream(s); return s.result.text.strip()
def quietest(pcm, a, b, rate=16000):
    fr = rate // 50; win = 20; n = (b - a) // fr
    e = np.array([np.sum(pcm[a+f*fr:a+(f+1)*fr]**2) for f in range(n)]); c = np.convolve(e, np.ones(win), 'valid')
    return a + (int(np.argmin(c)) + win // 2) * fr
o = open(out, 'w')
for line in open(os.path.join(adir, 'refs.tsv')):
    name, cat, ref = line.rstrip('\n').split('\t')
    x, sr = sf.read(os.path.join(adir, name), dtype='float32')
    if x.ndim > 1: x = x.mean(axis=1).astype(np.float32)  # stereo -> mono
    if sr != 16000: x = np.interp(np.arange(0, len(x), sr / 16000), np.arange(len(x)), x).astype(np.float32)
    pieces, buf = [], x
    while len(buf) >= 28 * 16000:
        cut = quietest(buf, 20 * 16000, 28 * 16000); pieces.append(dec(buf[:cut])); buf = buf[cut:]
    pieces.append(dec(buf))
    o.write(json.dumps({'name': name, 'cat': cat, 'ref': ref, 'pieces': pieces}) + '\n'); o.flush()
print('done')

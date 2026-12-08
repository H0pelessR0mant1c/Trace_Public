import sys, time, wave, resource
import numpy as np
import sherpa_onnx

def rss_mb():
    for l in open('/proc/self/status'):
        if l.startswith('VmRSS'): return int(l.split()[1]) / 1024

def load_wav(p, max_s):
    w = wave.open(p); sr = w.getframerate(); ch = w.getnchannels()
    a = np.frombuffer(w.readframes(w.getnframes()), dtype=np.int16).astype(np.float32) / 32768
    if ch > 1: a = a.reshape(-1, ch).mean(1)
    if sr != 16000:
        idx = np.arange(0, len(a), sr / 16000); a = np.interp(idx, np.arange(len(a)), a).astype(np.float32)
    return a[:int(16000 * max_s)]

d = sys.argv[1]
r0 = rss_mb(); t = time.monotonic()
rec = sherpa_onnx.OfflineRecognizer.from_transducer(
    encoder=f"{d}/encoder.int8.onnx", decoder=f"{d}/decoder.int8.onnx", joiner=f"{d}/joiner.int8.onnx",
    tokens=f"{d}/tokens.txt", num_threads=4, model_type="nemo_transducer", decoding_method="greedy_search")
print(f"load {time.monotonic()-t:.2f}s rss_delta {rss_mb()-r0:.0f}MB")
for p in sys.argv[2:]:
    a = load_wav(p, 12)
    for run in range(2):  # second run = warm
        s = rec.create_stream(); s.accept_waveform(16000, a)
        t = time.monotonic(); rec.decode_stream(s); dt = (time.monotonic() - t) * 1000
    print(f"{p.split('/')[-1]} {len(a)/16000:.1f}s decode(warm) {dt:.0f}ms peak_rss {resource.getrusage(resource.RUSAGE_SELF).ru_maxrss/1024:.0f}MB\n  {s.result.text}")

import sys, time, wave, resource, os
import numpy as np
from moonshine_voice.transcriber import Transcriber
from moonshine_voice import ModelArch

def rss_mb():
    with open('/proc/self/status') as f:
        for l in f:
            if l.startswith('VmRSS'): return int(l.split()[1])/1024

def load_wav(p):
    w = wave.open(p); sr = w.getframerate(); n = w.getnframes(); ch = w.getnchannels()
    a = np.frombuffer(w.readframes(n), dtype=np.int16).astype(np.float32)/32768
    if ch > 1: a = a.reshape(-1, ch).mean(1)
    if sr != 16000:
        idx = np.arange(0, len(a), sr/16000); a = np.interp(idx, np.arange(len(a)), a).astype(np.float32)
    return a

model_dir, arch = sys.argv[1], ModelArch[sys.argv[2]]
r0 = rss_mb(); t = time.monotonic()
import os
opts = {"vad_threshold": os.environ.get("VAD", "0.5"), "vad_max_segment_duration": "30", "return_audio_data": "false"}
tr = Transcriber(model_dir, arch, options=opts)
print(f"load {time.monotonic()-t:.2f}s rss_delta {rss_mb()-r0:.0f}MB")
for p in sys.argv[3:]:
    a = load_wav(p)[:16000*12]
    s = tr.create_stream(); s.start()
    for i in range(0, len(a), 1280):  # 80 ms chunks, like AudioRecord
        s.add_audio(a[i:i+1280].tolist(), 16000)
    t = time.monotonic(); res = s.stop(); dt = (time.monotonic()-t)*1000
    text = " ".join(l.text for l in res.lines)
    print(f"{os.path.basename(p)} {len(a)/16000:.1f}s release->text {dt:.0f}ms peak_rss {resource.getrusage(resource.RUSAGE_SELF).ru_maxrss/1024:.0f}MB\n  {text}")
    s.close() if hasattr(s,'close') else None

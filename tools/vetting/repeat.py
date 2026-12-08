import sys, os, wave, numpy as np, time
from moonshine_voice.transcriber import Transcriber
from moonshine_voice import ModelArch
def load(p):
    w = wave.open(p); a = np.frombuffer(w.readframes(w.getnframes()), dtype=np.int16).astype(np.float32) / 32768
    return a[:16000 * 12]
opts = {"vad_threshold": os.environ["VAD"], "vad_max_segment_duration": "30", "return_audio_data": "false"}
tr = Transcriber(sys.argv[1], ModelArch[sys.argv[2]], update_interval=0.3, options=opts)
s = tr.create_stream()
for p in sys.argv[3:]:
    a = load(p); s.start()
    for i in range(0, len(a), 640): s.add_audio(a[i:i+640].tolist(), 16000)
    t = time.monotonic(); r = s.stop(); dt = (time.monotonic() - t) * 1000
    print(f"{os.path.basename(p):18s} {dt:5.0f}ms lines={len(r.lines)} :: {' | '.join(l.text for l in r.lines)}")

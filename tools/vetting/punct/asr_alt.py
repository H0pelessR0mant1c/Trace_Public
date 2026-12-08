"""Other speech models on the real-speech set: punctuation straight from the recogniser, plus WER.
usage: asr_alt.py <canary|whisper> <model-dir> <audio-dir> <refs.jsonl> <out-asr.jsonl>"""
import sys, os, json, time, numpy as np, soundfile as sf, sherpa_onnx, jiwer, re
kind, d, adir, refs, outp = sys.argv[1:6]
if kind == "canary":
    rec = sherpa_onnx.OfflineRecognizer.from_nemo_canary(encoder=f"{d}/encoder.int8.onnx", decoder=f"{d}/decoder.int8.onnx",
        tokens=f"{d}/tokens.txt", src_lang="en", tgt_lang="en", num_threads=4)
else:
    rec = sherpa_onnx.OfflineRecognizer.from_whisper(encoder=f"{d}/turbo-encoder.int8.onnx", decoder=f"{d}/turbo-decoder.int8.onnx",
        tokens=f"{d}/turbo-tokens.txt", language="en", num_threads=4)
norm = jiwer.Compose([jiwer.ToLowerCase(), jiwer.SubstituteRegexes({r"[^a-z0-9' ]": " "}), jiwer.RemoveMultipleSpaces(), jiwer.Strip()])
o = open(outp, "w"); R = []; H = []; t_tot = 0; a_tot = 0
for l in open(refs):
    j = json.loads(l); x, sr = sf.read(os.path.join(adir, j["name"]), dtype="float32")
    if x.ndim > 1: x = x.mean(1).astype(np.float32)
    if sr != 16000: x = np.interp(np.arange(0, len(x), sr / 16000), np.arange(len(x)), x).astype(np.float32)
    s = rec.create_stream(); s.accept_waveform(16000, np.concatenate([np.zeros(4800, np.float32), x, np.zeros(9600, np.float32)]))
    t = time.monotonic(); rec.decode_stream(s); t_tot += time.monotonic() - t; a_tot += len(x) / 16000
    hyp = s.result.text.strip(); R.append(norm(j["ref"])); H.append(norm(hyp))
    o.write(json.dumps({"name": j["name"], "cat": "real", "ref": j["ref"], "pieces": [hyp]}) + "\n")
print(f"{kind}: WER {100*jiwer.wer(R, H):.2f}%  RTF {t_tot/a_tot:.3f}")

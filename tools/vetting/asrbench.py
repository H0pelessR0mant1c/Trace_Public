"""Usage: asrbench.py <kind> <model_dir> <wav_dir> [--trim] [--pad SEC] [--n N] [--hotwords "a,b"]
kind: parakeet | qwen3 | funasr. Prints WER, decode time, peak RSS, and per-clip hyps to a jsonl."""
import sys, os, time, json, re, resource, argparse
import numpy as np, soundfile as sf, sherpa_onnx, jiwer
ap = argparse.ArgumentParser()
ap.add_argument('kind'); ap.add_argument('model'); ap.add_argument('wavs')
ap.add_argument('--trim', action='store_true'); ap.add_argument('--pad', type=float, default=0.0); ap.add_argument('--lead', type=float, default=0.0)
ap.add_argument('--n', type=int, default=10**9); ap.add_argument('--threads', type=int, default=4)
ap.add_argument('--hotwords', default=''); ap.add_argument('--out', default='')
a = ap.parse_args()
def rss(): return resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024
d = a.model; t0 = time.monotonic()
if a.kind == 'parakeet':
    rec = sherpa_onnx.OfflineRecognizer.from_transducer(encoder=f"{d}/encoder.int8.onnx", decoder=f"{d}/decoder.int8.onnx",
        joiner=f"{d}/joiner.int8.onnx", tokens=f"{d}/tokens.txt", num_threads=a.threads, model_type="nemo_transducer")
elif a.kind == 'qwen3':
    rec = sherpa_onnx.OfflineRecognizer.from_qwen3_asr(conv_frontend=f"{d}/conv_frontend.onnx", encoder=f"{d}/encoder.int8.onnx",
        decoder=f"{d}/decoder.int8.onnx", tokenizer=f"{d}/tokenizer", num_threads=a.threads, hotwords=a.hotwords)
elif a.kind == 'funasr':
    import inspect; print(inspect.signature(sherpa_onnx.OfflineRecognizer.from_funasr_nano))
    rec = sherpa_onnx.OfflineRecognizer.from_funasr_nano(encoder_adaptor=f"{d}/encoder_adaptor.int8.onnx", llm=f"{d}/llm.int8.onnx",
        embedding=f"{d}/embedding.int8.onnx", tokenizer=f"{d}/Qwen3-0.6B", num_threads=a.threads)
load_s = time.monotonic() - t0; load_rss = rss()
norm = jiwer.Compose([jiwer.ToLowerCase(), jiwer.SubstituteRegexes({r"[^a-z0-9' ]": " "}), jiwer.RemoveMultipleSpaces(), jiwer.Strip()])
refs = [l.rstrip('\n').split('\t') for l in open(os.path.join(a.wavs, 'refs.tsv'))][:a.n]
R, H, times, audio_s, lastdrop = [], [], [], 0.0, 0
out = open(a.out, 'w') if a.out else None
for name, ref in refs:
    x, sr = sf.read(os.path.join(a.wavs, name), dtype='float32')
    if a.trim:  # cut right after the last speech (20 ms frames over 5% of peak energy) — like an instant release
        f = 320; e = np.array([np.sqrt(np.mean(x[i:i+f]**2)) for i in range(0, len(x) - f, f)])
        last = np.nonzero(e > 0.05 * e.max())[0][-1]; x = x[:(last + 1) * f]
    if a.pad: x = np.concatenate([x, np.zeros(int(sr * a.pad), np.float32)])
    if a.lead: x = np.concatenate([np.zeros(int(sr * a.lead), np.float32), x])
    s = rec.create_stream(); s.accept_waveform(sr, x)
    t = time.monotonic(); rec.decode_stream(s); dt = time.monotonic() - t
    hyp = s.result.text.strip(); times.append(dt); audio_s += len(x) / sr
    r, h = norm(ref), norm(hyp); R.append(r); H.append(h)
    if r.split() and (not h.split() or h.split()[-1] != r.split()[-1]): lastdrop += 1
    if out: out.write(json.dumps({'name': name, 'ref': ref, 'hyp': hyp, 's': dt}) + '\n')
w = jiwer.wer(R, H)
print(json.dumps({'kind': a.kind, 'trim': a.trim, 'pad': a.pad, 'n': len(R), 'wer': round(w * 100, 2),
    'last_word_wrong_pct': round(100 * lastdrop / len(R), 1), 'load_s': round(load_s, 1), 'rss_after_load_mb': round(load_rss),
    'peak_rss_mb': round(rss()), 'rtf': round(sum(times) / audio_s, 3), 'p50_ms': round(1000 * sorted(times)[len(times)//2]),
    'audio_s': round(audio_s)}))

"""Pause after each full stop Parakeet writes, split by whether the reference also ends a sentence there."""
import sys, os, json, re, difflib, numpy as np, soundfile as sf, sherpa_onnx
d, adir, refs = sys.argv[1:4]
rec = sherpa_onnx.OfflineRecognizer.from_transducer(encoder=f"{d}/encoder.int8.onnx", decoder=f"{d}/decoder.int8.onnx",
    joiner=f"{d}/joiner.int8.onnx", tokens=f"{d}/tokens.txt", num_threads=4, model_type="nemo_transducer")
true_p, false_p = [], []
for l in open(refs):
    j = json.loads(l); x, sr = sf.read(os.path.join(adir, j['name']), dtype='float32')
    if x.ndim > 1: x = x.mean(1).astype(np.float32)
    s = rec.create_stream(); s.accept_waveform(sr, np.concatenate([np.zeros(4800, np.float32), x, np.zeros(9600, np.float32)])); rec.decode_stream(s)
    toks, ts = s.result.tokens, s.result.timestamps
    # rebuild words with start/end time and trailing mark
    words = []
    for t, tt in zip(toks, ts):
        if t.strip() in ('.', ',', '?', '!'):
            if words: words[-1][0] += t.strip()      # mark: don't move the word's end time
        elif t.startswith((' ', '▁')) or not words: words.append([t.strip().lstrip('▁'), tt, tt])
        else: words[-1][0] += t; words[-1][2] = tt
    H = [(re.sub(r"[^\w']", "", w).lower(), w[-1] if w and w[-1] in '.,?!' else '', a, b) for w, a, b in words]
    R = [(m.group(1).lower(), m.group(2)[:1]) for m in re.finditer(r"([\w']+)([,.?!]*)", j['ref'])]
    sm = difflib.SequenceMatcher(a=[h[0] for h in H], b=[r[0] for r in R], autojunk=False)
    for a, b, n in sm.get_matching_blocks():
        for k in range(n):
            h = H[a + k]
            if h[1] == '.' and a + k + 1 < len(H):
                gap = H[a + k + 1][2] - h[3]  # next word start - this word end
                (true_p if R[b + k][1] in '.?!' and R[b + k][1] else false_p).append(gap)
q = lambda v: [round(float(np.percentile(v, p)), 2) for p in (10, 25, 50, 75, 90)] if v else []
print(f"true full stops {len(true_p)}: pause percentiles 10/25/50/75/90 = {q(true_p)} s")
print(f"false full stops {len(false_p)}: pause percentiles 10/25/50/75/90 = {q(false_p)} s")
for th in (0.3, 0.45, 0.6, 0.8):
    print(f"  demote '.' when pause < {th}s: removes {sum(g < th for g in false_p)}/{len(false_p)} false, {sum(g < th for g in true_p)}/{len(true_p)} true")

import sys, os, json, numpy as np, soundfile as sf, sherpa_onnx, jiwer
d, wavs = sys.argv[1], sys.argv[2]
rec = sherpa_onnx.OfflineRecognizer.from_transducer(encoder=f"{d}/encoder.int8.onnx", decoder=f"{d}/decoder.int8.onnx",
    joiner=f"{d}/joiner.int8.onnx", tokens=f"{d}/tokens.txt", num_threads=4, model_type="nemo_transducer")
refs = [l.rstrip('\n').split('\t') for l in open(os.path.join(wavs, 'refs.tsv'))]
norm = jiwer.Compose([jiwer.ToLowerCase(), jiwer.SubstituteRegexes({r"[^a-z0-9' ]": " "}), jiwer.RemoveMultipleSpaces(), jiwer.Strip()])
def dec(x):
    s = rec.create_stream(); s.accept_waveform(16000, np.concatenate([x, np.zeros(9600, np.float32)])); rec.decode_stream(s); return s.result.text.strip()
def quietest(pcm, a, b, rate=16000):  # same as PauseFinder.quietestCut
    fr = rate // 50; win = 20; n = (b - a) // fr
    e = np.array([np.sum(pcm[a+f*fr:a+(f+1)*fr]**2) for f in range(n)]); c = np.convolve(e, np.ones(win), 'valid')
    return a + (int(np.argmin(c)) + win // 2) * fr
for group in range(3):
    sel = refs[group*12:(group+1)*12]
    audio = np.concatenate([np.concatenate([sf.read(os.path.join(wavs, n), dtype='float32')[0], np.zeros(4000, np.float32)]) for n, _ in sel])
    ref = ' '.join(r for _, r in sel)
    # chunked exactly like ParakeetEngine: split whenever the buffer reaches 28 s
    texts, buf = [], audio.copy()
    while len(buf) >= 28 * 16000:
        cut = quietest(buf, 20 * 16000, 28 * 16000); texts.append(dec(buf[:cut])); buf = buf[cut:]
    texts.append(dec(buf))
    chunked = ' '.join(texts)
    print(json.dumps({'minutes': round(len(audio)/16000/60, 2), 'pieces': len(texts), 'wer_chunked': round(100*jiwer.wer(norm(ref), norm(chunked)), 2),
        'ref_words': len(ref.split()), 'hyp_words': len(chunked.split())}))

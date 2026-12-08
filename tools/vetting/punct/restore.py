"""Dedicated punctuation models on Parakeet's output: strip its marks, restore with the model, re-case.
usage: restore.py <sherpa|horizon> <model-dir> <asr.jsonl> <out-asr.jsonl>  (output feeds eval.sh like ASR output)"""
import sys, json, re, os
kind, mdir, inp, outp = sys.argv[1:5]
COMMON = set(open(os.path.join(os.path.dirname(__file__), 'common_words.txt')).read().split())
def prep(text):
    """Remove marks; lowercase a capital that only came from a sentence start (keep names, I)."""
    words = text.split(); out = []; start = True
    for w in words:
        core = re.sub(r"[.,;:!?]+$", "", w)
        if start and core[:1].isupper() and core.lower() in COMMON and core != "I" and not core.startswith("I'"):
            core = core[:1].lower() + core[1:]
        out.append(core); start = bool(re.search(r"[.!?]$", w))
    return " ".join(out)
def recase(t):
    t = re.sub(r"(^|[.!?]\s+)([a-z])", lambda m: m.group(1) + m.group(2).upper(), t.strip())
    return re.sub(r"\bi\b", "I", t)
if kind == "sherpa":
    import sherpa_onnx
    p = sherpa_onnx.OnlinePunctuation(sherpa_onnx.OnlinePunctuationConfig(model_config=sherpa_onnx.OnlinePunctuationModelConfig(
        cnn_bilstm=f"{mdir}/model.int8.onnx", bpe_vocab=f"{mdir}/bpe.vocab", num_threads=2)))
    def restore(t): return p.add_punctuation_with_case(t.lower())
else:
    import numpy as np, onnxruntime as ort
    from tokenizers import Tokenizer
    tok = Tokenizer.from_file(f"{mdir}/tokenizer.json")
    cfg = json.load(open(f"{mdir}/config.json")); id2 = {int(k): v for k, v in cfg["id2label"].items()}
    sess = ort.InferenceSession(f"{mdir}/onnx/model_quantized.onnx", providers=["CPUExecutionProvider"])
    names = [i.name for i in sess.get_inputs()]
    cls, sep = tok.token_to_id("[CLS]") or tok.token_to_id("<s>"), tok.token_to_id("[SEP]") or tok.token_to_id("</s>")
    def restore(t):
        enc = tok.encode(t, add_special_tokens=False)
        ids = [cls] + enc.ids[:500] + [sep]
        feed = {"input_ids": np.array([ids], dtype=np.int64)}
        if "attention_mask" in names: feed["attention_mask"] = np.ones((1, len(ids)), dtype=np.int64)
        pred = sess.run(None, feed)[0][0, 1:-1].argmax(-1)
        res, prev = [], 0
        for (s, e), lab in zip(enc.offsets[:500], pred):
            lab = id2[int(lab)]
            if lab == "0" or e <= s or not (e == len(t) or t[e] == " "): continue
            res.append(t[prev:e] + (" -" if lab == "-" else lab)); prev = e
        return "".join(res) + t[prev:]
o = open(outp, "w")
for l in open(inp):
    j = json.loads(l)
    text = " ".join(j["pieces"])
    j["pieces"] = [recase(restore(prep(text)))]
    o.write(json.dumps(j) + "\n")
print("done")

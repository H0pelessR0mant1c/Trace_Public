"""Scores a cleanup model (HF dir, optionally + LoRA adapter) on a test set the way the app runs it: windows of
<= 60 words, greedy, the app's prompt, then CleanupGuard + Quotes.sanitize. Prints score.py for the raw model output
and for what the app would type, plus guard rejections and word error rate (input vs output).
usage: eval_hf.py <model-dir> <out-prefix> [--adapter dir] [--test e22_test.jsonl] [--label name]"""
import argparse
import collections
import json
import os
import subprocess
import sys
import time

import torch
from transformers import AutoModelForCausalLM, AutoTokenizer

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from llm_lib import END, MIN_WORDS, edit_distance, post, prompt, words  # noqa: E402
from rules import windows  # noqa: E402

REPO = os.path.dirname(os.path.dirname(HERE))


def load(model_dir, adapter=None):
    tok = AutoTokenizer.from_pretrained(model_dir)
    tok.padding_side = "left"
    model = AutoModelForCausalLM.from_pretrained(model_dir, dtype=torch.bfloat16, use_kernels=False).cuda().eval()
    if adapter:
        from peft import PeftModel
        model = PeftModel.from_pretrained(model, adapter).merge_and_unload().eval()
    return tok, model


@torch.no_grad()
def generate(tok, model, texts, bs=16, max_new=256):
    outs = [None] * len(texts)
    order = sorted(range(len(texts)), key=lambda i: len(texts[i]))
    end_id = tok.convert_tokens_to_ids(END)
    for s in range(0, len(order), bs):
        idx = order[s:s + bs]
        enc = tok([prompt(texts[i]) for i in idx], return_tensors="pt", padding=True, add_special_tokens=False).to("cuda")
        g = model.generate(**enc, max_new_tokens=max_new, do_sample=False, eos_token_id=end_id, pad_token_id=tok.pad_token_id)
        for k, i in enumerate(idx):
            outs[i] = tok.decode(g[k, enc["input_ids"].shape[1]:], skip_special_tokens=True).strip()
    return outs


def run(tok, model, rows, out_prefix, label, gen=None, test=None):
    wins = []
    for r in rows:
        ws = windows(r["input"]) if len(words(r["input"])) >= MIN_WORDS else []
        wins += [(r["name"], w) for w in ws]
    t0 = time.time()
    outs = (gen or (lambda xs: generate(tok, model, xs)))([w for _, w in wins])
    el = time.time() - t0
    raw, typed, reasons = collections.defaultdict(list), collections.defaultdict(list), collections.Counter()
    for (name, w), o in zip(wins, outs):
        raw[name].append(o)
        p, why = post(w, o)
        typed[name].append(p); reasons[why] += 1
    wer_n = wer_d = 0
    for tag, d in (("raw", raw), ("app", typed)):
        with open(f"{out_prefix}.{tag}.jsonl", "w", encoding="utf-8") as f:
            for r in rows:
                out = " ".join(d[r["name"]]) if r["name"] in d else r["input"]
                f.write(json.dumps({"name": r["name"], "out": out}, ensure_ascii=False) + "\n")
                if tag == "app":
                    a, b = words(r["input"]), words(out)
                    wer_n += edit_distance(a, b); wer_d += len(a)
    res = {}
    for tag in ("raw", "app"):
        p = subprocess.run([sys.executable, os.path.join(REPO, "tools", "vetting", "punct", "score.py"), test or args.test,
                            f"{out_prefix}.{tag}.jsonl", f"{label} [{tag}]"], capture_output=True, text=True, encoding="utf-8",
                           env=dict(os.environ, PYTHONUTF8="1"))
        print(p.stdout.rstrip()); res[tag] = p.stdout
    print(f"  guard: {dict(reasons)}   WER input->app {100 * wer_n / max(wer_d, 1):.1f}%   {len(wins)} windows in {el:.0f}s")
    return res


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("model"); ap.add_argument("out")
    ap.add_argument("--adapter")
    ap.add_argument("--test", default=os.path.join(HERE, "data", "e22_test.jsonl"))
    ap.add_argument("--label")
    args = ap.parse_args()
    rows = [json.loads(l) for l in open(args.test, encoding="utf-8")]
    tok, model = load(args.model, args.adapter)
    run(tok, model, rows, args.out, args.label or os.path.basename(args.adapter or args.model))

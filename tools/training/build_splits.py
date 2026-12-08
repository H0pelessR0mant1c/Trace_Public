"""Combines pair sources into train/val files ({src, kind, input, target} per line), holding out 5% for validation.
  --syn  <pairs.jsonl>:<n>   synthetic pairs from synth.py (take n)
  --asr  <asr.jsonl>:<n>     real pairs from asr_pairs.py; target = transfer(input, ref), n=0 for all
Real pairs are also given without Trace's rules (Parakeet's raw text) for a share of clips with no fillers.
Inputs that need no change are capped (--max-same) so the model doesn't learn to copy.
usage: build_splits.py <out-dir> [--syn f:n]... [--asr f:n]... [--seed S]"""
import argparse
import json
import os
import random
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from pairs_lib import transfer  # noqa: E402

ap = argparse.ArgumentParser()
ap.add_argument("out")
ap.add_argument("--syn", action="append", default=[])
ap.add_argument("--asr", action="append", default=[])
ap.add_argument("--seed", type=int, default=7)
ap.add_argument("--val", type=float, default=0.05)
ap.add_argument("--max-same", type=float, default=0.25)
ap.add_argument("--p-raw", type=float, default=0.15)
a = ap.parse_args()
rng = random.Random(a.seed)


def spec(s):
    f, _, n = s.rpartition(":")
    return f, int(n)


rows = []
for s in a.syn:
    f, n = spec(s)
    got = [json.loads(l) for l in open(f, encoding="utf-8")]
    rng.shuffle(got)
    rows += [{"src": r["src"], "kind": "syn", "input": r["input"], "target": r["target"]} for r in got[:n or None]]
    print(f"{f}: {min(n or len(got), len(got))}")

FILLER = re.compile(r"(?i)\b(um+|uh+m*|uhm|erm?|hmm+|mm+)\b")
for s in a.asr:
    f, n = spec(s)
    got = [json.loads(l) for l in open(f, encoding="utf-8")]
    rng.shuffle(got)
    k = bad = 0
    for r in got:
        if n and k >= n:
            break
        inp = r["input"]
        if r["parakeet"] and not FILLER.search(r["parakeet"]) and rng.random() < a.p_raw:
            inp = r["parakeet"]
        if not 6 <= len(inp.split()) <= 60:
            continue
        tgt = transfer(inp, r["ref"])
        if not tgt:
            bad += 1
            continue
        rows.append({"src": r["src"], "kind": "asr", "input": inp, "target": tgt}); k += 1
    print(f"{f}: {k} (dropped {bad} where ASR and reference differ too much)")

# Trace's rules sometimes quote direct speech in the input; targets never have quotes. Such a pair would teach the model
# to strip the rules' quotes, so drop it.
QUOTE = re.compile(r"[\"“”]")
nq = len(rows)
rows = [r for r in rows if not (QUOTE.search(r["input"]) and not QUOTE.search(r["target"]))]
print(f"dropped {nq - len(rows)} pairs whose input has quotes the target lacks")
same = [r for r in rows if r["input"] == r["target"]]
diff = [r for r in rows if r["input"] != r["target"]]
cap = int(a.max_same / (1 - a.max_same) * len(diff))
rng.shuffle(same)
rows = diff + same[:cap]
rng.shuffle(rows)
print(f"needs a change: {len(diff)}, unchanged kept {min(cap, len(same))} of {len(same)}")

os.makedirs(a.out, exist_ok=True)
nv = int(len(rows) * a.val)
for name, part in (("val", rows[:nv]), ("train", rows[nv:])):
    with open(os.path.join(a.out, f"{name}.jsonl"), "w", encoding="utf-8") as fo:
        for r in part:
            fo.write(json.dumps(r, ensure_ascii=False) + "\n")
    print(name, len(part))

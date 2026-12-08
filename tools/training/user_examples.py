"""Turns the phone's "Export for training" file (Settings → Privacy) into training pairs and a held-out test set.
Each exported line: {"input": what the speech model heard, "trace": what Trace typed, "target": your final text, "edited"}.
The model's input is the heard text after Trace's rules (rules.py, the Python port), as on the phone.
usage: user_examples.py <export.jsonl> <out-dir> [--test-share 0.2] [--seed 7]
writes  <out-dir>/user_pairs.jsonl  ({src, input, target}; use with build_splits.py --syn f:0, weight by repeating)
        <out-dir>/user_test.jsonl   ({name, cat, ref, input}; score with tools/vetting/punct/score.py)"""
import argparse, json, os, random, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from rules import cleanup  # noqa: E402

ap = argparse.ArgumentParser(); ap.add_argument("export"); ap.add_argument("out")
ap.add_argument("--test-share", type=float, default=0.2); ap.add_argument("--seed", type=int, default=7)
a = ap.parse_args()
rows = [json.loads(l) for l in open(a.export, encoding="utf-8") if l.strip()]
rows = [r for r in rows if r.get("input", "").strip() and r.get("target", "").strip()]
random.Random(a.seed).shuffle(rows)
n_test = int(len(rows) * a.test_share)
os.makedirs(a.out, exist_ok=True)
with open(os.path.join(a.out, "user_test.jsonl"), "w", encoding="utf-8") as ft, \
     open(os.path.join(a.out, "user_pairs.jsonl"), "w", encoding="utf-8") as fp:
    for i, r in enumerate(rows):
        inp = cleanup(r["input"])
        if i < n_test:
            ft.write(json.dumps({"name": f"user-{i:04d}", "cat": "user", "ref": r["target"], "input": inp}, ensure_ascii=False) + "\n")
        else:
            fp.write(json.dumps({"src": "user", "input": inp, "target": r["target"]}, ensure_ascii=False) + "\n")
print(f"{len(rows)} examples: {n_test} held out for testing, {len(rows) - n_test} for training "
      f"({sum(1 for r in rows if r.get('edited'))} edited by you)")

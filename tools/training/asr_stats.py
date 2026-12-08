"""How Parakeet+rules punctuation compares with a dataset's human references (asr_pairs.py output). A dataset Parakeet
was trained on shows a high comma recall (VoxPopuli: ~0.8); Earnings-22, the test set, ~0.35. Only the first case is
useless for training.
usage: asr_stats.py <pairs.jsonl>... [--n N]"""
import argparse
import json
import os
import sys
from collections import Counter

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from pairs_lib import mark_confusion, transfer  # noqa: E402

ap = argparse.ArgumentParser()
ap.add_argument("pairs", nargs="+")
ap.add_argument("--n", type=int, default=3000)
a = ap.parse_args()
for path in a.pairs:
    rows = [json.loads(l) for l in open(path, encoding="utf-8")][:a.n]
    c = mark_confusion([(r["input"], r["ref"]) for r in rows if r["input"]])
    ref_c = sum(v for (rm, _), v in c.items() if rm == ",")
    inp_c = sum(v for (_, im), v in c.items() if im == ",")
    both = c[(",", ",")]
    ref_s = sum(v for (rm, _), v in c.items() if rm in ".?!")
    stop_hit = sum(v for (rm, im), v in c.items() if rm in ".?!" and im in ".?!")
    inp_s = sum(v for (_, im), v in c.items() if im in ".?!")
    ok = sum(1 for r in rows if r["input"] and transfer(r["input"], r["ref"]))
    hours = sum(r.get("dur", 0) for r in rows) / 3600
    print(f"{os.path.basename(path)}: {len(rows)} clips, {hours:.1f} h, transfer ok {ok / len(rows):.0%}")
    print(f"  comma  recall {both / max(ref_c, 1):.2f}  precision {both / max(inp_c, 1):.2f}  (ref commas {ref_c})")
    print(f"  stop   recall {stop_hit / max(ref_s, 1):.2f}  precision {stop_hit / max(inp_s, 1):.2f}")
    print("  top confusions (ref, input):", Counter({k: v for k, v in c.items() if k[0] != k[1]}).most_common(6))

"""Builds data/lower_words.txt: words that are (almost) always lower-case mid-sentence in conversational text. transfer()
uses it for uncased references (GigaSpeech), to lower-case a word Parakeet capitalised only because it started one of
its own sentences.
usage: lower_words.py <text.txt>... [--max-lines N]"""
import argparse
import os
import re
from collections import Counter

ap = argparse.ArgumentParser()
ap.add_argument("text", nargs="+")
ap.add_argument("--max-lines", type=int, default=3_000_000)
a = ap.parse_args()
low, up = Counter(), Counter()
WORD = re.compile(r"^[A-Za-z][a-z']*$")
for path in a.text:
    with open(path, encoding="utf-8") as f:
        for n, line in enumerate(f):
            if n >= a.max_lines:
                break
            ws = line.split()
            for i in range(1, len(ws)):
                if ws[i - 1][-1:] in ".?!:\"":
                    continue
                w = ws[i].strip(".,?!;:\"()")
                if not WORD.match(w) or w == "I" or w.startswith("I'"):
                    continue
                (up if w[0].isupper() else low)[w.lower()] += 1
keep = sorted(w for w, c in low.items() if c >= 20 and c >= 19 * up[w])
out = os.path.join(os.path.dirname(os.path.abspath(__file__)), "data", "lower_words.txt")
with open(out, "w", encoding="utf-8") as f:
    f.write("\n".join(keep) + "\n")
print(f"{len(keep)} words -> {out}")

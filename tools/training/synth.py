"""Synthetic pairs: clean punctuated text (target) -> text that looks like Parakeet + Trace's rules (input).
Noise per passage: drop most commas, split sentences at "pauses" (comma or before and/but/so -> full stop), run some
sentences together, ? and ! -> full stop, rarely fillers / repeated words / homophone swaps. Then Trace's rules
(rules.py) on most inputs. Samples where the rules change words are skipped, so the target keeps the input's words.
usage: synth.py <text.txt> <out.jsonl> <src> <n> [--seed S] [--join 1-3]"""
import argparse
import json
import os
import random
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from pairs_lib import END, detok, fix_case, norm, toks  # noqa: E402
from rules import cleanup, comma_before_clause  # noqa: E402

CONJ = {"and", "but", "so", "because", "which", "or", "then"}
FILLERS = ["um", "uh", "um", "uh", "uh"]
HOMO = [("their", "there"), ("there", "their"), ("your", "you're"), ("you're", "your"), ("to", "too"), ("then", "than"),
        ("than", "then"), ("its", "it's"), ("it's", "its"), ("here", "hear"), ("where", "wear"), ("know", "no"),
        ("right", "write"), ("whether", "weather"), ("affect", "effect"), ("accept", "except"), ("our", "are"),
        ("week", "weak"), ("buy", "by"), ("piece", "peace"), ("meet", "meat"), ("would", "wood"), ("weight", "wait")]
HOMO_D = {}
for a, b in HOMO:
    HOMO_D.setdefault(a, []).append(b)


def clean_target(t):
    """Normalise a source passage into a target, or None if it has things the cleanup model shouldn't produce."""
    if re.search(r"[\"“”()\[\]{}<>*#@_/\\|~^=+]|https?:|\.\.\.|…", t):
        return None
    t = re.sub(r"\s*(?:—|–| - | -- )\s*", ", ", t)
    t = t.replace("’", "'").replace(";", ".")
    t = re.sub(r":(?!\d)", ",", t)
    t = re.sub(r",\s*,", ",", t)
    t = " ".join(t.split())
    if not t or t[-1] not in ".?!":
        return None
    tk = fix_case(toks(t))
    if not 6 <= len(tk) <= 60:
        return None
    return detok(tk)


NOISE = "v1"


def noise(target, rng):
    T = toks(target)
    p_drop = rng.uniform(0.35, 0.95)
    if NOISE == "v1":
        p_pause, p_conj, p_runon = rng.uniform(0.0, 0.25), rng.uniform(0.0, 0.3), rng.uniform(0.0, 0.15)
        p_midstop = 0.0
    else:
        # v2: Parakeet on real speech over-splits (a full stop at every pause) far more than it runs sentences
        # together, so: more pause stops, few run-ons, and stops mid-clause where the target has nothing.
        p_pause, p_conj, p_runon = rng.uniform(0.0, 0.45), rng.uniform(0.0, 0.45), rng.uniform(0.0, 0.05)
        p_midstop = rng.uniform(0.0, 0.03)
    p_dot2comma = rng.uniform(0.0, 0.08)
    p_spurious = rng.uniform(0.0, 0.015)
    out = []
    for i, (w, m) in enumerate(T):
        nxt = norm(T[i + 1][0]) if i + 1 < len(T) else ""
        last = i == len(T) - 1
        if m == ",":
            r = rng.random()
            m = "." if r < p_pause else ("" if r < p_pause + p_drop else ",")
        elif m in END and not last:
            if m != "." and rng.random() < 0.6:
                m = "."
            r = rng.random()
            if r < p_runon:
                m = ""
            elif r < p_runon + p_dot2comma:
                m = ","
        elif m == "?" and last and rng.random() < 0.3:
            m = "."
        elif m == "!" and rng.random() < 0.7:
            m = "."
        elif not m and not last:
            if nxt in CONJ and rng.random() < p_conj:
                m = "."
            elif rng.random() < p_spurious:
                m = ","
            elif i >= 2 and rng.random() < p_midstop:
                m = "."
        out.append([w, m])
    if out[-1][1] not in END and rng.random() < 0.8:
        out[-1][1] = "."
    # a sentence start that is no longer one is lower-cased, unless the word is capitalised mid-sentence elsewhere
    names = {w for i, (w, _) in enumerate(T) if i and T[i - 1][1] not in END and w[:1].isupper()}
    for i in range(1, len(out)):
        w = out[i][0]
        if T[i - 1][1] in END and out[i - 1][1] not in END and w not in names and not re.match(r"^I('|$)", w):
            out[i][0] = w[:1].lower() + w[1:]
    # word-level noise (the target keeps the clean words)
    extra = rng.random()
    words = []
    for w, m in out:
        if extra < 0.15 and rng.random() < 0.04:
            words.append([rng.choice(FILLERS), ","] if rng.random() < 0.3 else [rng.choice(FILLERS), ""])
        if extra > 0.93 and rng.random() < 0.03 and not m:
            words.append([w, ""])  # stutter: "the the"
        if extra > 0.97 and w.lower() in HOMO_D and rng.random() < 0.5:
            sub = rng.choice(HOMO_D[w.lower()])
            w = sub if not w[:1].isupper() else sub[:1].upper() + sub[1:]
        words.append([w, m])
    text = detok(fix_case([tuple(t) for t in words]))
    if rng.random() < 0.04:  # no case, no punctuation (another engine, or dictation typed raw)
        text = re.sub(r"[.,?!]", "", text).lower()
    return text


def word_seq(t):
    return [norm(w) for w, _ in toks(t) if norm(w) not in ("um", "uh")]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("text"); ap.add_argument("out"); ap.add_argument("src"); ap.add_argument("n", type=int)
    ap.add_argument("--seed", type=int, default=1)
    ap.add_argument("--join", type=int, default=3, help="up to this many consecutive lines per passage")
    ap.add_argument("--p-rules", type=float, default=0.85)
    ap.add_argument("--noise", default="v1", choices=["v1", "v2"])
    ap.add_argument("--target-rules", action="store_true",
                    help="apply Trace's rules to targets and keep the input's ', and' (v3 data)")
    a = ap.parse_args()
    global NOISE, TARGET_RULES
    NOISE = a.noise
    TARGET_RULES = a.target_rules
    rng = random.Random(a.seed)
    lines = open(a.text, encoding="utf-8").read().splitlines()
    n = skipped = 0
    with open(a.out, "w", encoding="utf-8") as f:
        while n < a.n:
            i = rng.randrange(len(lines))
            k = rng.choices(range(1, a.join + 1), weights=[6, 3, 1][:a.join])[0]
            tgt = clean_target(" ".join(lines[i:i + k]))
            if not tgt:
                continue
            tgt = comma_before_clause(tgt)  # the comma the prompt asks for before and/but/so + a new clause
            if TARGET_RULES:
                # what Trace's rules are sure of (label colons, "!", clock times) is right in the target too; without this
                # the model learned to undo them ("Quick question:" -> "Quick question,")
                t2 = cleanup(tgt)
                if word_seq(t2) == word_seq(tgt):
                    tgt = t2
            inp = noise(tgt, rng)
            rules = rng.random() < a.p_rules
            if rules:
                inp = cleanup(inp)
            if TARGET_RULES:
                tgt = keep_conj_commas(inp, tgt)
            # the input must keep the target's words (apart from the noise we added on purpose)
            if word_seq(inp) != word_seq(noise_free := tgt) and not _only_intended(inp, noise_free):
                skipped += 1
                continue
            f.write(json.dumps({"src": a.src, "rules": rules, "input": inp, "target": tgt}, ensure_ascii=False) + "\n")
            n += 1
    print(f"{a.src}: wrote {n}, skipped {skipped}")


def keep_conj_commas(inp, tgt):
    """Where the input has ", and/but/so/or ..." and the target ". And ...", keep the input's comma: both are fine
    English, and the rules write the comma. Trained on the target's full stop, the model split the rules' ", and" on clean
    dictation ("I hope you have an amazing day. And let's grab lunch")."""
    I, T = toks(inp), toks(tgt)
    if [norm(w) for w, _ in I] != [norm(w) for w, _ in T]:
        return tgt
    T = [list(t) for t in T]
    for k in range(len(T) - 1):
        if I[k][1] == "," and T[k][1] == "." and norm(T[k + 1][0]) in ("and", "but", "so", "or"):
            T[k][1] = ","
            T[k + 1][0] = T[k + 1][0].lower()
    return detok([tuple(t) for t in T])


TARGET_RULES = False


def _only_intended(inp, tgt):
    """Allow only stutters and homophone swaps (rules removed fillers already, or they're in the input on purpose)."""
    a, b = word_seq(inp), word_seq(tgt)
    import difflib
    for op, i1, i2, j1, j2 in difflib.SequenceMatcher(a=a, b=b, autojunk=False).get_opcodes():
        if op == "equal":
            continue
        if op == "delete" and all(x == a[i1 - 1] for x in a[i1:i2]) and i1 > 0:
            continue
        if op == "replace" and i2 - i1 == 1 and j2 - j1 == 1 and a[i1] in HOMO_D.get(b[j1], []):
            continue
        return False
    return True


if __name__ == "__main__":
    main()

"""Shared helpers for training pairs: tokenizing into (word, mark), and transfer(), which puts a reference transcript's
punctuation and capitalisation onto the ASR's own words (so the target never rewrites what was heard)."""
import difflib
import os
import re

QUOTES = "\"“”‘«»"
MARKS = ".,?!;:"
TOK = re.compile(r"^([(\[\"“‘«]*)(.*?)([.,?!;:…\"”’»)\]-]*)$")
ABBREV = re.compile(r"^(?:[A-Za-z]\.){2,}$|^(?:Mr|Mrs|Ms|Dr|St|vs|etc|e\.g|i\.e|No|Inc|Ltd|Jr|Sr)\.$")
LOWERABLE = set("""the a an and but or so then it its it's we you they this that these those there here to for with of in on at
is are was were be if when because also just maybe please can could would should will my our your their his her he she not no
yes okay ok what how why do does did have has had which who where as all one some there's that's we're they're you're""".split())


def toks(text):
    """[(core, mark)]: mark is the first of . , ? ! ; : after the word ('' if none). Quotes are dropped."""
    out = []
    for raw in text.split():
        if ABBREV.match(raw):
            out.append((raw, ""))
            continue
        m = TOK.match(raw)
        core, tail = m.group(2), m.group(3)
        if not core:
            # lone punctuation ("-", "...") attaches to the previous word
            mk = next((c for c in tail if c in MARKS), "")
            if out and mk and not out[-1][1]:
                out[-1] = (out[-1][0], mk)
            continue
        if "…" in tail:
            tail = tail.replace("…", ".")
        mk = next((c for c in tail if c in MARKS), "")
        out.append((core, mk))
    return out


def norm(w):
    w = w.lower().replace("’", "'")
    return re.sub(r"[^\w']", "", w)


def detok(tokens):
    return " ".join(w + m for w, m in tokens)


def cap(w):
    return w[:1].upper() + w[1:]


def fix_case(tokens):
    """Capitalise sentence starts; lower-case common words Parakeet capitalised mid-sentence."""
    out = []
    for i, (w, m) in enumerate(tokens):
        start = i == 0 or tokens[i - 1][1] in END
        if start:
            w = cap(w)
        elif w[:1].isupper() and w[1:].islower() and w.lower() in LOWERABLE:
            w = w.lower()
        out.append((w, m))
    return out


MAP = {";": ".", ":": ","}
END = {".", "?", "!"}


_LOWER = None


def lower_words():
    global _LOWER
    if _LOWER is None:
        p = os.path.join(os.path.dirname(os.path.abspath(__file__)), "data", "lower_words.txt")
        _LOWER = set(open(p, encoding="utf-8").read().split())
    return _LOWER


def transfer(inp, ref, min_match=0.8):
    """Target = inp's words with ref's marks and casing. None when inp and ref differ too much.
    An uncased reference (GigaSpeech) gives marks only: the input's case is kept, except that a common word the input
    capitalised at one of its own sentence starts is lower-cased where the target has no sentence start."""
    if any(q in inp for q in QUOTES):
        return None
    cased = any(c.isupper() for c in ref)
    I, R = toks(inp), toks(ref)
    if len(I) < 3 or len(R) < 3:
        return None
    a, b = [norm(w) for w, _ in I], [norm(w) for w, _ in R]
    sm = difflib.SequenceMatcher(a=a, b=b, autojunk=False)
    matched = sum(s for _, _, s in sm.get_matching_blocks())
    if matched / len(I) < min_match or matched / len(R) < min_match - 0.05:
        return None
    out = []
    ops = sm.get_opcodes()
    for n, (op, i1, i2, j1, j2) in enumerate(ops):
        edge = n == 0 or n == len(ops) - 1  # the reference may be cut at a different point than the audio
        if op == "equal":
            for k in range(i2 - i1):
                w, _ = I[i1 + k]; rw, rm = R[j1 + k]
                if cased and rw[:1].isupper() != w[:1].isupper() and rw.lower() == w.lower():
                    w = rw
                out.append([w, MAP.get(rm, rm)])
        elif op in ("replace", "delete"):  # words only the input has (or heard differently): keep them
            if edge:
                out.extend([I[k][0], I[k][1]] for k in range(i1, i2))
                continue
            last_mark = MAP.get(R[j2 - 1][1], R[j2 - 1][1]) if j2 > j1 else ""
            for k in range(i1, i2):
                out.append([I[k][0], last_mark if k == i2 - 1 else ""])
        elif op == "insert":  # words only the reference has: keep a sentence end it carried
            rm = MAP.get(R[j2 - 1][1], R[j2 - 1][1])
            if out and rm in END and not out[-1][1]:
                out[-1][1] = rm
    # the utterance ends like the input does when the reference stops mid-sentence
    if out[-1][1] not in END:
        im = I[-1][1]
        out[-1][1] = im if im in END else "."
    if not cased:  # out[k] is I[k]: every branch above keeps the input's words in order
        lw = lower_words()
        for k in range(1, len(out)):
            w = out[k][0]
            if I[k - 1][1] in END and out[k - 1][1] not in END and w[:1].isupper() and w[1:].islower() \
                    and w.lower() in lw:
                out[k][0] = w.lower()
    return detok(fix_case([tuple(t) for t in out]))


def mark_confusion(pairs):
    """Counts (ref_mark, inp_mark) over aligned words, for calibrating synthetic noise."""
    from collections import Counter
    c = Counter()
    for inp, ref in pairs:
        I, R = toks(inp), toks(ref)
        sm = difflib.SequenceMatcher(a=[norm(w) for w, _ in I], b=[norm(w) for w, _ in R], autojunk=False)
        for i, j, s in sm.get_matching_blocks():
            for k in range(s - 1):  # skip the block's last word: its mark may belong to an unmatched neighbour
                c[(MAP.get(R[j + k][1], R[j + k][1]), I[i + k][1])] += 1
    return c

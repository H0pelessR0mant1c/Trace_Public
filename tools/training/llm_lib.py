"""The app's cleanup call in Python: prompt string exactly as trace_llm.cpp builds it for Qwen3 (ChatML, " /no_think",
empty think block), and the post-processing the app applies (CleanupGuard.check + Quotes.sanitize)."""
import os
import re

from rules import REPORT, STARTERS, AUX, PRON, WH, wrap

HERE = os.path.dirname(os.path.abspath(__file__))
SYSTEM = open(os.path.join(HERE, "cleanup_prompt.txt"), encoding="utf-8").read().rstrip("\n")
MIN_WORDS = 6


def prompt(text, system=SYSTEM, no_think=True):
    user = wrap(text) + (" /no_think" if no_think else "")
    return (f"<|im_start|>system\n{system}<|im_end|>\n<|im_start|>user\n{user}<|im_end|>\n"
            f"<|im_start|>assistant\n<think>\n\n</think>\n\n")


END = "<|im_end|>"

# ---------------------------------------------------------------- CleanupGuard.kt
WORD = re.compile(r"[\w']+")
FILLERS = {"um", "umm", "uh", "uhh", "erm", "er", "ah", "eh", "hmm", "mm", "mhm"}


def words(s):
    return [w for w in WORD.findall(s.lower()) if not re.fullmatch(r"_+", w)]


def edit_distance(a, b):
    prev = list(range(len(b) + 1))
    for i in range(1, len(a) + 1):
        cur = [i] + [0] * len(b)
        for j in range(1, len(b) + 1):
            cur[j] = min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (a[i - 1] != b[j - 1]))
        prev = cur
    return prev[len(b)]


def unwrap(raw):
    t = raw.strip()
    t = re.sub(r"(?i)</?transcript>", "", t).strip()
    t = re.sub(r"(?i)</?context>[^<]*(</context>)?|\s*/no_think\b|<think>\s*</think>", "", t).strip()
    t = re.sub(r"(?i)^(corrected( transcript)?|output|here is the corrected (text|transcript))\s*:\s*", "", t)
    if len(t) >= 2 and ((t[0] == '"' and t[-1] == '"') or (t[0] == "“" and t[-1] == "”")):
        t = t[1:-1]
    return t.strip()


def dropped_words(a, b):
    n, m = len(a), len(b)
    dp = [[0] * (m + 1) for _ in range(n + 1)]
    for i in range(n - 1, -1, -1):
        for j in range(m - 1, -1, -1):
            dp[i][j] = dp[i + 1][j + 1] + 1 if a[i] == b[j] else max(dp[i + 1][j], dp[i][j + 1])
    kept = [False] * n; last_b = -1; i = j = 0
    while i < n and j < m:
        if a[i] == b[j]:
            kept[i] = True; last_b = j; i += 1; j += 1
        elif dp[i + 1][j] >= dp[i][j + 1]:
            i += 1
        else:
            j += 1

    def harmless(k):
        return a[k] in FILLERS or (k > 0 and a[k] == a[k - 1]) or (k + 1 < n and a[k] == a[k + 1])
    run = 0
    for k in range(n):
        run = run + 1 if not kept[k] and not harmless(k) else 0
        if run >= 3:
            return "dropped words"
    last_real = next((k for k in range(n - 1, -1, -1) if a[k] not in FILLERS), None)
    if last_real is None:
        return None
    if not kept[last_real] and last_b == m - 1:
        return "ending dropped"
    return None


def guard(inp, raw):
    out = unwrap(raw)
    if not out.strip():
        return False, inp, "empty"
    a, b = words(inp), words(out)
    if not a:
        return False, inp, "no words"
    if not 0.7 <= len(b) / len(a) <= 1.3:
        return False, inp, "length changed"
    if edit_distance(a, b) / len(a) > 0.3:
        return False, inp, "too many words changed"
    if out.count("\n") > inp.count("\n") + 1:
        return False, inp, "added lines"
    d = dropped_words(a, b)
    if d:
        return False, inp, d
    return True, out, "ok"


# ---------------------------------------------------------------- Quotes.sanitize
def sanitize(inp, out):
    if '"' not in out and "“" not in out:
        return out

    def rep(m):
        inner = m.group(2)
        if f'"{inner}' in inp or f"“{inner}" in inp:
            return m.group(0)
        before = out[:m.start()]
        first = ""
        for ch in inner.lstrip():
            if ch.isalpha() or ch in "'’":
                first += ch
            else:
                break
        first = first.lower().replace("’", "'")
        introduced = re.search(rf"(?i)\b{REPORT}\s*$", before, re.A) is not None
        qlike = re.search(rf"(?i)^\s*(?:(?:{WH})(?:\s+\w+)?\s+(?:{AUX})|(?:{AUX})\s+(?:{PRON}))\b", inner, re.A) is not None
        if introduced and (first in STARTERS or qlike):
            return m.group(0)
        comma_in = False
        pm = re.search(r"([\w']+)\s*$", before)
        if pm:
            comma_in = re.search(rf"(?i)\b{re.escape(pm.group(1))},", inp) is not None
        return (" " if "," in m.group(1) and not comma_in else m.group(1)) + inner
    t = re.sub(r"(,?\s*)[\"“]([^\"“”]+)[\"”]", rep, out)
    t = re.sub(r" +([.,!?])", r"\1", t)
    return re.sub(r"\s{2,}", " ", t).strip()


def post(inp, raw):
    """What the app types for one window: guard, then the quote check on accepted output."""
    ok, text, why = guard(inp, raw)
    return (sanitize(inp, text) if ok else text), why

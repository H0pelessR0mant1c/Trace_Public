"""Python port of Trace's text rules: Cleanup.apply (fillers, repeats, spoken punctuation, tidy),
Punctuation.apply and Quotes.apply (app/src/main/java/app/trace/text). Used to make training inputs look
like what the phone gives the cleanup model. Check against the Kotlin with: python rules.py --check
"""
import json
import os
import sys

import regex as re

A = re.A  # Java's \w, \b, \d and (?i) are ASCII-only by default

# ---------------------------------------------------------------- Cleanup.kt
FILLER_WORDS = "um+|uh+m*|uhm|erm?|hmm+|mm+"
COMMA_FILLER = re.compile(rf"(?i),\s*(?:{FILLER_WORDS})\s*,", A)
FILLERS = re.compile(r"(?i)(^|[\s,])(um+|uh+m*|uhm|erm?|hmm+|mm+)(?=[\s,.!?]|$)[,]?", A)
YOU_KNOW_MID = re.compile(r"(?i),\s*you know,\s*", A)
YOU_KNOW_START = re.compile(r"(?i)^you know,\s*", A)
I_MEAN_START = re.compile(r"(?i)^(so,?\s+)?i mean,\s*", A)
REPEATED = re.compile(r"(?i)\b(\w+)(\s+\1\b)+", A)
SCRATCH = re.compile(r"(?i)[,.]?\s*\b(scratch that|delete that|strike that)\b[,.!]?", A)
ACTUALLY_FIX = re.compile(r"(?i)\b(?:no,?\s+)?wait,?\s+(?:no,?\s+)?actually,?\s+", A)
COMMANDS = [
    (re.compile(r"(?i),?\s*\bnew paragraph\b[,.]?\s*", A), "\n\n"),
    (re.compile(r"(?i),?\s*\b(new line|next line)\b[,.]?\s*", A), "\n"),
]
SPOKEN_PUNCT = [("question mark", "?"), ("exclamation mark", "!"), ("exclamation point", "!"), ("full stop", "."),
                ("period", "."), ("comma", ","), ("colon", ":"), ("semicolon", ";")]
SPOKEN_RES = [(re.compile(rf"(?i)[,.]?\s+{w}[.!?]?\s*$", A), re.compile(rf"(?i)[,.]?\s+{w}[.,]?(?=\s+(new line|next line|new paragraph)\b)", A), m)
              for w, m in SPOKEN_PUNCT]
ORDINALS = ["one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten"]
LIST_MARKER = re.compile(r"(?i)[,.]?\s*\bnumber (one|two|three|four|five|six|seven|eight|nine|ten|\d+)\b[,.:]?\s*", A)
LOWERABLE = set("""the a an and but or so then it its it's we you they this that these those there here to for with of in on at
is are was were be if when because also just maybe please can could would should will my our your their his her he she not no
yes okay ok what how why""".split())
LEAD_VERBS = {"remind", "send", "call", "text", "write", "tell", "ask", "add", "set", "open", "please", "can", "could", "what",
              "how", "why", "let's", "lets"}


def cap1(s):
    return s[:1].upper() + s[1:]


def is_common_word(w):
    return w.lower() in LOWERABLE


def drop_leading_noise(text):
    m = re.search(r"^([A-Za-z])\s+([a-z]\w*)", text, A)
    if not m:
        return text
    letter = m.group(1)
    if letter in ("I", "i"):
        return text
    nxt = m.group(2).lower()
    return cap1(text[m.start(2):]) if letter.lower() != "a" or nxt in LEAD_VERBS else text


def last_index_of_any(s, chars, start):
    """Kotlin lastIndexOfAny(chars, startIndex): searches backwards from start (inclusive)."""
    return max(s.rfind(c, 0, start + 1) for c in chars)


def backtrack(t):
    while True:
        m = SCRATCH.search(t)
        if not m:
            return t
        before = t[:m.start()]
        cut = max(max(before.rfind(c) for c in ".!?\n"), -1)
        t = before[:cut + 1] + " " + t[m.end():]


def spoken_punctuation(t):
    for end_re, line_re, mark in SPOKEN_RES:
        t = end_re.sub(lambda _: mark, t)
        t = line_re.sub(lambda _: mark, t)
    return t


def numbered_list(s):
    found = list(LIST_MARKER.finditer(s))
    if len(found) < 2:
        return s

    def num(w):
        w = w.lower()
        if w in ORDINALS:
            return ORDINALS.index(w) + 1
        return int(w) if w.isdigit() else -1
    nums = [num(m.group(1)) for m in found]
    if nums[0] != 1 or any(b != a + 1 for a, b in zip(nums, nums[1:])):
        return s
    sb = s[:found[0].start()].strip()
    if sb:
        sb += "\n"
    for i, m in enumerate(found):
        end = found[i + 1].start() if i + 1 < len(found) else len(s)
        item = s[m.end():end].strip().rstrip(",;")
        sb += f"{nums[i]}. " + cap1(item)
        if i + 1 < len(found):
            sb += "\n"
    return sb


def tidy(t):
    t = re.sub(r"[ \t]+", " ", t)
    t = re.sub(r" +([,.!?;:])", r"\1", t)
    t = re.sub(r"([,;:])(?=[^\s\d\"')\]])", r"\1 ", t, flags=A)
    t = re.sub(r",+", ",", t)
    t = re.sub(r"^[,;:.\s]+", "", t, flags=A)
    t = re.sub(r",([.!?])", r"\1", t)
    t = re.sub(r" *\n *", "\n", t)
    t = re.sub(r"\bi\b", "I", t, flags=A)
    t = cap1(t)
    t = re.sub(r"([.!?]\s+|\n)([a-z])", lambda m: m.group(1) + m.group(2).upper(), t, flags=A)
    return t.strip(" ")


def cleanup(raw, punctuation=True, quotes=True):
    t = " " + drop_leading_noise(raw.strip()) + " "
    t = backtrack(t)
    t = ACTUALLY_FIX.sub(" ", t)
    t = COMMA_FILLER.sub(" ", t)
    t = FILLERS.sub(lambda m: m.group(1), t)
    t = YOU_KNOW_MID.sub(", ", t)
    t = t.strip()
    t = YOU_KNOW_START.sub("", t)
    t = I_MEAN_START.sub("", t)
    t = REPEATED.sub(lambda m: m.group(1), t)
    t = spoken_punctuation(t)
    for r, rep in COMMANDS:
        t = r.sub(lambda _: rep, t)
    t = numbered_list(t)
    t = tidy(t)
    if punctuation:
        t = punct_apply(t)
    if quotes:
        t = quotes_apply(t)
    return t


# ---------------------------------------------------------------- Punctuation.kt
LABEL = re.compile(r"^(note to self|reminder|quick question|heads up|fyi|update|ps|p\.s\.|idea(?: for [\w' ]{1,30}?)?|to do|todo)[,.:]?\s+(?=\S)",
                   re.I | A)
EXCLAIM = re.compile(r"(?i)(^|[.!?]\s+)(no way|happy birthday|congratulations|congrats|oh my god|oh my gosh|thank you so much|thanks so much|"
                     r"that's amazing|amazing|awesome|wow|yay|ugh|oh no|good luck|well done|welcome back|merry christmas|happy new year)[,.](?=\s+[A-Z]|$)", A)
CONJ = re.compile(r"(?<=[\p{L}'’])\s+(and|but|so)\s+(?=(?:I|I'm|I'll|I've|I'd|we|we're|we'll|we've|you|you're|you'll|they|they're|they'll|"
                  r"he|he's|she|she's|it|it's|there|there's|that's|let's|everything|nobody|everyone)\s+[\p{L}'’]+)", A)
TIME = re.compile(r"(?i)\b(at|by|around|until|till|from|before|after|between|and|to)\s+(\d{1,2})\.(\d{2})\b|\b(\d{1,2})\.(\d{2})"
                  r"(?=\s*(?:a\.?m\.?|p\.?m\.?|o'clock|in the (?:morning|afternoon|evening)|tonight|tomorrow))", A)
CONJ_START = re.compile(r"([^.!?\n\"“”]*)\.\s+(But|And|So|Because|Which|Or)\b(?!')", A)
PRONOUN_OBJ = {"you", "me", "him", "her", "us", "them", "between"}
VERBS = set("call buy book renew send pick take bring check email text pay clean finish fix remember ask tell do make get let add move cancel".split())


def punct_apply(text):
    t = LABEL.sub(lambda m: cap1(m.group(1)) + ": ", text)

    def lower_after_label(m, s=t):
        w = ""
        for ch in s[m.start(2):]:
            if ch.isalpha() or ch == "'":
                w += ch
            else:
                break
        if w == "I" or w.startswith("I'"):
            return m.group(0)
        if is_common_word(w.lower()) or w.lower() in VERBS:
            return f"{m.group(1)}: {m.group(2).lower()}{m.group(3)}"
        return m.group(0)
    t = re.sub(r"^([^:\n]{2,40}): ([A-Z])([a-z])", lower_after_label, t)
    t = EXCLAIM.sub(lambda m: m.group(1) + m.group(2) + "!", t)

    def fix_time(m):
        if m.group(1):
            h, mi = int(m.group(2)), int(m.group(3))
            return f"{m.group(1)} {m.group(2)}:{m.group(3)}" if 0 <= h <= 23 and 0 <= mi <= 59 else m.group(0)
        h, mi = int(m.group(4)), int(m.group(5))
        return f"{m.group(4)}:{m.group(5)}" if 0 <= h <= 23 and 0 <= mi <= 59 else m.group(0)
    t = TIME.sub(fix_time, t)
    t = comma_before_clause(t)
    t = join_conjunction_sentences(t)
    return t


def join_conjunction_sentences(t):
    def rep(m):
        prev = m.group(1)
        if not prev.strip() or len(prev.split()) > 15:
            return m.group(0)
        return f"{prev}, {m.group(2).lower()}"
    return CONJ_START.sub(rep, t)


def comma_before_clause(t):
    out, last = [], 0
    for m in CONJ.finditer(t):
        start = max(last_index_of_any(t, ".!?\n,;:", m.start()) + 1, 0)
        before = t[start:m.start()].strip()
        words_before = len(before.split())
        prev = before.rsplit(" ", 1)[-1].lower()
        if words_before < 4 or prev in PRONOUN_OBJ:
            continue
        out.append(t[last:m.start()] + ", " + m.group(1) + " ")
        last = m.end()
    out.append(t[last:])
    return "".join(out)


# ---------------------------------------------------------------- Quotes.kt
REPORT = (r"(?:said|says|asked|asks|goes|replied|answered|yelled|shouted|screamed|whispered|added|wrote|"
          r"(?:was|were|is|'s|am|'m) like|told (?:me|him|her|us|them|everyone)|"
          r"(?:texted|messaged|emailed|asked|told)(?: (?:me|him|her|us|them))?)")
STARTERS = set("""i i'm i'll i've i'd we we're we'll we've we'd let's you you're you'll you've your my our me us don't do does did
can can't could couldn't will won't would wouldn't should shouldn't are aren't is isn't was wasn't were have haven't has please stop
wait come go get look listen hey hi hello thanks thank yes yeah yep no nope nah okay ok oh wow sorry what what's where where's when
why who who's how how's which that's it's this there's here's never seriously honestly dude man guys mom dad""".split())
AUX = "do|does|did|is|are|was|were|can|could|will|would|should|have|has|am"
PRON = "you|we|they|i|he|she|it|y'all"
WH = "what|where|when|why|who|how|which"
COMMA_FORM = re.compile(rf"(?i)\b({REPORT})[,:]\s+(?![\"“])([^.!?\n\"“”]*?[^\s.!?\"“”])\s*([.!?]+|(?=\n)|$)", A)
ASKED_Q = re.compile(rf"(?i)\b(asked(?: (?:me|him|her|us|them|everyone))?)\s+(?![\"“])((?:(?:{WH})(?:\s+\w+)?\s+(?:{AUX})\s+|(?:{AUX})\s+(?:{PRON})\s+)"
                     rf"[^.!?\n\"“”]*?[^\s.!?\"“”])\s*([.!?]+|(?=\n)|$)", A)
LIKE_FORM = re.compile(r"\b((?:[Ss]he|[Hh]e|[Tt]hey|I|[Mm]y \w+|[Hh]is \w+|[Hh]er \w+|[A-Z][a-z]+) (?:goes|went|(?:was|were|is) like))\s+(?![\"“])"
                       r"((?:I|I'm|I'll|I've|[Ww]e|[Ww]e're|[Yy]ou|[Yy]ou're|[Nn]o|[Yy]es|[Yy]eah|[Oo]h|[Ww]ow|[Ww]hat|[Ss]eriously|[Dd]ude)\b"
                       r"[^.!?\n\"“”]*?[^\s.!?\"“”])\s*([.!?]+|(?=\n)|$)", A)
SPOKEN_PAIR = re.compile(r"(?i)\b(?:open )?quote\b,?\s+(.+?)[,.]?\s+\b(?:end quote|end of quote|close quote|unquote)\b([.!?]?)", A)
SPOKEN_AFTER_VERB = re.compile(rf"(?i)\b({REPORT})\s+quote\b,?\s+([^.!?\n\"“”]+?)\s*([.!?]|(?=\n)|$)", A)
SAID_QUOTED = re.compile(rf"(?i)\b({REPORT}),?\s+\"([^\"\n]+)\"([.!?]?)", A)
ONE_WORD_OK = {"no", "yes", "yeah", "nope", "okay", "ok", "thanks", "wow", "seriously"}


def _quote(m, require_starter, question=False):
    verb, words = m.group(1), m.group(2).strip()
    first = ""
    for ch in words:
        if ch.isalpha() or ch in "'’":
            first += ch
        else:
            break
    first = first.lower().replace("’", "'")
    if require_starter and first not in STARTERS:
        return m.group(0)
    if len(words.split(" ")) < 2 and first not in ONE_WORD_OK:
        return m.group(0)
    end = m.group(3)
    if question and end in ("", "."):
        end = "?"
    if not end:
        end = "."
    return f'{verb}, "{cap1(words)}{end}"'


def quotes_apply(text):
    t = SPOKEN_PAIR.sub(lambda m: '"' + m.group(1).strip().rstrip(",") + '"' + m.group(2), text)
    t = SPOKEN_AFTER_VERB.sub(lambda m: f'{m.group(1)}, "{cap1(m.group(2).strip())}{m.group(3) or "."}"', t)

    def said(m):
        inner = cap1(m.group(2).strip())
        end = "" if inner[-1:] in ".!?" else m.group(3)
        return f'{m.group(1)}, "{inner}{end}"'
    t = SAID_QUOTED.sub(said, t)
    t = COMMA_FORM.sub(lambda m: _quote(m, True), t)
    t = ASKED_Q.sub(lambda m: _quote(m, False, True), t)
    t = LIKE_FORM.sub(lambda m: _quote(m, False), t)
    return t


# ---------------------------------------------------------------- CleanupPrompt.kt / CleanupWindows
SENTENCE = re.compile(r"[^.!?]+[.!?]+[\"”]?\s*|[^.!?]+$")


def windows(text, max_words=60):
    if len(re.split(r"\s+", text)) <= max_words:
        return [text]
    out, cur = [], ""
    for m in SENTENCE.finditer(text):
        s = m.group(0)
        if cur.strip() and len((cur + s).split()) > max_words:
            out.append(cur.strip())
            cur = ""
        cur += s
    if cur.strip():
        out.append(cur.strip())
    return out


def wrap(text):
    return "<transcript>" + text.replace("<", "‹").replace(">", "›").replace("\r", " ").replace("\n", " ") + "</transcript>"


def _check():
    here = os.path.dirname(os.path.abspath(__file__))
    cases = [  # from the Kotlin unit tests
        (cleanup, "Um, so I think, uh, we should go.", "So I think we should go."),
        (cleanup, "Uh let's meet at noon.", "Let's meet at noon."),
        (cleanup, "It's fine, you know, honestly.", "It's fine, honestly."),
        (cleanup, "Do you know where it is?", "Do you know where it is?"),
        (cleanup, "hello there period new line how are you question mark", "Hello there.\nHow are you?"),
        (cleanup, "thanks exclamation point", "Thanks!"),
        (cleanup, "First part. New paragraph. Second part.", "First part.\n\nSecond part."),
        (cleanup, "Let's meet Monday. Actually make it Tuesday, scratch that.", "Let's meet Monday."),
        (cleanup, "Hi Sam. I'll call tomorrow scratch that", "Hi Sam."),
        (cleanup, "I I think the the plan works.", "I think the plan works."),
        (cleanup, "Shopping: number one milk, number two eggs, number three bread", "Shopping:\n1. Milk\n2. Eggs\n3. Bread"),
        (punct_apply, "Note to self, call the dentist.", "Note to self: call the dentist."),
        (punct_apply, "Quick question. Do you know where the keys are?", "Quick question: do you know where the keys are?"),
        (punct_apply, "Quick question. I need the keys.", "Quick question: I need the keys."),
        (punct_apply, "Happy birthday. I hope you have a great day.", "Happy birthday! I hope you have a great day."),
        (punct_apply, "No way, I can't believe it.", "No way! I can't believe it."),
        (punct_apply, "My flight leaves at 6.15 in the morning.", "My flight leaves at 6:15 in the morning."),
        (punct_apply, "It costs 6.15 dollars.", "It costs 6.15 dollars."),
        (punct_apply, "Let me know if you have any questions and we can set up a call.", "Let me know if you have any questions, and we can set up a call."),
        (punct_apply, "I tried calling the landlord but nobody picked up.", "I tried calling the landlord, but nobody picked up."),
        (punct_apply, "Rae and I are going.", "Rae and I are going."),
        (punct_apply, "I think it's between you and I really.", "I think it's between you and I really."),
        (punct_apply, "We want to improve the product. But at the same time, we need customers.",
         "We want to improve the product, but at the same time, we need customers."),
        (punct_apply, "Are you coming? But only if you want to.", "Are you coming? But only if you want to."),
        (quotes_apply, "And then she goes, I'm not paying for that.", "And then she goes, \"I'm not paying for that.\""),
        (quotes_apply, "He told me, don't worry about it, I've got it covered.", "He told me, \"Don't worry about it, I've got it covered.\""),
        (quotes_apply, "I asked him what time does the game start.", "I asked him, \"What time does the game start?\""),
        (quotes_apply, "My mom asked are you coming home for dinner", "My mom asked, \"Are you coming home for dinner?\""),
        (quotes_apply, "And he goes I'm not doing that again.", "And he goes, \"I'm not doing that again.\""),
        (quotes_apply, "So I said, okay.", "So I said, \"Okay.\""),
        (quotes_apply, "He said quote we ship Friday end quote.", "He said, \"We ship Friday.\""),
        (quotes_apply, "The sign says quote no parking after six.", "The sign says, \"No parking after six.\""),
        (quotes_apply, "We talked for a bit. Then she said, I'll handle it. After that we left.",
         "We talked for a bit. Then she said, \"I'll handle it.\" After that we left."),
        (quotes_apply, "He told me I could borrow his car tomorrow.", "He told me I could borrow his car tomorrow."),
        (quotes_apply, "I asked him what time it starts.", "I asked him what time it starts."),
        (quotes_apply, "She said, however, that it was fine.", "She said, however, that it was fine."),
        (quotes_apply, "Let's go, I'm ready.", "Let's go, I'm ready."),
    ]
    bad = 0
    for f, a, want in cases:
        got = f(a)
        if got != want:
            bad += 1
            print(f"FAIL {f.__name__}: {a!r}\n  want {want!r}\n  got  {got!r}")
    print(f"unit cases: {len(cases) - bad}/{len(cases)}")
    rows = [json.loads(l) for l in open(os.path.join(here, "data", "e22_test.jsonl"), encoding="utf-8")]
    same = 0
    for r in rows:
        got = cleanup(r["parakeet"])
        if got == r["input"]:
            same += 1
        else:
            print(f"E22 {r['name']}:\n  want {r['input']!r}\n  got  {got!r}")
    print(f"e22 parakeet -> input: {same}/{len(rows)}")


if __name__ == "__main__":
    if "--check" in sys.argv:
        _check()
    else:
        for line in sys.stdin:
            print(cleanup(line.rstrip("\n")))

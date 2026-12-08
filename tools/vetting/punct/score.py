"""Punctuation score: aligns words (case/punct-insensitive), then compares the mark after each matched word.
usage: score.py <refs.jsonl with name,ref,cat> <hyp.jsonl with name,out> [label]"""
import sys, json, re, difflib, collections
refs = {j['name']: j for j in map(json.loads, open(sys.argv[1]))}
hyps = {j['name']: j for j in map(json.loads, open(sys.argv[2]))}
label = sys.argv[3] if len(sys.argv) > 3 else sys.argv[2]
tok = re.compile(r"[\w'’$%:.-]*\w[\w'’%]*|[,.?!;:]")
NUM = {'one':'1','two':'2','three':'3','four':'4','five':'5','six':'6','seven':'7','eight':'8','nine':'9','ten':'10','fifteen':'15','twenty':'20'}
def words(s):
    """[(norm, mark_after, capitalised, raw)]"""
    out = []
    for m in re.finditer(r"[\"“”]?([\w$][\w'’$%:.,-]*?[\w%]|[\w$%])[\"“”]?([,.?!;:]*)[\"“”]?", s):
        raw, mark = m.group(1), m.group(2)
        n = raw.lower().replace('’', "'").strip('.').replace(',', '')
        n = NUM.get(n, n)
        out.append((n, (mark[:1] if mark else ''), raw[:1].isupper(), raw))
    return out
C = collections.Counter(); exact = 0; per_cat = collections.Counter(); cat_n = collections.Counter()
import os
GRAMMAR_ONLY = os.environ.get('GRAMMAR_ONLY') == '1'
# Commas a transcriber puts at hesitations (after a word that can't end a phrase) aren't commas you'd want in text.
HESIT = set("a an the our my your their his her its to of at in on with for from by and or but which that as about into than like".split())
for name, r in refs.items():
    h = hyps.get(name)
    if not h: continue
    R, H = words(r['ref']), words(h['out'])
    norm = lambda s: re.sub(r'\s+', ' ', s.replace('“', '"').replace('”', '"').replace('’', "'")).strip()
    ok = norm(r['ref']) == norm(h['out']); exact += ok; cat_n[r['cat']] += 1; per_cat[r['cat']] += ok
    sm = difflib.SequenceMatcher(a=[w[0] for w in R], b=[w[0] for w in H], autojunk=False)
    for a, b, size in sm.get_matching_blocks():
        for k in range(size):
            rw, hw = R[a + k], H[b + k]
            nxt = R[a + k + 1][0] if a + k + 1 < len(R) else ''
            if GRAMMAR_ONLY and rw[1] == ',' and rw[0] in HESIT: continue
            for mark in [',', '.', '?']:
                key = mark + ('(before and/or)' if mark == ',' and nxt in ('and', 'or') else '')
                if rw[1] == mark and hw[1] == mark: C[key + ' tp'] += 1
                elif rw[1] == mark: C[key + ' fn'] += 1
                elif hw[1] == mark: C[key + ' fp'] += 1
            C['cap ok' if rw[2] == hw[2] else 'cap bad'] += 1
    for t in re.findall(r'\b\d{1,2}:\d{2}\b', r['ref']): C['time total'] += 1; C['time ok'] += t in h['out']
    rq = r['ref'].count('"') + r['ref'].count('“'); hq = h['out'].count('"') + h['out'].count('“')
    C['quote passages'] += rq > 0; C['quote ok'] += rq > 0 and rq == hq; C['quote wrong'] += rq == 0 and hq > 0
def prf(k):
    tp, fp, fn = C[k + ' tp'], C[k + ' fp'], C[k + ' fn']
    p = tp / (tp + fp) if tp + fp else 1; r = tp / (tp + fn) if tp + fn else 1
    return f"P {p:.2f} R {r:.2f} F1 {2*p*r/(p+r) if p+r else 0:.2f} (tp {tp} fp {fp} fn {fn})"
n = sum(cat_n.values())
print(f"== {label}: exact {exact}/{n}")
for k in [',', ',(before and/or)', '.', '?']: print(f"  {k:18s} {prf(k)}")
print(f"  capitalisation  {C['cap ok']}/{C['cap ok'] + C['cap bad']}   times {C['time ok']}/{C['time total']}   quotes {C['quote ok']}/{C['quote passages']} (wrong {C['quote wrong']})")
print('  exact by type: ' + ', '.join(f"{c} {per_cat[c]}/{cat_n[c]}" for c in sorted(cat_n)))

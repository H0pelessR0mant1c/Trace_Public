"""Parakeet keeps its marks; a restorer adds commas where Parakeet has none, and turns a Parakeet full stop
into a comma when the restorer disagrees and the next word is a conjunction. usage: combine.py <asr.jsonl> <restored.jsonl> <out.jsonl> [mode]"""
import sys, json, re
asr = [json.loads(l) for l in open(sys.argv[1])]; res = {json.loads(l)['name']: json.loads(l) for l in open(sys.argv[2])}
mode = sys.argv[4] if len(sys.argv) > 4 else "both"
CONJ = {"but", "and", "so", "because", "which", "or", "then"}
def toks(t): return [(m.group(1), m.group(2)) for m in re.finditer(r"(\S+?)([.,;:!?]*)(?=\s|$)", t)]
o = open(sys.argv[3], "w")
for j in asr:
    pk = toks(" ".join(j["pieces"])); hr = toks(res[j["name"]]["pieces"][0])
    if [w.lower() for w, _ in pk] != [w.lower() for w, _ in hr]: o.write(json.dumps(j) + "\n"); continue
    out = []
    for i, ((w, m), (_, hm)) in enumerate(zip(pk, hr)):
        nxt = pk[i + 1][0] if i + 1 < len(pk) else ""
        if mode in ("both", "commas") and not m and hm == ",": m = ","
        if mode in ("both", "breaks") and m == "." and hm != "." and nxt.lower() in CONJ: m = ","; pk[i + 1] = (nxt.lower(), pk[i + 1][1])
        out.append(w + m)
    # lowercase the conjunction we just merged into the sentence
    j2 = dict(j); j2["pieces"] = [" ".join(out)]
    o.write(json.dumps(j2) + "\n")

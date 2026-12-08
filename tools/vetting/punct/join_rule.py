"""Experiment: join a sentence that starts with a conjunction onto the previous one (". But" -> ", but").
usage: join_rule.py <in.jsonl with name,out> <out.jsonl> <words> [max_prev_words]"""
import sys, json, re
words = sys.argv[3].split(','); maxprev = int(sys.argv[4]) if len(sys.argv) > 4 else 999
rx = re.compile(r"([^.!?]*)\.\s+(" + "|".join(w.capitalize() for w in words) + r")\b")
o = open(sys.argv[2], 'w')
for l in open(sys.argv[1]):
    j = json.loads(l); t = j['out']
    def rep(m):
        prev = m.group(1)
        if len(prev.split()) > maxprev: return m.group(0)
        return prev + ", " + m.group(2).lower()
    j['out'] = rx.sub(rep, t); o.write(json.dumps(j) + "\n")

"""Runs vet_llm (exactly trace_llm.cpp) over rules output. usage: llm_run.py <vet_llm> <model.gguf> <system.txt> <in.jsonl> <out.jsonl> [ctx]"""
import sys, json, subprocess, re, os
vet, model, sysf, inp, outp = sys.argv[1:6]; ctx = sys.argv[6] if len(sys.argv) > 6 else '1024'
rows = [json.loads(l) for l in open(inp)]
WINDOW = int(os.environ.get('WINDOW_WORDS', '0'))  # 0: whole text (0.3.2); else clean in sentence windows like LlmClient
def windows(t):
    if not WINDOW: return [t]
    sents = re.findall(r'[^.!?]+[.!?]+["”]?\s*|[^.!?]+$', t); out, cur = [], ''
    for s_ in sents:
        if cur and len((cur + s_).split()) > WINDOW: out.append(cur.strip()); cur = ''
        cur += s_
    if cur.strip(): out.append(cur.strip())
    return out
flat = []
for r in rows:
    for k, w in enumerate(windows(r['out'])): flat.append({'name': r['name'], 'k': k, 'out': w})
orig_rows = rows; rows = flat
wrap = lambda t: '<transcript>' + t.replace('<', '‹').replace('>', '›') + '</transcript>'
res = []
for i in range(0, len(rows), 16):
    batch = rows[i:i+16]
    p = subprocess.run([vet, model, sysf] + [wrap(r['out']) for r in batch], capture_output=True, text=True, env=dict(os.environ, VET_CTX=ctx))
    outs = re.findall(r'^OUT: (.*?)\n    prompt=(\d+) out=(\d+) prefill=(\d+)ms decode=(\d+)ms timeout=(\d) finished=(\d)', p.stdout, re.S | re.M)
    assert len(outs) == len(batch), (len(outs), len(batch), p.stderr[-500:])
    for r, o in zip(batch, outs):
        res.append({'name': r['name'], 'input': r['out'], 'llm': o[0] if o[6] == '1' else '', 'decode_ms': int(o[4]), 'prompt': int(o[1])})
with open(outp, 'w') as f:
    for name in [r['name'] for r in orig_rows]:
        parts = [r for r in res if r['name'] == name]
        f.write(json.dumps({'name': name, 'windows': [{'input': p['input'], 'llm': p['llm']} for p in parts],
                            'decode_ms': sum(p['decode_ms'] for p in parts)}) + '\n')
print('ran', len(res), 'mean decode ms', sum(r['decode_ms'] for r in res) // len(res))

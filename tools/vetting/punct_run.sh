#!/bin/bash
# run.sh model.gguf system.txt -> prints per case OUT and score
S=$(dirname "$0"); M=$1; SYS=$2
args=(); while IFS=$'\t' read -r inp exp; do args+=("<transcript>$inp</transcript>"); done < $S/cases.tsv
VET_CTX=${VET_CTX:-1024} $S/../llama/vet_llm "$M" "$SYS" "${args[@]}" 2>/dev/null > $S/out.txt
python3 - "$S" <<'PY'
import sys,re
S=sys.argv[1]
cases=[l.rstrip('\n').split('\t') for l in open(S+'/cases.tsv')]
outs=[l[5:] for l in open(S+'/out.txt') if l.startswith('OUT: ')]
stats=[l for l in open(S+'/out.txt') if 'prompt=' in l]
ok=0
for (i,e),o,st in zip(cases,outs,stats):
    q=lambda s: s.replace('“','"').replace('”','"').strip()
    good = q(o)==q(e)
    ok+=good
    print(('OK ' if good else 'XX ')+o.strip()+('' if good else '   ‖ want: '+e))
print(f'{ok}/{len(cases)} exact', '| prompt tokens', re.search(r'prompt=(\d+)',stats[0]).group(1), '| decode ms', sum(int(re.search(r'decode=(\d+)',s).group(1)) for s in stats)//len(stats))
PY

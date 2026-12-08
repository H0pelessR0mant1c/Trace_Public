#!/bin/bash
# eval.sh <asr.jsonl> <system-prompt|none> <window-words|0> <label> [model.gguf]
# rules (real Kotlin) -> cleanup model (vet_llm, real trace_llm.cpp) -> guard + quote check (real Kotlin) -> score
set -e
cd "$(dirname "$0")/../../.."
ASR=$1; SYS=$2; WIN=$3; LABEL=$4; MODEL=${5:-model-cache/vet/llm/Qwen3-0.6B-Q4_K_M.gguf}
S=${PUNCT_WORK:-/tmp/punct-work}; mkdir -p $S; VET=${VET_LLM:-$S/vet_llm}
G="./gradlew -q testFullDebugUnitTest --tests app.trace.text.PunctHarness --rerun -Ptrace.models=tiny -Ptrace.abis=x86_64"
TRACE_PUNCT_IN=$ASR TRACE_PUNCT_MODE=rules TRACE_PUNCT_OUT=$S/rules.jsonl $G 2>&1 | grep -E '^e:|FAIL' || true
if [ "$SYS" = none ]; then
  python3 tools/vetting/punct/score.py $ASR $S/rules.jsonl "$LABEL"; exit
fi
WINDOW_WORDS=$WIN python3 tools/vetting/punct/llm_run.py $VET $MODEL $SYS $S/rules.jsonl $S/llm.jsonl
TRACE_PUNCT_IN=$S/llm.jsonl TRACE_PUNCT_MODE=post TRACE_PUNCT_OUT=$S/post.jsonl $G 2>&1 | grep -E '^e:|FAIL' || true
python3 tools/vetting/punct/score.py $ASR $S/post.jsonl "$LABEL"
python3 -c "
import json,collections
c=collections.Counter(r for l in open('$S/post.jsonl') for r in json.loads(l)['reason'].split(','))
print('  guard:', dict(c))"

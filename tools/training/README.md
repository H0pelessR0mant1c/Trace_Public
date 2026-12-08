# Training the punctuation model

Trace Punctuation 0.6B is Qwen3 0.6B fine-tuned to do one job: take Trace's text (speech model output after Trace's
rules) and return it correctly punctuated, without changing the words. These scripts reproduce it on one consumer GPU
(trained on 12 GB of VRAM; a few hours per run).

## Pipeline

1. **Text** — `get_text.py` downloads conversational text (SODA, MediaSum, VoxPopuli).
2. **Pairs** — `synth.py <text> <out> <src> <n> --noise v2 --target-rules` turns punctuated text into
   speech-recognizer-like input (lower case, missing commas, sentence breaks at pauses, fillers, sound-alikes) paired
   with the correct text. Real speech pairs: `fetch.py`, `get_parakeet.py`, `asr_pairs.py`, `asr_stats.py`.
   `rules.py` is a Python port of the app's text rules, so inputs look exactly like what the phone sends.
3. **Splits** — `build_splits.py <out> --syn file:n ... --asr file:n` (5% held out for validation).
4. **Fine-tune** — `train.py <base-model> <data> <out> --shared-prefix --tokens 1000 --accum 4` (LoRA, the app's exact
   prompt from `cleanup_prompt.txt`).
5. **Export and score** — `export_gguf.py <ckpt> <out.gguf> --llama-src … --llama-bin …` merges, converts to GGUF and
   quantizes to Q4_K_M; `export_gguf.py --score-only <gguf> [--comma-bias 1]` scores it.
6. **Your own corrections** — the app's opt-in "Collect training examples" exports a JSONL file;
   `user_examples.py <export.jsonl> <out>` turns it into training pairs and a held-out test set.

## Test sets and the numbers to beat

- `data/e22_test.jsonl`: 120 real-speech clips from 3 calls of Earnings-22 (CC BY-SA 4.0). Never train on those calls
  (`data/e22_test_calls.json`).
- Dictation passages: `tools/vetting/punct/` (synthetic speech of everyday messages).

Score with `python tools/vetting/punct/score.py <refs.jsonl> <hyp.jsonl> label` (`GRAMMAR_ONLY=1` for grammar commas).
Results so far are in `docs/vetting/VETTING.md`.

| Real speech (e22) | Comma F1 | Full-stop F1 |
|---|---|---|
| Input as is (speech model + rules) | 0.48 | 0.83 |
| Stock Qwen3 0.6B | 0.49 | 0.82 |
| Trace Punctuation 0.6B (comma bias +1) | 0.56 | 0.83 |

## Next round: earnings calls

Train on other calls of Earnings-22, split by call (`file_id`), never by clip; hold out ~10 more calls as a wider test;
mix with the synthetic data so everyday dictation doesn't get worse. Ship only if commas beat 0.56 on both test sets
and dictation scores don't drop.

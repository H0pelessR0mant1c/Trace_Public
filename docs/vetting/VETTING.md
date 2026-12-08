# Model vetting — Trace 0.3 (Nov 17 2026)

"Vetted" means: tested against the **exact native runtimes shipped in this APK**, pinned by
commit, checksummed (SHA-256 + SHA-512), and measured for RAM and latency. A model that fails
is not in the catalog (`app/src/main/java/app/trace/models/ModelCatalog.kt`).

## Runtimes shipped

| Runtime | Version | Notes |
|---|---|---|
| ONNX Runtime | **1.32.0** (official Microsoft AAR, unmodified) | One copy for every speech engine. Has SME1-safe KleidiAI kernels (1.23.2 crashed on SME1-only CPUs). |
| Moonshine Voice | 0.1.6 | `libmoonshine*.so` required-version label rewritten `VERS_1.23.2 → VERS_1.32.0` at build time. |
| sherpa-onnx | 1.13.8 | `libsherpa-onnx-jni.so` label rewritten `VERS_1.28.2 → VERS_1.32.0`. |
| llama.cpp | b12465 (`9214bdb5`) | Compiled from source by the app build, hardened (stack protector, FORTIFY, full RELRO, BIND_NOW). |

Symbol check: every ORT symbol Moonshine and sherpa-onnx import (`OrtGetApiBase`,
`OrtSessionOptionsAppendExecutionProvider_CPU`) is exported by ORT 1.32 on arm64 and x86_64.

## How it was tested

Desktop: x86-64, 4 cores, with the same library versions and the same version-label patch
(`tools/vetting/verneed.py`). Cleanup models ran through `app/src/main/cpp/trace_llm.cpp`, the
exact C++ the app ships, via `vet_llm_main.cpp`. Android: x86-64 Android 16 emulator, where the
patched libraries load and Moonshine runs (see README "What has been tested").
**Not possible here: the Snapdragon (arm64) CPU.** Phone numbers come from your phone.

Test audio: public-domain LibriVox readings plus a Beckett quote, from the Moonshine repo's test assets.

## Speech models

| Model | RAM (peak) | Release → text | Result |
|---|---|---|---|
| Moonshine Medium (26_08_21) | 645 MB on phone; 678 MB desktop | 58 ms p50 on phone | Correct on all clips; your 10 phrases: 11.1% WER (old settings). |
| Moonshine Small (26_08_21) | 365 MB desktop | — | One error more than Medium ("epoch of a big"). |
| **Parakeet TDT 0.6B v2** (int8) | 1,108 MB desktop | 287 ms / 4.6 s clip, 508 ms / 10 s (desktop) | Best transcripts of all; natural punctuation. Transcribes on release. |
| Parakeet TDT 0.6B v3 (int8) | 1,123 MB desktop | 342 ms / 4.6 s, 611 ms / 10 s | As accurate as v2 on English; 25 languages. |

### Moonshine pause splitting (VAD)
Moonshine splits a dictation into "lines" at pauses and decodes each alone (about half your
benchmark errors). Tested with the same stream reused, as the app does:

| `vad_threshold` | Result |
|---|---|
| 0.5 (old default) | Reliable; 6 lines for a 12 s passage. |
| **0 (off)** | **Rejected.** Medium returned **empty text** for a 4.6 s dictation every time. |
| 0.3 / 0.2 | Reliable; 6 / 4 lines. |
| **0.1 (shipped)** | Reliable on both models; 3 lines for the passage. `LineJoiner` merges the remaining pause-splits. |

## Cleanup models

All run with: context 512 tokens, 4 threads, greedy decoding, the system prompt cached in the
KV cache (prefill ~0.2–0.5 s instead of 1–2.5 s), and **no repacked weight copy**
(`use_extra_bufts=false`: RAM ≈ file size + ~100 MB instead of ~1.6×).

| Model | Peak RAM | Time per dictation (desktop) | Behaviour on the 10 vetting inputs |
|---|---|---|---|
| Qwen3 0.6B Q4_K_M | 495 MB | ~0.4–0.6 s | Conservative: punctuation, capitals, fillers, "It's traffic" → "Traffic". Never answered or rewrote. |
| Gemma 3 1B Q4_K_M | 847 MB | ~0.9–1.0 s | Best at merging broken sentences; **reworded one input** ("So I think we should…" → "Let's…"), which CleanupGuard rejects. |
| Qwen3 1.7B Q4_K_M | 1,179 MB | ~1.4 s | Very conservative; no clear gain over 0.6B. |

Honest limit: **none of them fixed real mis-hearings** ("refract", "reactor hooks", "mooted",
"bye week") without being shown the answer. Cleanup is polish; accuracy has to come from the
speech model.

Safety: before the few-shot prompt, Qwen3 0.6B **answered** a dictated question ("What is the
capital of France" → "The capital of France is Paris.") and **summarized** a request. The
shipped prompt fixes that on all three models, and `CleanupGuard` (unit tested with these exact
cases) rejects answers, summaries, rewording, length changes > 30% and > 30% changed words.

## Considered and not included (this release)

| Candidate | Why not |
|---|---|
| Qwen3 4B Q4 (2.4–2.5 GB) | With any speech model it reaches the 3 GB cap (leaves no headroom); slow; small-model results don't suggest a big gain. |
| Whisper large-v3-turbo | ~1.6 GB, slower than Parakeet on CPU, no accuracy advantage on the Open ASR leaderboard. |
| Canary 1B Flash | More RAM than Parakeet for similar accuracy. |
| Nemotron streaming 0.6B, Qwen3-ASR 0.6B, Cohere Transcribe | Supported by sherpa-onnx 1.13.8; candidates for a later round (not tested yet). |

## Re-running

```bash
python3 tools/vetting/verneed.py <lib.so> <out.so> VERS_1.28.2 VERS_1.32.0   # same patch as the build
```
```bash
python tools/vetting/bench_parakeet.py <parakeet-dir> <wav files…>
```
```bash
VAD=0.1 python tools/vetting/repeat.py <moonshine-dir> MEDIUM_STREAMING <wav files…>
```

## Nov 23: Chinese ASR candidates vs Parakeet v2, and the "cut off" report

Test set: 150 random LibriSpeech **test-other** utterances (3–20 s, 18 min total), desktop x86, 4 threads, sherpa-onnx 1.13.8,
all int8. Script: `tools/vetting/asrbench.py` (normalised WER via jiwer).

| Model | WER | Peak RAM | Decode p50 / RTF | Verdict |
|---|---|---|---|---|
| **Parakeet TDT 0.6B v2** (current) | **3.43%** | **1.03 GB** | **578 ms / 0.087** | Keep |
| Qwen3-ASR 0.6B (Alibaba; official sherpa-onnx package) | 5.12% | 2.21 GB | 1,978 ms / 0.338 | Rejected: 50% more errors, 2× RAM, 4× slower |
| Fun-ASR-Nano 2512 (Alibaba FunAudioLLM) | 4.88% | 2.09 GB | 1,403 ms / 0.234 | Rejected: 42% more errors, 2× RAM, 3× slower |
| Qwen3-ASR 1.7B (community export) | not run | ~3.4 GB reported | — | Over the 3 GB hard cap on its own |

Both Chinese models are LLM-decoder ASR, strongest on Mandarin/dialects; on English they trail Parakeet. Qwen3-ASR 1.7B
leads the public Open ASR leaderboard average (5.40 vs Parakeet v2 6.02) but needs more RAM than the cap allows.

**Parakeet hotwords (dictionary biasing):** sherpa-onnx accepts them for NeMo transducers with modified beam search, but
on a name Parakeet missed (Courfeyrac → "Kerforac") a boost of 1.5–5 changed nothing and 10 hallucinated the word over the
whole sentence. Not used; the Dictionary's sound-alike fixing stays.

**Tail cut (release right after the last word):** WER 3.43% → 3.50%; adding 0.6 s of silence before decoding: 3.40%.
Parakeet doesn't drop final words; the misses are spellings (brahman/brahmin). The pad is used (≈40 ms).

**What actually cut dictations off (0.3):**
1. Parakeet ignored all audio after 60 s. Now long dictations are split at the quietest 400 ms between 20 and 28 s and
   transcribed piece by piece while you talk (`tools/vetting/longform.py`: 1.1–1.7 min dictations, word counts within ±3
   of the reference; WER 4.7% chunked vs 4.1% per-sentence on deliberately tight 0.25 s gaps).
2. The cleanup model's output was used even when generation stopped at the 3 s / token limit; the guard's ≥70%-of-words
   check let the shortened text replace the dictation. Now only output that ended on its own is used, and the guard
   rejects any dropped run of 3+ real words or a dropped last word.

## Nov 24: quotes and direct speech

Reported: Trace never adds quotation marks ("she goes, I'm not paying for that"), which Wispr does.
Test set `tools/vetting/punct_cases.tsv`: 7 direct-speech cases that need quotes, 5 reported-speech/look-alike cases that
must not get any, and 3 regression cases (fillers, a question that must not be answered). Harness: `vet_llm`
(exactly `trace_llm.cpp`), `tools/vetting/punct_run.sh`. Exact-match scores:

| Prompt | Qwen3 0.6B | Qwen3 1.7B | Gemma 3 1B |
|---|---|---|---|
| 0.3 prompt | 8/15 (0 of 7 quotes) | — | — |
| v2: quote rule + examples, no "summarize" example | 12/15 (copied an example's answer once) | — | — |
| v3: rule listing reporting verbs | 12/15 (**added a wrong quote**: Ask Rae, "if she…") | — | — |
| **v2b (shipped): v2 + "summarize" example** | **13/15, no wrong quotes** | 11/15 | 5/15 |

Bigger is not better here: Qwen3 1.7B quoted fewer cases. Gemma 3 1B mangles text (the guard catches it).
Prompt is now 394 tokens, so the cleanup context went 512 → 1024 (+56 MB on Qwen models: 0.6B 495 → 551 MB, 1.7B
1179 → 1235 MB, Gemma 847 → 860 MB, measured).

**Bug found:** prompts over 256 tokens (n_batch) aborted the cleanup process (`GGML_ASSERT n_tokens_all <= n_batch`).
The 0.3 prompt was 247 tokens, so a few dictionary terms could push it over. Prompts are now fed in n_batch pieces.

**Rules (all dictations, cleanup model or not)**, `text/Quotes.kt`, 24 unit tests: a reporting verb (said, asked, goes,
was like, told me, texted…) + comma + words that start like speech (I, we, you, imperatives, questions, interjections);
"asked (him) are you…/what time does…" (inverted question = asked word for word); "quote … end quote" and "said quote …".
Quotes the model adds are kept only if they pass the same test (`Quotes.sanitize`), otherwise removed.

## Nov 27: punctuation (0.4)

Your own dictations stay private, so the problem was recreated:
- **Passages:** 60 dictation-style passages in 13 kinds (messages, questions without question words, lists, times and
  money, asides, possessives, quotes, notes, emails, rambles, exclamations) plus five 1.1–1.7-minute mixes. Correct
  punctuation is in `tools/vetting/punct/passages.tsv`.
- **Speech:** spoken by four offline piper voices (sherpa-onnx TTS, test-only), transcribed by the real Parakeet v2 int8
  with the app's long-dictation splitting.
- **Pipeline:** Trace's real Kotlin rules (`PunctHarness`), the real cleanup code (`vet_llm`), then the guard and quote
  check, scored by `score.py`: words aligned, then the mark after each word compared.
- **Run it:** `tools/vetting/punct/eval.sh`.

| Pipeline | Comma P / R / F1 | Full stop F1 | ? F1 | Times | Quotes | Exact |
|---|---|---|---|---|---|---|
| Parakeet raw | 0.85 / 0.73 / 0.78 | 0.92 | 1.00 | 0/2 | 0/3 | 23/65 |
| 0.3.2 (rules + cleanup) | 0.86 / 0.76 / 0.81 | 0.91 | 1.00 | 2/2 | 3/3 | 29/65 |
| **0.4 (rules + v4 prompt + 60-word windows)** | **0.92 / 0.80 / 0.86** | **0.93** | 0.98 | 2/2 | 3/3 | **31/65** |

- **Long dictations:** 0.3.2 never cleaned them (5 of 5 too long for the context). 0.4 cleans them in windows; the guard
  accepted 78 of 79 windows.
- **New rules** (`text/Punctuation.kt`, 14 tests), which work with cleanup off:
  - label colons ("Note to self:", "Quick question:");
  - exclamations ("Happy birthday!");
  - clock times ("6.15" → "6:15", Parakeet writes a dot);
  - a comma before and/but/so when a clause with its own subject follows.
- **v4 prompt:** asks for run-on splitting, commas after openers and around asides, and "!". Two new examples.
- **Remaining misses:** mostly optional-style commas (Oxford comma, "Take your time, and…") and asides the model doesn't
  bracket. Real speech is messier than TTS, so expect lower numbers on the phone.

**Seam bug found:** a long-dictation piece that starts straight into speech lost a clause ("My laptop, which is barely a
year old, keeps…" → "My laptop keeps…"). Decoding the whole audio, or adding 0.3 s of silence first, keeps it. Every
Parakeet pass now starts with 0.3 s of silence. LibriSpeech test-other WER: 3.40% → 3.43%, the same within noise.

## Nov 30: punctuation on real speech, and candidate cleanup models

You rated 0.4 punctuation about 7/10, while the synthetic test set (computer voices) scored well. Computer-voice speech is
too clean.
- **New test set:** 120 segments of real, unscripted English (Earnings-22 earnings calls, 12+ words, 5–30 s;
  `tools/vetting/punct/extract_e22.py`). Fillers are removed from the references, since Trace removes them too.
- **Transcription:** the real Parakeet v2 int8, as in the app (`transcribe.py`).
- **Scoring:** as before. "Grammar commas" ignores reference commas right after a word that can't end a phrase (the,
  our, to, of…), i.e. commas a transcriber put at a hesitation.

| Pipeline (real speech) | Comma F1 | Grammar-comma F1 | Full-stop F1 (P / R) | Cleanup passes accepted |
|---|---|---|---|---|
| Parakeet raw | 0.45 | 0.48 | 0.81 (0.73 / 0.91) | — |
| 0.4 shipped: rules + Qwen3 0.6B | 0.47 | 0.50 | 0.80 | 108/121 |
| rules + Qwen3.5 0.8B | 0.47 | — | 0.81 | 115/121 |
| rules + Llama 3.2 1B | 0.48 | — | 0.82 | 55/121 |
| rules + Granite 4.0 H 1B | 0.50 | 0.52 | 0.81 | — |
| rules + LFM2.5 1.2B | 0.46 | — | 0.81 | 16/121 (copies the prompt's examples) |
| rules + Qwen3 1.7B | 0.48 | — | 0.81 | 115/121 |
| rules + Qwen3.5 2B (1.2 GB) | **0.51** | 0.53 | 0.80 | 116/121 |
| v5 prompt ("rejoin pieces split at pauses") on Qwen3 0.6B / 3.5 0.8B / 3.5 2B | 0.48 / 0.47 / 0.49 | — | 0.81 | — |
| Dedicated punctuation models replacing Parakeet's marks: sherpa-onnx CNN-BiLSTM / Horizon mmBERT-small | 0.45 / 0.43 | — | 0.44 / 0.57 | — |
| Parakeet marks + Horizon's commas + its sentence joins | 0.50 | — | 0.83 | — |
| shipped + rule ". But/And/So/Because/Which/Or" → ", but" (previous sentence ≤ 15 words) | 0.49 | — | 0.82 | — |
| Gemma 4 E2B | not scored: 2.8 GB peak RAM on its own, over the 3 GB limit with any speech model | | | |

**Conclusions:**
- **Model swaps:** no model that fits the RAM budget meaningfully improves punctuation on real speech. The best,
  Qwen3.5 2B, gains +0.04 comma F1 at about 2.2× Qwen3 0.6B's RAM. Small instruction-tuned models leave Parakeet's
  punctuation mostly as it is and won't rejoin sentences it split at pauses, even when told to.
- **Dedicated punctuation models:** worse than Parakeet's own punctuation. They only see text; Parakeet also hears
  pauses and tone.
- **Pause timing** (`pauses.py`): wrong and correct mid-dictation full stops follow similar pauses (median 0.48 s both).
  "Pause < 0.3 s" removed 7/29 wrong and 0/7 correct ones, but on few examples. Weak signal; worth re-checking with more
  data.
- **The real gap:** commas inside sentences (grammar-comma recall ~0.4) and full stops at mid-sentence pauses.
- **A proper fix:** a small model trained for exactly this task. For example, fine-tune Qwen3 0.6B on spoken-style
  transcripts (Parakeet output → correctly punctuated text). That needs a GPU for training; the trained model would fit
  the same 551 MB.

**Bug found while testing (fixed in code, not shipped):** hybrid models (Qwen3.5, LFM2, Granite-H) carried the previous
dictation into the next answer, because the cached-prompt trick silently failed on their recurrent state. See BUILD_NOTES
J. The candidates above were run after the fix.

**Dec 3 — Qwen3.5 4B (2.6 GB, for the proposed 6 GB Lab cap):** real speech comma F1 0.52 (P 0.62 / R 0.45),
grammar-comma F1 0.55, full stop 0.81, ~4.9 s per 60-word pass on the desktop (Qwen3 0.6B: 0.47 / 0.50 / 0.80, ~1.0 s).
More commas found but more wrong ones; mid-sentence full stops unchanged. Even at 4B, general instruction models don't
fix spoken-transcript punctuation; a model trained for it is the better route.

**Dec 3 — other model families and a different speech model (same real-speech set, Earnings-22, rules + model):**

| Pipeline | Size | Comma F1 | Full-stop F1 | Desktop ms / 60 words | Notes |
|---|---|---|---|---|---|
| Parakeet + rules + Qwen3 0.6B (shipped) | 0.4 GB | 0.47 | 0.80 | ~1000 | |
| + Qwen3.5 4B | 2.6 GB | 0.52 | 0.81 | ~4900 | |
| + SmolLM3 3B | 1.8 GB | 0.52 | 0.80 | ~6100 | 14/121 timed out (empty) |
| + Ministral 3 3B | 2.0 GB | 0.46 | 0.79 | ~3800 | 16 rewrites rejected by the guard |
| + Phi-4-mini 3.8B | 2.4 GB | 0.49 | 0.83 | ~4200 | most faithful (111/121 accepted) |
| **Whisper large-v3-turbo** (speech model, no cleanup) | 1.7 GB RSS | **0.53** (0.54 + rules) | **0.86** | RTF 0.22 | WER 14.5% vs Parakeet 22.2% |
| Canary-180M (speech) | — | — | — | — | WER 41.9%, rejected |

Whisper turbo on clean read speech (LibriSpeech test-other, 150): WER 4.68% vs Parakeet 3.43%. Qwen cleanup on top of
Whisper adds nothing. Conclusion: no 3–4B instruction model is worth its RAM for punctuation; the speech model matters
more, and a small model trained on Parakeet-style transcripts (PC training plan) is the remaining route.

## Dec 3: PC training (fine-tuned Qwen3 0.6B for punctuation)

Trained on a desktop GPU (12 GB) with `tools/training/` (see its README). Nothing from
Earnings-22 was used for training.

**Training pairs** (input = what the phone gives the cleanup model, target = well-punctuated text with the same words):
- **Synthetic** (`synth.py`): clean punctuated text noised the way Parakeet errs: most commas dropped, full stops at
  "pauses" (commas, before and/but/so, mid-clause), ? and ! turned into full stops, rare fillers, repeated words and
  homophone swaps. Then Trace's rules (`rules.py`, a Python port that matches the Kotlin exactly: 37/37 unit cases and
  all 120 e22 inputs) on 85% of inputs. The final noise ("v2") over-splits more than it runs sentences together,
  because that is what Parakeet does on real speech.
- **Real ASR** (`asr_pairs.py`): the app's Parakeet v2 int8 over VoxPopuli English; the target is the human
  transcript's punctuation moved onto Parakeet's own words (`pairs_lib.transfer`), so the model never learns to rewrite.

| Source | Licence | Used (final run) |
|---|---|---|
| MediaSum (NPR/CNN interview transcripts, `ccdv/mediasum`) | research use only | 40,000 synthetic |
| SODA dialogues (`allenai/soda`) | CC BY 4.0 | 15,000 synthetic |
| VoxPopuli English transcripts, shards 10–29 (`facebook/voxpopuli`) | CC0 | 5,000 synthetic |
| VoxPopuli English audio, shard 0 (18 h) → Parakeet | CC0 | 5,368 real |

Inputs that need no change are capped at 25%; 5% held out for validation (62,035 train / 3,264 val).

**Training:** LoRA r=64 on all linear layers of Qwen3 0.6B, 1 epoch, lr 2e-4 (cosine), ~45 pairs per step, the app's
exact prompt (ChatML, `cleanup_prompt.txt`, ` /no_think`, empty think block). The constant system-prompt prefix is run
once per batch without gradients, like the app's KV-cache reuse (loss identical, ~3× faster): **41 minutes**.
Validation loss 0.29 → 0.059. Merged, converted with llama.cpp b12465 (the app's pin), quantized to Q4_K_M:
**378 MiB** (396,704,608 bytes), the same size as the shipped unsloth Qwen3 0.6B Q4_K_M, so the same RAM.

**Scores** (e22 real speech, 120 clips; Python port of the app pipeline: 60-word windows, greedy, CleanupGuard +
Quotes.sanitize; GGUFs through llama-server b12465 on CPU):

| Pipeline (real speech) | Comma P / R / F1 | Grammar-comma F1 | Full stop P / R / F1 | Guard accepted | WER input→output |
|---|---|---|---|---|---|
| Input as is (Parakeet + rules) | 0.76 / 0.35 / 0.48 | 0.51 | 0.76 / 0.91 / 0.83 | — | — |
| + Qwen3 0.6B stock, Q4_K_M (converted here) | 0.75 / 0.37 / 0.49 | 0.52 | 0.74 / 0.93 / 0.83 | 111/120 | 1.5% |
| + fine-tune run 2 (bf16) | 0.72 / 0.43 / 0.54 | — | 0.73 / 0.97 / 0.83 | 120/120 | 0.0% |
| + fine-tune run 2, Q4_K_M | 0.71 / 0.41 / 0.52 | 0.54 | 0.73 / 0.97 / 0.83 | 119/120 | 0.0% |
| + fine-tune run 3 (MediaSum-heavy, bf16) | 0.68 / 0.43 / 0.53 | — | 0.69 / 0.94 / 0.79 | 120/120 | 0.0% |
| + fine-tune run 4 (bf16) | 0.69 / 0.43 / 0.53 | — | 0.72 / 0.97 / 0.83 | 120/120 | 0.0% |
| **+ fine-tune run 4, Q4_K_M (candidate)** | **0.70 / 0.43 / 0.53** | **0.55** | **0.72 / 0.97 / 0.82** | **120/120** | **0.0%** |

- The fine-tune adds commas (recall 0.35 → 0.43), never changes words, and the guard accepts every window (stock: 111/120).
- It falls short of the 0.58 target. Three data mixes all land at 0.53–0.54, so synthetic text has hit its ceiling.
  Most remaining misses are commas a transcriber puts at hesitations ("We see that, the growth…"); full-stop precision
  stays at 0.72 because the model keeps most of Parakeet's pause stops.
- VoxPopuli audio adds little: Parakeet was trained on it (model card), and its commas already match the references.
- Not done at first: the 60 dictation passages (TTS) and quotes through the real app pipeline (`eval.sh`). The
  passages are covered in the next section (Python pipeline); `eval.sh` still needs the Android tooling.
- **Next lever (tried below):** real spontaneous speech with human punctuation: SPGISpeech and GigaSpeech.

### Dec 3, later: real speech, dictation check, comma bias (run 6)

**Real speech didn't help.** With a Hugging Face login, 2 shards each of SPGISpeech (`kensho/spgispeech`, M)
and GigaSpeech (`speechcolab/gigaspeech`, m, audiobooks skipped) went through the app's Parakeet (`asr_pairs.py`;
GigaSpeech's upper-case `<COMMA>` text converted, case taken from Parakeet). `asr_stats.py` compares Parakeet+rules
with each dataset's references:

| Set | Comma recall / precision of the input vs the reference | Reading |
|---|---|---|
| VoxPopuli | 0.79 / 0.79 | in Parakeet's training |
| SPGISpeech | 0.81 / 0.72 | looks like Parakeet was trained on it too |
| GigaSpeech (podcasts, YouTube) | 0.68 / 0.59 | new to Parakeet, but its references have *fewer* commas than Parakeet |
| Earnings-22 (test) | 0.39 / 0.79 | the references have many more commas than Parakeet |

Run 5a (run 4 + 6,301 GigaSpeech + 2,673 SPGISpeech pairs): comma F1 **0.50** (bf16), down from 0.53. Both sets
teach the model to drop commas, the opposite of what the test references want. Stopped there.

**Dictation passages (TTS), now run on the PC.** The 65 passages were spoken with four piper voices
(`tools/vetting/punct/synth.py`, sherpa-onnx 1.12 in a separate venv because 2.0 dropped the piper frontend) and
transcribed by the app's Parakeet (`transcribe.py`, 0.3 s lead, app splitting). They go through the same Python pipeline as
e22 (not `eval.sh`, so not identical to the Nov 27 numbers). **Run 4 was worse than stock here**: comma F1 0.81 vs 0.86.
It turned the rules' ", and …" into ". And …" and "Quick question:" into "Quick question,". Cause: in the synthetic
pairs the rules rejoin a run-on with ", and" while the conversational target starts a new sentence ("And …"), and
targets mapped colons to commas.

**Run 6** = run 4 recipe with "v3" synthetic data (`synth.py --target-rules`): the rules' sure fixes (label colons, "!",
clock times) are applied to targets too, and where the input has ", and/but/so/or" and the target ". And", the target
keeps the comma. 41.9 minutes; validation loss 0.056.

**Comma bias.** The fine-tunes are recall-limited (P 0.70 / R 0.42), so a logit bias on the "," token was tried
(llama.cpp's logit-bias sampler, before greedy; `export_gguf.py --comma-bias`). It was picked on half of each test set
(even clips) and checked on the other half (odd clips). +1 was the best value on half A for both sets.

| Q4_K_M, Python pipeline | e22 comma P / R / F1 | e22 full stop F1 | TTS comma F1 | TTS full stop F1 | TTS exact |
|---|---|---|---|---|---|
| Input as is (rules) | 0.76 / 0.35 / 0.48 | 0.83 | 0.83 | 0.90 | 30/65 |
| Stock Qwen3 0.6B | 0.75 / 0.37 / 0.49 | 0.83 | **0.86** | 0.91 | 35/65 |
| Run 4 | 0.70 / 0.43 / 0.53 | 0.82 | 0.81 | 0.92 | 29/65 |
| Run 4, bias +1 | 0.61 / 0.52 / 0.56 | 0.84 | 0.81 | 0.92 | 32/65 |
| Run 6 | 0.70 / 0.42 / 0.52 | 0.82 | 0.84 | 0.93 | 33/65 |
| **Run 6, bias +1 (candidate)** | **0.62 / 0.51 / 0.56** | **0.84** | **0.85** | **0.94** | **36/65** |
| Run 6, bias +1.5 | 0.55 / 0.56 / 0.55 | 0.84 | 0.84 | 0.93 | 35/65 |

Held-out halves for run 6 bias +1: e22 half B 0.55 (unbiased run 4 on half B: 0.52); TTS half B 0.82.

- **Run 6 + bias +1 is the first that beats stock on both sets**: real-speech commas +0.07, full stops +0.01; on
  dictation, commas equal within noise (0.85 vs 0.86), full stops +0.03, one more exact passage. The guard accepts all
  windows on both sets, and words almost never change (WER input→output ≤ 0.1%). Times 2/2 and quotes 3/3, as before.
- Still short of the 0.58 target (0.56). The bias trades comma precision (0.70 → 0.62) for recall (0.42 → 0.51).
- The bias needs one app change: a logit-bias sampler on the "," token (Qwen3 token id 11) before greedy in
  `trace_llm.cpp`. Without it, run 6 alone is 0.52 / 0.82 on e22 and 0.84 / 0.93 on TTS.
- Found on the way: Parakeet writes "about$45" and "now$1.1,350" for dollar amounts, and the rules keep them. A rule for a space
  before "$" after a letter would fix the first.

**Dec 3 — run 6 through the real app pipeline (cloud check).** File from `huggingface.co/H0plessR0mant1c/Q4` at commit
`1b3c6bf`, size and SHA-256/512 match the training run. `eval.sh` = Kotlin rules → `trace_llm.cpp` (vet_llm, now with
`VET_COMMA_BIAS`) → CleanupGuard, v4 prompt, 60-word windows:

| Model | e22 comma P / R / F1 | e22 full stop | e22 guard | TTS-65 comma F1 | TTS full stop | TTS exact |
|---|---|---|---|---|---|---|
| Stock Qwen3 0.6B | 0.75 / 0.36 / 0.49 | 0.82 | 14 rejected | 0.87 | 0.92 | 34/65 |
| Run 6, no bias | 0.71 / 0.42 / 0.53 | 0.83 | all ok | 0.85 | 0.93 | 34/65 |
| Run 6, comma bias +1 | 0.61 / 0.52 / 0.56 | 0.83 | all ok | 0.85 | 0.94 | 36/65 |

Matches the PC's Python port. Added to the catalog as "Trace Punctuation 0.6B" (`commaBias = 1.0`), not the default.

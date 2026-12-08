# Trace

**Voice dictation for Android that never leaves your phone.**

Tap any text field, tap the bubble, talk. Your words appear where the cursor is, in any app. Speech recognition and
text cleanup run entirely on the phone: no account, no cloud, no audio stored.

<p align="center"><img src="docs/store/01-hero.png" width="24%"> <img src="docs/store/02-private.png" width="24%">
<img src="docs/store/03-cleanup.png" width="24%"> <img src="docs/store/04-fix.png" width="24%"></p>

## Features

- **A bubble that works in every app.** It appears when a text field is focused. Tap to talk (or hold, talk, release),
  drag it anywhere, hide it for 10 minutes by dropping it on the ✕. It never appears on password fields.
- **Accurate, on-device speech models.** Moonshine Medium streams text while you talk and is built in. Parakeet TDT 0.6B
  is the most accurate and downloads in-app.
- **Cleanup that keeps your words.** Removes "um" and "uh", handles "scratch that", spoken punctuation, numbered lists,
  quotes and run-on sentences. An optional small language model (Trace Punctuation 0.6B, fine-tuned for this job) adds
  the commas and sentence breaks speech leaves out. A guard rejects any rewrite that drops or changes your words.
- **Fix it in one tap.** Double-tap the bubble to correct a word ("Ray" → "Rae") and add it to your dictionary. Fix the
  same word twice and Trace learns it.
- **Dictionary, snippets and Memory.** Teach it names and terms, say "my email" to type your address, and leave notes
  ("Rae is my coworker, she/her") that help with names and pronouns.
- **Looks like it belongs.** Trace's own theme, Material You or any colour you pick, light/dark and pure black (OLED).
  The bubble can match the app you're typing in: brand colours for 200+ apps, a contrasting bubble for black-and-white
  ones, and your own colour per app.
- **Know your phone.** Each model is marked Recommended, Runs here, or Not supported for your phone, with a real speed
  test. Trace backs off when the phone is hot or in battery saver.

## Privacy and security

- **Two builds of the same app.** *Full* can download vetted model files from Hugging Face, only when you allow it.
  *Offline* has no internet permission at all, enforced by Android. Install one over the other and everything stays.
- **No open ports, no other network use.** The full build only makes outgoing HTTPS requests to huggingface.co, trusts
  system certificates only, and a build check fails if any other code can reach the network.
- **Every model file is verified.** Each download is pinned to an exact commit and checked against its size, SHA-256 and
  SHA-512 before use. A swapped file is refused.
- **Encrypted at rest.** History (your last 50 dictations, the only text kept), Dictionary, Snippets and Memory are in a
  SQLCipher database (AES-256, HMAC-SHA512 per page) with the key in the Android Keystore. Optional fingerprint lock and
  screenshot blocking.
- **Opt-in only:** "Collect training examples" keeps what Trace heard next to what you corrected it to, so you can train
  a better model yourself. Off by default, capped, encrypted, exported only by you.

## System requirements

| | Minimum | Recommended |
|---|---|---|
| **Trace** | Android 10, 64-bit ARM, 3 GB RAM, ~400 MB free | Android 13+, 6 GB+ RAM |
| Moonshine Medium (speech, built in) | 4 GB RAM, 2 fast cores | 6 GB, 4 fast cores |
| Parakeet TDT 0.6B (speech, most accurate) | 6 GB RAM, 4 fast cores | 8 GB, 4 fast cores at 2.8 GHz+ |
| Trace Punctuation / Qwen3 0.6B (cleanup) | 6 GB RAM, ARMv8.2 dot product | 8 GB |
| Gemma 3 1B / Qwen3 1.7B (cleanup) | 8 GB RAM, ARMv8.2 dot product | 12 GB, 2.8 GHz+ |

Speech plus cleanup is budgeted at 1.5 GB of RAM, with a hard limit of 3 GB.

## Install

Download the APK from Releases and install it (allow "install unknown apps" for your browser or file manager). The
in-app Setup guide walks through the permissions: microphone, the accessibility service that shows the bubble and types
your words, and notifications.

## Build

Requires the Android SDK (API 37), NDK and JDK 17.

```
./gradlew assembleFullRelease      # with the in-app model downloader
./gradlew assembleOfflineRelease   # no internet permission
./gradlew testFullDebugUnitTest testOfflineDebugUnitTest
```

The build fetches the native runtimes and the Moonshine model (pinned versions, checked by hash). Release APKs are
signed with `tools/release/sign.sh` (APK Signature Scheme v3 with key rotation); use your own key for your builds.

## How it's made

- `app/`: the Android app (Kotlin, Jetpack Compose, C++ for llama.cpp and the JNI bridges).
- `tools/vetting/`: how every model was tested: word error rate, punctuation scores on real and synthetic speech,
  RAM and speed. Results in `docs/vetting/VETTING.md`.
- `tools/training/`: fine-tuning the punctuation model (LoRA on Qwen3 0.6B, GGUF export, scoring).
- `tools/brands/`: the brand colour table (`apps.tsv` → `BrandTable.kt`).

## Credits

| | |
|---|---|
| **Hopeless Romantic** | Ideation & Product Direction · Design · QA & Real-World Testing · Model Training |
| **Claude (Anthropic)** | Development · Model Research & Evaluation · Test Tooling · Security Review |

## Licence

Apache License 2.0. See [LICENSE](LICENSE) and [NOTICE](NOTICE) for third-party software, data and model licences.

# OWASP MASVS 2 self-assessment — Trace 0.3

This is a **self-assessment**, not a certification. Certification of a whole app (e.g. MASVS
via an accredited lab, FIPS 140-3 for crypto modules) needs a third party. Trace uses the
platform's own validated crypto (Android Keystore / BoringSSL) instead of rolling its own.
Line numbers refer to this commit.

Legend: ✅ implemented · ⚠️ partial / by design · ❌ not done

## MASVS-STORAGE

| Control | Status | Where |
|---|---|---|
| Sensitive data only stored when needed | ✅ | Only History (last 50), Dictionary, Snippets: `app/src/main/java/app/trace/data/Db.kt:57` |
| Encrypted at rest | ✅ | SQLCipher (AES-256, HMAC-SHA512 per page): `app/src/main/java/app/trace/data/Db.kt:79`; key handling `app/src/main/java/app/trace/security/DbKey.kt:18` |
| Plaintext migration | ✅ | `app/src/main/java/app/trace/security/DbKey.kt:32` (old file overwritten, deleted) |
| Usage data encrypted | ✅ | Per-app log + stats in AES-256-GCM store: `app/src/main/java/app/trace/security/SecureStore.kt:12` |
| UI settings | ⚠️ | Plain SharedPreferences, by design: no personal data (theme, sizes, model ids). `app/src/main/java/app/trace/Settings.kt:27` |
| No audio on disk | ✅ | Capture is memory-only `app/src/main/java/app/trace/audio/AudioCapture.kt:12`; Moonshine `return_audio_data=false`, no `save_input_wav_path` `app/src/main/java/app/trace/engine/MoonshineEngine.kt:60` |
| Buffers wiped after use | ⚠️ | Trace's PCM chunks and Parakeet buffer zeroed `app/src/main/java/app/trace/service/DictationHost.kt:245`, `app/src/main/java/app/trace/engine/ParakeetEngine.kt:93`; cleanup prompt buffers zeroed `app/src/main/cpp/trace_llm.cpp:161`. Native buffers inside ONNX Runtime/Moonshine can't be wiped from outside; Java strings are immutable. |
| Backups excluded | ✅ | `allowBackup=false`, data-extraction rules exclude everything: `app/src/main/res/xml/data_extraction_rules.xml` |
| Logs | ✅ | No transcript is ever logged; release builds strip v/d/i: `app/proguard-rules.pro:17` |
| Clipboard | ⚠️ | Used only for paste-mode insertion: clip flagged sensitive, restored/cleared after 400 ms `app/src/main/java/app/trace/insert/TextInserter.kt:156` |
| Screenshots / Recents | ⚠️ | Optional `FLAG_SECURE` for History/Dictionary (off by default so you can report bugs) `app/src/main/java/app/trace/ui/MainActivity.kt:79` |

## MASVS-CRYPTO

| Control | Status | Where |
|---|---|---|
| Strong, standard algorithms | ✅ | AES-256-GCM (Keystore) `app/src/main/java/app/trace/security/KeyVault.kt:49`; SQLCipher 4 AES-256/HMAC-SHA512/PBKDF2-HMAC-SHA512 |
| Unique IV per encryption (NIST SP 800-38D) | ✅ | Keystore-generated random 96-bit IV, `setRandomizedEncryptionRequired(true)` `app/src/main/java/app/trace/security/KeyVault.kt:40`; self-test checks two IVs differ `app/src/main/java/app/trace/security/KeyVault.kt:76` |
| Keys in hardware, non-exportable | ✅ | StrongBox if present, else TEE `app/src/main/java/app/trace/security/KeyVault.kt:41`; level reported `app/src/main/java/app/trace/security/KeyVault.kt:64` |
| No hard-coded keys | ✅ | DB key = 32 bytes from SecureRandom, stored only wrapped `app/src/main/java/app/trace/security/DbKey.kt:6` |
| Integrity of downloaded code/data | ✅ | Every model file pinned with SHA-256 + SHA-512 `app/src/main/java/app/trace/models/ModelCatalog.kt:20`, verified after download `app/src/full/java/app/trace/models/download/Downloader.kt:85`; full re-hash after install/import, then at every load against an AES-256-GCM (Keystore) sealed record of file sizes and modification times, re-hashed in full on any change, and weekly while charging and idle (`ModelStore.verify`, `ModelVerifyJob`). Since 0.4: hashing ~0.5–1.1 GB at every load warmed the phone. |

## MASVS-AUTH

| Control | Status | Where |
|---|---|---|
| Local authentication for sensitive screens | ⚠️ | Optional BiometricPrompt (strong biometric or device credential) gates History/Dictionary `app/src/main/java/app/trace/ui/MainActivity.kt:83`. It is a UI gate, not a crypto binding: the database key is not auth-bound because the bubble must read the dictionary while the phone is in use. |

## MASVS-NETWORK

| Control | Status | Where |
|---|---|---|
| Offline build has no network | ✅ | `INTERNET` removed `app/src/offline/AndroidManifest.xml:6`; build fails otherwise (`verifyNoNetwork*`, app/build.gradle.kts) |
| Network code confined | ✅ | Build-time class scan: only `app.trace.models.download` may reference java.net/javax.net/OkHttp `app/build.gradle.kts:377`. Negative test: a planted `java.net.URL` in a UI class failed the build. |
| TLS 1.3 only, system CAs only, no cleartext | ✅ | `app/src/full/java/app/trace/models/download/HttpsTransport.kt:18`; `app/src/full/res/xml/network_security_config.xml` |
| Host allowlist incl. redirects | ✅ | `app/src/full/java/app/trace/models/download/Downloader.kt:17`; every hop checked `app/src/full/java/app/trace/models/download/HttpsTransport.kt:26` |
| User control | ✅ | Master switch off by default, auto-off after downloads `app/src/full/java/app/trace/models/download/FlavorDownloads.kt:106` |
| Certificate pinning | ❌ | Not done: Hugging Face rotates CDN certificates; integrity is guaranteed by the pinned file hashes instead. |

## MASVS-PLATFORM

| Control | Status | Where |
|---|---|---|
| Exported components minimal | ✅ | Only launcher aliases, the accessibility service (system-permission protected) and the IME (system-permission protected) are exported; services/receivers are `exported=false`: `app/src/main/AndroidManifest.xml` |
| Password fields | ✅ | Never shown/inserted on password fields `app/src/main/java/app/trace/bubble/TraceAccessibilityService.kt:42` |
| Accessibility data minimisation | ✅ | Reads only the focused field; keeps no screen content; bubble log stores package + yes/no signals only `app/src/main/java/app/trace/bubble/BubbleLog.kt:10` |
| Cleanup-model prompt injection | ✅ | Transcript delimited, tags neutralised `app/src/main/java/app/trace/llm/CleanupPrompt.kt:25`; output guard `app/src/main/java/app/trace/llm/CleanupGuard.kt:35` |

## MASVS-CODE

| Control | Status | Where |
|---|---|---|
| Dependencies pinned | ✅ | Native archives pinned by SHA-256 `app/build.gradle.kts:142`; llama.cpp by commit `app/build.gradle.kts:265` |
| Native hardening (own code) | ✅ | `-fstack-protector-strong -D_FORTIFY_SOURCE=2`, `-z relro -z now`, non-exec stack: `app/src/main/cpp/CMakeLists.txt:37` (verified: BIND_NOW, GNU_RELRO, `__stack_chk_fail`, `__*_chk` present) |
| JNI input bounds | ✅ | Input size caps and UTF-8 validation `app/src/main/cpp/jni_llm.cpp:17`; context/thread limits `app/src/main/cpp/trace_llm.cpp:49` |
| Prebuilt native libs | ⚠️ | ORT, Moonshine, sherpa-onnx are vendor binaries (16 KB-aligned, verified); their internal hardening is the vendors'. |
| Crash isolation | ✅ | Speech engine (`:engine`) and cleanup model (`:llm`) run in their own processes |

## MASVS-RESILIENCE

| Control | Status | Notes |
|---|---|---|
| Anti-tamper / root detection / obfuscation | ⚠️ | R8 shrinking/optimisation only. Deliberately not doing root detection or obfuscation: Trace holds no secrets worth protecting from its own owner, and the sideload build is signed with a debug key (replace with your own key for distribution). |

## MASVS-PRIVACY

| Control | Status | Notes |
|---|---|---|
| Data minimisation | ✅ | No account, no analytics, no telemetry. ORT's telemetry is inactive on Android (its log confirms "telemetry is unavailable"). |
| User control over data | ✅ | Clear History, delete words, clear per-app log, delete models. |
| Transparency | ✅ | README + this document + in-app Privacy & security screen. |

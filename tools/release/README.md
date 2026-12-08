# Signing releases

From 0.6, release APKs are signed with Trace's release key **and** a rotation record (APK Signature Scheme v3 lineage)
that links it to the old key used for 0.3.0–0.5.0. Phones with an older Trace accept the new APK as a normal update and
keep all data. Keys stay outside the repo (`~/.android` on the build machine, plus the owner's private backup).

```
./gradlew assembleFullRelease assembleOfflineRelease
tools/release/sign.sh app/build/outputs/apk/full/release/app-full-release.apk dist/trace-<ver>-full.apk
tools/release/sign.sh app/build/outputs/apk/offline/release/app-offline-release.apk dist/trace-<ver>-offline.apk
```

Tested Dec 7 on the emulator (Android 16 image, release build):

| Install over an old-key Trace | Result |
|---|---|
| New key + lineage (`sign.sh`) | Accepted; every file in the app's data folder byte-identical; app starts and opens its encrypted database |
| New key only, no lineage | Refused (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`) |
| Old key only, after a rotated update | Refused (expected: from then on every release goes through `sign.sh`) |

Data survives because Android Keystore keys and app data belong to the app's user ID, not to its signing certificate.
Needs Android 9+ (Trace's minimum is 10).

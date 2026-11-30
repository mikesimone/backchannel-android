# lib/argon2 — Argon2 (passphrase KDF), built from source

Replaces the Maven Central AAR `im.molly:argon2:13.1-1`, whose `libargon2.so` is 4 KB page aligned and
was rejected by Google Play ("Artifact does not support 16KB page size", bc21, 2026-11-30). Built here
by Gradle (`externalNativeBuild`, CMake) for armeabi-v7a, arm64-v8a and x86_64 with
`-Wl,-z,max-page-size=16384`; no prebuilt binaries are committed.

Same Java API (`org.signal.argon2.*`) and same library name (`System.loadLibrary("argon2")`).
`PassphraseBasedKdf` derives the database key with it, so the output must never change: any update
must be checked against known vectors (phc-winner-argon2 `src/test.c`) on a device or emulator.

## Vendored source

- https://github.com/mollyim/argon2, tag **13.1-1**, commit `b0f538525a2a6a55f0aeaf75fba33bb75d9170c7`
  (2020-02-10). License per its POM: GPLv3.
  - `android/argon2/src/main/java/org/signal/argon2/` -> `src/main/java/org/signal/argon2/` (unmodified)
  - `android/argon2/jni/org_signal_argon2_Argon2Native.{c,h}` -> `src/main/cpp/` (unmodified)
  - `android/argon2/jni/Android.mk` ported to `src/main/cpp/CMakeLists.txt` (same sources, `-Wall`,
    `--build-id=none` for non-debug builds) plus 16 KB max/common page size.
  - Instrumented tests (`src/androidTest`) not copied (they need assertj).
- Its submodule https://github.com/P-H-C/phc-winner-argon2, tag **20190702**, commit
  `62358ba2123abd17fccf2a108a301d4b52c01a7c`. License: CC0 / Apache-2.0,
  `src/main/cpp/phc-winner-argon2/LICENSE`. Copied unmodified, trimmed to `include/`, the `src/` files
  the Android library build compiles (reference implementation, `ref.c`) and `LICENSE`/`README.md`.

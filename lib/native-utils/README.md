# lib/native-utils — Molly's native-utils, built from source

Replaces the Maven Central AAR `im.molly:native-utils:1.0.0`, whose `libnative-utils.so` is 4 KB page
aligned and was rejected by Google Play ("Artifact does not support 16KB page size", bc21,
2026-11-30). Built here by Gradle (`externalNativeBuild`, CMake) for armeabi-v7a, arm64-v8a and x86_64
with `-Wl,-z,max-page-size=16384`; no prebuilt binaries are committed.

Native code only, same library name (`System.loadLibrary("native-utils")`): the JNI functions belong to
`org.thoughtcrime.securesms.util.FileUtils` (core/util) and `WipeMemoryService` (app).

## Vendored source

- https://github.com/mollyim/ndkutil, tag **v1.0.0**, commit `c45343a0bc36b9427d0e1b997b87c058bea1397d`
  (2021-12-16). License per its POM: GPLv3 (the app's licensee config previously allowed it as
  AGPL-3.0-or-later).
  - `native-utils/src/main/cpp/*.{c,cpp,h}` -> `src/main/cpp/` (unmodified)
  - `Android.mk` / `Application.mk` ported to `src/main/cpp/CMakeLists.txt` (same sources, `-Wall`,
    `c++_static`, `--build-id=none` for non-debug builds) plus 16 KB max/common page size.

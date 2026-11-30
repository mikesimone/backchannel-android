// BACKCHANNEL: Molly's Argon2 wrapper (im.molly:argon2:13.1-1), built from source so that
// libargon2.so is 16 KB page aligned (Google Play requirement). Same Java API, same library name.
plugins {
  id("signal-library")
}

android {
  namespace = "org.signal.argon2"
  // Same NDK as the app and the reproducible-build Docker image.
  ndkVersion = libs.versions.ndk.get()

  defaultConfig {
    ndk {
      //noinspection ChromeOsAbiSupport
      abiFilters += listOf("armeabi-v7a", "arm64-v8a", "x86_64")
    }
  }

  externalNativeBuild {
    cmake {
      path = file("src/main/cpp/CMakeLists.txt")
      version = providers.gradleProperty("backchannel.cmakeVersion").getOrElse(libs.versions.cmake.get())
    }
  }
}

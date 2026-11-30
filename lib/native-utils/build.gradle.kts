// BACKCHANNEL: Molly's native-utils (im.molly:native-utils:1.0.0, source mollyim/ndkutil), built
// from source so that libnative-utils.so is 16 KB page aligned (Google Play requirement).
// Native code only: the JNI entry points belong to the app's FileUtils and WipeMemoryService.
plugins {
  id("signal-library")
}

android {
  namespace = "im.molly.native_utils"
  // Same NDK as the app and the reproducible-build Docker image.
  ndkVersion = libs.versions.ndk.get()

  defaultConfig {
    ndk {
      //noinspection ChromeOsAbiSupport
      abiFilters += listOf("armeabi-v7a", "arm64-v8a", "x86_64")
    }
    externalNativeBuild {
      cmake {
        // Upstream Application.mk: APP_STL := c++_static
        arguments += listOf("-DANDROID_STL=c++_static")
      }
    }
  }

  externalNativeBuild {
    cmake {
      path = file("src/main/cpp/CMakeLists.txt")
      version = providers.gradleProperty("backchannel.cmakeVersion").getOrElse(libs.versions.cmake.get())
    }
  }
}

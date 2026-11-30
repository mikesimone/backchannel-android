# BACKCHANNEL: CMake port of mollyim/ndkutil's native-utils/src/main/cpp/Android.mk (v1.0.0).
# Same sources and flags; adds explicit 16 KB ELF segment alignment for Google Play.
cmake_minimum_required(VERSION 3.22.1)
project(native-utils C CXX)

add_library(native-utils SHARED
  org_thoughtcrime_securesms_util_FileUtils.cpp
  org_thoughtcrime_securesms_service_WipeMemoryService.c
)
target_include_directories(native-utils PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})
target_compile_options(native-utils PRIVATE -Wall)
target_link_options(native-utils PRIVATE
  -Wl,-z,max-page-size=16384
  -Wl,-z,common-page-size=16384
  $<$<NOT:$<CONFIG:Debug>>:-Wl,--build-id=none>
)

# BACKCHANNEL: CMake port of mollyim/argon2's android/argon2/jni/Android.mk (13.1-1).
# Same sources and flags; adds explicit 16 KB ELF segment alignment for Google Play.
cmake_minimum_required(VERSION 3.22.1)
project(argon2 C)

set(ARGON2_DIR ${CMAKE_CURRENT_SOURCE_DIR}/phc-winner-argon2)

add_library(argon2 SHARED
  org_signal_argon2_Argon2Native.c
  ${ARGON2_DIR}/src/blake2/blake2b.c
  ${ARGON2_DIR}/src/argon2.c
  ${ARGON2_DIR}/src/core.c
  ${ARGON2_DIR}/src/encoding.c
  ${ARGON2_DIR}/src/genkat.c
  ${ARGON2_DIR}/src/ref.c
  ${ARGON2_DIR}/src/thread.c
)
target_include_directories(argon2 PRIVATE ${ARGON2_DIR}/include)
target_compile_options(argon2 PRIVATE -Wall)
target_link_options(argon2 PRIVATE
  -Wl,-z,max-page-size=16384
  -Wl,-z,common-page-size=16384
  $<$<NOT:$<CONFIG:Debug>>:-Wl,--build-id=none>
)

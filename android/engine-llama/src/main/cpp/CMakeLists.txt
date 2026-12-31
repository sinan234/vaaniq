cmake_minimum_required(VERSION 3.22.1)
project(vaaniq_llama)
include(FetchContent)
# Pinned llama.cpp v1.2.0 (stable semver tag, 2026-12-16; b7000 was not a
# valid ref). Deviation noted: FetchContent at build time instead of vendored
# submodule, until submodule can be added.
FetchContent_Declare(llama
  GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
  GIT_TAG v1.2.0
  GIT_SHALLOW TRUE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
# Static llama/ggml into the single wrapper .so; 16 KB page alignment for
# every target defined below (NDK r27 does not align by default).
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
add_link_options("-Wl,-z,max-page-size=16384" "-Wl,-z,common-page-size=16384")
FetchContent_MakeAvailable(llama)
add_library(vaaniq_llama SHARED vaaniq_llama.cpp)
target_link_libraries(vaaniq_llama llama android log)

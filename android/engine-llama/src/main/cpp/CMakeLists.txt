cmake_minimum_required(VERSION 3.22.1)
project(vaaniq_llama)
include(FetchContent)
# Pinned llama.cpp (plan: pinned, own facade). Deviation noted: FetchContent at
# build time instead of vendored submodule, until submodule can be added.
FetchContent_Declare(llama
  GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
  GIT_TAG b7000
  GIT_SHALLOW TRUE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
FetchContent_MakeAvailable(llama)
add_library(vaaniq_llama SHARED vaaniq_llama.cpp)
target_link_libraries(vaaniq_llama llama android log)

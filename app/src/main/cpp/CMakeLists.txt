cmake_minimum_required(VERSION 3.22.1)
project(tracellm C CXX)

# llama.cpp, pinned commit (see app/build.gradle.kts: fetchLlama). CPU only, no
# networking, no tools: just the library.
set(LLAMA_SRC "" CACHE PATH "llama.cpp source directory")
if(NOT EXISTS "${LLAMA_SRC}/CMakeLists.txt")
    message(FATAL_ERROR "llama.cpp sources not found at '${LLAMA_SRC}'")
endif()

set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)     # plain threads, no OpenMP spin-waits
set(GGML_LLAMAFILE ON CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)

if(ANDROID_ABI STREQUAL "arm64-v8a")
    # Every arm64 phone since 2019 has dotprod + fp16; i8mm is left out on purpose so
    # an older CPU can never hit an illegal instruction.
    set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "" FORCE)
elseif(ANDROID_ABI STREQUAL "x86_64")
    # Emulator builds: baseline x86-64 only (software CPU emulation may lack AVX).
    foreach(opt GGML_AVX GGML_AVX2 GGML_AVX512 GGML_FMA GGML_F16C GGML_BMI2 GGML_AVX_VNNI)
        set(${opt} OFF CACHE BOOL "" FORCE)
    endforeach()
endif()

# Hardening (SEI CERT C/C++ guidance): stack protector, fortified libc calls,
# full RELRO and immediate binding.
set(HARDEN_FLAGS "-fstack-protector-strong -D_FORTIFY_SOURCE=2 -fPIC -fno-strict-aliasing")
set(CMAKE_C_FLAGS "${CMAKE_C_FLAGS} ${HARDEN_FLAGS}")
set(CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS} ${HARDEN_FLAGS}")
set(CMAKE_SHARED_LINKER_FLAGS "${CMAKE_SHARED_LINKER_FLAGS} -Wl,-z,relro,-z,now -Wl,-z,noexecstack -Wl,--gc-sections")

add_subdirectory(${LLAMA_SRC} llama-build EXCLUDE_FROM_ALL)

add_library(tracellm SHARED trace_llm.cpp jni_llm.cpp)
target_compile_features(tracellm PRIVATE cxx_std_17)
target_compile_options(tracellm PRIVATE -Wall -Wextra -Wno-deprecated-declarations -Wno-unused-parameter -ffunction-sections -fdata-sections)
target_link_libraries(tracellm PRIVATE llama log)

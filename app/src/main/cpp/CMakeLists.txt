cmake_minimum_required(VERSION 3.22.1)
project(localdoc_llama LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_C_STANDARD 11)

option(FETCH_LLAMA_CPP "Fetch llama.cpp from GitHub if not present locally" OFF)

set(LLAMA_CPP_DIR "${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp")

if(EXISTS "${LLAMA_CPP_DIR}/CMakeLists.txt")
    message(STATUS "Using local llama.cpp at ${LLAMA_CPP_DIR}")
    set(LLAMA_SOURCE_DIR "${LLAMA_CPP_DIR}")
elseif(FETCH_LLAMA_CPP)
    include(FetchContent)
    message(STATUS "Fetching llama.cpp (pinned tag b13843)...")
    FetchContent_Declare(
        llama_cpp
        GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
        GIT_TAG        b13843
        GIT_SHALLOW    TRUE
    )
    set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
    set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
    set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
    set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_UI OFF CACHE BOOL "" FORCE)
    set(LLAMA_CONNECT OFF CACHE BOOL "" FORCE)
    set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
    set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
    FetchContent_MakeAvailable(llama_cpp)
    set(LLAMA_SOURCE_DIR "${llama_cpp_SOURCE_DIR}")
else()
    message(FATAL_ERROR
        "llama.cpp not found at ${LLAMA_CPP_DIR}.\n"
        "Run ./scripts/setup_llama_cpp.sh or pass -PfetchLlamaCpp=true to Gradle."
    )
endif()

# Enforce static GGML/llama linking into a single lean liblocaldoc_llama.so for Android
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_UI OFF CACHE BOOL "" FORCE)
set(LLAMA_CONNECT OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)

# ARM64 baseline compatibility: use -march=armv8-a so ARMv8.0-A devices without
# optional fp16/dotprod extensions never crash with SIGILL.
set(GGML_CCACHE OFF CACHE BOOL "" FORCE)
if(${ANDROID_ABI} STREQUAL "arm64-v8a")
    set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "" FORCE)
    add_compile_options(-O3 -march=armv8-a)
elseif(${ANDROID_ABI} STREQUAL "x86_64")
    add_compile_options(-O3 -msse4.2)
endif()

if(EXISTS "${LLAMA_CPP_DIR}/CMakeLists.txt")
    add_subdirectory("${LLAMA_CPP_DIR}" "${CMAKE_BINARY_DIR}/llama.cpp_build" EXCLUDE_FROM_ALL)
endif()

add_library(localdoc_llama SHARED
    llama_jni.cpp
    gguf_inspector.cpp
)

target_include_directories(localdoc_llama PRIVATE
    "${LLAMA_SOURCE_DIR}/include"
    "${LLAMA_SOURCE_DIR}/ggml/include"
    "${CMAKE_CURRENT_SOURCE_DIR}"
)

target_compile_options(localdoc_llama PRIVATE
    -O3
    -fvisibility=hidden
    -ffunction-sections
    -fdata-sections
    -Wall
    -Wextra
    -Wno-unused-parameter
)

target_link_options(localdoc_llama PRIVATE
    -Wl,--gc-sections
    -Wl,--exclude-libs,ALL
)

find_library(LOG_LIB log)
find_library(ANDROID_LIB android)

target_link_libraries(localdoc_llama
    llama
    ${LOG_LIB}
    ${ANDROID_LIB}
)

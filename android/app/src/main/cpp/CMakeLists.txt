cmake_minimum_required(VERSION 3.22.1)
project("pulsedsp_native" LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

get_filename_component(COREDSP_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../../CoreDSP" ABSOLUTE)

if(NOT EXISTS "${COREDSP_DIR}/include/PulseDSP/DSPPipeline.hpp")
    message(FATAL_ERROR "CoreDSP not found at ${COREDSP_DIR}")
endif()

set(COREDSP_SOURCES
    "${COREDSP_DIR}/src/BiquadEQ.cpp"
    "${COREDSP_DIR}/src/Compressor.cpp"
    "${COREDSP_DIR}/src/DSPPipeline.cpp"
    "${COREDSP_DIR}/src/LoudnessMeter.cpp"
    "${COREDSP_DIR}/src/LrcParser.cpp"
    "${COREDSP_DIR}/src/PeakLimiter.cpp"
    "${COREDSP_DIR}/src/PulseDSP_CAPI.cpp"
    "${COREDSP_DIR}/src/VarispeedResampler.cpp"
)

find_package(oboe REQUIRED CONFIG)

add_library(pulsedsp_native SHARED
    ${COREDSP_SOURCES}
    FastLoudnessScanner.cpp
    MediaCodecDecoder.cpp
    OboeAudioEngine.cpp
    PulseDSP_JNI.cpp
)

target_include_directories(pulsedsp_native PRIVATE
    "${COREDSP_DIR}/include"
    "${CMAKE_CURRENT_SOURCE_DIR}"
    "${CMAKE_CURRENT_SOURCE_DIR}/third_party"
)

target_compile_options(pulsedsp_native PRIVATE
    -Wall
    -Wextra
    -Wno-unused-parameter
    $<$<CONFIG:Release>:-O3 -fno-math-errno -fvisibility=hidden -ffunction-sections -fdata-sections -DNDEBUG>
    $<$<NOT:$<CONFIG:Release>>:-O2>
)

target_link_options(pulsedsp_native PRIVATE
    $<$<CONFIG:Release>:-Wl,--gc-sections,-s -Wl,--exclude-libs,ALL>
)

target_link_libraries(pulsedsp_native PRIVATE
    oboe::oboe
    mediandk
    android
    log
)

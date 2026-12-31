cmake_minimum_required(VERSION 3.22.1)

project("solus_llama" C CXX)

# Keep __FILE__ and debug paths independent of the CI/F-Droid checkout location.
get_filename_component(SOLUS_SOURCE_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../.." ABSOLUTE)
add_compile_options("-ffile-prefix-map=${SOLUS_SOURCE_ROOT}=/solus")
add_compile_options("-ffile-prefix-map=${CMAKE_BINARY_DIR}=/solus/native-build"
                    "-fdebug-compilation-dir=/solus")

# Require 64-bit architecture - drop armeabi-v7a support
if(ANDROID_ABI STREQUAL "armeabi-v7a" OR ANDROID_ABI STREQUAL "armeabi")
    message(FATAL_ERROR "armeabi-v7a (32-bit ARM) is not supported in Solus. On-device LLM inference strictly requires 64-bit architectures (arm64-v8a or x86_64).")
endif()

# Four native compile jobs, with linking serialized to bound peak memory.
set_property(GLOBAL PROPERTY JOB_POOLS compile_pool=4 link_pool=1)
set(CMAKE_JOB_POOL_COMPILE compile_pool)
set(CMAKE_JOB_POOL_LINK link_pool)

# Set C and C++ standards
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)

# Upstream llama.cpp pin definition
set(SOLUS_LLAMA_UPSTREAM_COMMIT "5cdadfc326163ed1fa66cf609fb1761f7928900c")
add_compile_definitions(LLAMA_UPSTREAM_REVISION="${SOLUS_LLAMA_UPSTREAM_COMMIT}")
# The vendored library's identity must not depend on Solus's clone depth.
set(LLAMA_BUILD_NUMBER 0)
set(LLAMA_BUILD_COMMIT "${SOLUS_LLAMA_UPSTREAM_COMMIT}")

# Enable position-independent code globally for static libraries linked into the JNI shared library
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

# Configure llama.cpp / ggml options before adding subdirectory
set(LLAMA_BUILD_COMMON ON CACHE BOOL "Build common utils library" FORCE)
set(LLAMA_BUILD_MTMD ON CACHE BOOL "Build tools/mtmd library standalone" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "Build tests" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "Build tools" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "Build examples" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "Build server example" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "Build unified binary" FORCE)
set(LLAMA_BUILD_UI OFF CACHE BOOL "Build embedded Web UI" FORCE)
set(LLAMA_USE_PREBUILT_UI OFF CACHE BOOL "Use prebuilt UI" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "Use OpenSSL" FORCE)
set(LLAMA_SUBPROCESS OFF CACHE BOOL "Use subprocess" FORCE)
set(MTMD_VIDEO OFF CACHE BOOL "Enable video support in mtmd" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "Use OpenMP" FORCE)
set(GGML_VULKAN ON CACHE BOOL "Use Vulkan" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "Disable host-probed flags during cross-compilation" FORCE)

# Accelerator & CPU optimization options
option(SOLUS_ENABLE_QNN_NPU "Enable Qualcomm Hexagon/QNN NPU backend in llama.cpp when Hexagon SDK is configured" OFF)
option(SOLUS_SD_ENABLE_VULKAN "Enable Vulkan backend in stable-diffusion.cpp (CPU is default for stability)" OFF)
option(SOLUS_ENABLE_ARM_CPU_ALL_VARIANTS "Build ARMv8/v9 CPU backend variants with runtime hardware feature dispatch" ON)
set(SOLUS_ARM_MINIMAL_CPU_VARIANTS OFF CACHE BOOL "Build all Android ARM64 variants (armv8.0 through armv9.2 i8mm/SVE/SVE2/SME) for full speed across modern SoCs" FORCE)
set(SOLUS_KLEIDIAI_SOURCE_DIR "" CACHE PATH "Optional offline KleidiAI source path to avoid network fetches")

if (ANDROID_ABI STREQUAL "arm64-v8a")
    if (SOLUS_ENABLE_ARM_CPU_ALL_VARIANTS)
        # Dynamic backend loading ships baseline armv8.0_1 through armv8.6_1 (+i8mm) and
        # armv9.0/9.2 (+SVE2/+SME) selected at runtime via getauxval(AT_HWCAP) so older
        # arm64-v8a phones never hit SIGILL while modern SoCs get full i8mm/SVE2/SME speed.
        set(GGML_CPU_ARM_ARCH "" CACHE STRING "Disabled when GGML_CPU_ALL_VARIANTS is ON" FORCE)
        set(BUILD_SHARED_LIBS ON CACHE BOOL "Build shared libs for dynamic ggml backends" FORCE)
        set(GGML_BACKEND_DL ON CACHE BOOL "Enable dynamic backend loading for CPU feature dispatch" FORCE)
        set(GGML_CPU_ALL_VARIANTS ON CACHE BOOL "Build ARMv8 CPU feature variants" FORCE)
    else()
        set(GGML_BACKEND_DL OFF CACHE BOOL "Disable dynamic backend loading" FORCE)
        set(GGML_CPU_ALL_VARIANTS OFF CACHE BOOL "Disable multi-variant CPU backends" FORCE)
        set(BUILD_SHARED_LIBS OFF CACHE BOOL "Build static llama libs" FORCE)
        if (NOT GGML_CPU_ARM_ARCH OR GGML_CPU_ARM_ARCH MATCHES "armv8\\.2-a")
            set(GGML_CPU_ARM_ARCH "armv8-a" CACHE STRING "Baseline ARMv8-A architecture" FORCE)
        endif()
    endif()
elseif (NOT DEFINED BUILD_SHARED_LIBS)
    set(BUILD_SHARED_LIBS OFF CACHE BOOL "Build static llama libs" FORCE)
endif()

if (SOLUS_KLEIDIAI_SOURCE_DIR AND EXISTS "${SOLUS_KLEIDIAI_SOURCE_DIR}/CMakeLists.txt")
    set(FETCHCONTENT_SOURCE_DIR_KLEIDIAI "${SOLUS_KLEIDIAI_SOURCE_DIR}" CACHE PATH "Local KleidiAI source" FORCE)
    set(GGML_CPU_KLEIDIAI ON CACHE BOOL "Use offline KleidiAI ARM kernels" FORCE)
endif()

if (SOLUS_ENABLE_QNN_NPU AND DEFINED HEXAGON_SDK_ROOT AND EXISTS "${HEXAGON_SDK_ROOT}/build/cmake/hexagon_fun.cmake")
    message(STATUS "Solus: enabling GGML_HEXAGON using HEXAGON_SDK_ROOT=${HEXAGON_SDK_ROOT}")
    set(GGML_HEXAGON ON CACHE BOOL "Enable Qualcomm Hexagon HTP backend" FORCE)
    add_compile_definitions(SOLUS_HAS_GGML_HEXAGON=1)
else()
    set(GGML_HEXAGON OFF CACHE BOOL "Disable Qualcomm Hexagon HTP backend" FORCE)
    add_compile_definitions(SOLUS_HAS_GGML_HEXAGON=0)
endif()

# Vulkan host shader generator toolchain and dependencies
set(SPIRV-Headers_DIR "${CMAKE_CURRENT_SOURCE_DIR}/spirv-headers/cmake" CACHE PATH "SPIRV-Headers config directory" FORCE)
list(APPEND CMAKE_PREFIX_PATH "${CMAKE_CURRENT_SOURCE_DIR}/spirv-headers")

if (CMAKE_HOST_SYSTEM_NAME STREQUAL "Windows")
    set(GGML_VULKAN_SHADERS_GEN_TOOLCHAIN "${CMAKE_CURRENT_SOURCE_DIR}/cmake/windows-host-toolchain.cmake" CACHE FILEPATH "Host toolchain for shader gen" FORCE)
endif()

if (NOT Vulkan_GLSLC_EXECUTABLE)
    if (DEFINED ANDROID_NDK)
        if (CMAKE_HOST_SYSTEM_NAME STREQUAL "Windows" AND EXISTS "${ANDROID_NDK}/shader-tools/windows-x86_64/glslc.exe")
            set(Vulkan_GLSLC_EXECUTABLE "${ANDROID_NDK}/shader-tools/windows-x86_64/glslc.exe" CACHE FILEPATH "NDK glslc executable" FORCE)
        elseif (CMAKE_HOST_SYSTEM_NAME STREQUAL "Linux" AND EXISTS "${ANDROID_NDK}/shader-tools/linux-x86_64/glslc")
            set(Vulkan_GLSLC_EXECUTABLE "${ANDROID_NDK}/shader-tools/linux-x86_64/glslc" CACHE FILEPATH "NDK glslc executable" FORCE)
        elseif (CMAKE_HOST_SYSTEM_NAME STREQUAL "Darwin" AND EXISTS "${ANDROID_NDK}/shader-tools/darwin-x86_64/glslc")
            set(Vulkan_GLSLC_EXECUTABLE "${ANDROID_NDK}/shader-tools/darwin-x86_64/glslc" CACHE FILEPATH "NDK glslc executable" FORCE)
        endif()
    endif()
    if (NOT Vulkan_GLSLC_EXECUTABLE)
        find_program(HOST_GLSLC_EXE glslc)
        if (HOST_GLSLC_EXE)
            set(Vulkan_GLSLC_EXECUTABLE "${HOST_GLSLC_EXE}" CACHE FILEPATH "Host glslc executable" FORCE)
        endif()
    endif()
endif()

find_library(ANDROID_VULKAN_LIB vulkan)
if (ANDROID_VULKAN_LIB AND NOT Vulkan_LIBRARY)
    set(Vulkan_LIBRARY "${ANDROID_VULKAN_LIB}" CACHE FILEPATH "Vulkan library" FORCE)
endif()

set(Vulkan_INCLUDE_DIR "${CMAKE_CURRENT_SOURCE_DIR}/vulkan-headers/include" CACHE PATH "Vulkan include directory" FORCE)
set(Vulkan_INCLUDE_DIRS "${CMAKE_CURRENT_SOURCE_DIR}/vulkan-headers/include" CACHE PATH "Vulkan include directory" FORCE)
include_directories(SYSTEM "${CMAKE_CURRENT_SOURCE_DIR}/vulkan-headers/include")
include_directories(SYSTEM "${CMAKE_CURRENT_SOURCE_DIR}/spirv-headers/include")

# Add optimizations and section dead-stripping for Release / RelWithDebInfo.
# Default to -DNDEBUG in RelWithDebInfo so debug APKs do not run GGML/LLAMA assertions inside hot tensor loops;
# pass -DSOLUS_ENABLE_NATIVE_ASSERTS=ON when debugging native invariants.
option(SOLUS_ENABLE_NATIVE_ASSERTS "Enable C/C++ assertions in RelWithDebInfo native builds" OFF)
add_compile_options(
    $<$<OR:$<CONFIG:Release>,$<CONFIG:RelWithDebInfo>>:-O3>
    $<$<CONFIG:Release>:-DNDEBUG>
    $<$<AND:$<CONFIG:RelWithDebInfo>,$<NOT:$<BOOL:${SOLUS_ENABLE_NATIVE_ASSERTS}>>>:-DNDEBUG>
    $<$<AND:$<CONFIG:RelWithDebInfo>,$<BOOL:${SOLUS_ENABLE_NATIVE_ASSERTS}>>:-UNDEBUG>
    $<$<OR:$<CONFIG:Release>,$<CONFIG:RelWithDebInfo>>:-ffunction-sections>
    $<$<OR:$<CONFIG:Release>,$<CONFIG:RelWithDebInfo>>:-fdata-sections>
)
add_link_options($<$<OR:$<CONFIG:Release>,$<CONFIG:RelWithDebInfo>>:-Wl,--gc-sections>)

# Interprocedural Optimization (LTO) for Release and RelWithDebInfo configurations
if(CMAKE_BUILD_TYPE STREQUAL "Release" OR CMAKE_BUILD_TYPE STREQUAL "RelWithDebInfo")
    list(INSERT CMAKE_MODULE_PATH 0 "${CMAKE_CURRENT_SOURCE_DIR}/cmake")
    set(CMAKE_C_COMPILE_OPTIONS_IPO "-flto=thin")
    set(CMAKE_CXX_COMPILE_OPTIONS_IPO "-flto=thin")
    set(CMAKE_C_LINK_OPTIONS_IPO "-flto=thin;-fuse-ld=lld;-Wl,--lto-O3")
    set(CMAKE_CXX_LINK_OPTIONS_IPO "-flto=thin;-fuse-ld=lld;-Wl,--lto-O3")
    set(CMAKE_C_LINK_OPTIONS_IPO "-flto=thin;-fuse-ld=lld;-Wl,--lto-O3" CACHE STRING "" FORCE)
    set(CMAKE_CXX_LINK_OPTIONS_IPO "-flto=thin;-fuse-ld=lld;-Wl,--lto-O3" CACHE STRING "" FORCE)

    include(CheckIPOSupported)
    check_ipo_supported(RESULT ipo_supported LANGUAGES C CXX)
    if(ipo_supported)
        set(CMAKE_INTERPROCEDURAL_OPTIMIZATION ON)
        set(CMAKE_C_COMPILE_OPTIONS_IPO "-flto=thin")
        set(CMAKE_CXX_COMPILE_OPTIONS_IPO "-flto=thin")
        set(CMAKE_C_LINK_OPTIONS_IPO "-flto=thin;-fuse-ld=lld;-Wl,--lto-O3")
        set(CMAKE_CXX_LINK_OPTIONS_IPO "-flto=thin;-fuse-ld=lld;-Wl,--lto-O3")
        set(CMAKE_C_LINK_OPTIONS_IPO "-flto=thin;-fuse-ld=lld;-Wl,--lto-O3" CACHE STRING "" FORCE)
        set(CMAKE_CXX_LINK_OPTIONS_IPO "-flto=thin;-fuse-ld=lld;-Wl,--lto-O3" CACHE STRING "" FORCE)
        set(GGML_LTO ON CACHE BOOL "Enable LTO in ggml" FORCE)
    else()
        message(FATAL_ERROR "Interprocedural Optimization (IPO/LTO) is not supported by the toolchain for C/CXX in ${CMAKE_BUILD_TYPE} configuration.")
    endif()
endif()

# Ensure 16 KB page-size alignment and lld linker for Android 15+ devices
add_link_options("-Wl,-z,max-page-size=16384" "-fuse-ld=lld")

add_subdirectory(llama.cpp)

add_library(
    solus_llama
    SHARED
    llama-jni.cpp
    llama-multimodal.cpp
)

target_link_options(
    solus_llama
    PRIVATE
    "-Wl,--version-script,${CMAKE_CURRENT_SOURCE_DIR}/solus-llama.map"
    "-Wl,--no-undefined-version"
    "-Wl,--gc-sections"
    "-Wl,--icf=safe"
)

set_target_properties(
    solus_llama
    PROPERTIES
    LINK_DEPENDS "${CMAKE_CURRENT_SOURCE_DIR}/solus-llama.map"
)

find_library(
    vulkan-lib
    vulkan
)

target_include_directories(
    solus_llama
    PRIVATE
    llama.cpp/include
    llama.cpp/src
    llama.cpp/common
    llama.cpp/tools/mtmd
    llama.cpp/ggml/include
    llama.cpp/ggml/src
    llama.cpp/ggml/src/ggml-vulkan
    vulkan-headers/include
    spirv-headers/include
)

find_library(
    log-lib
    log
)

find_library(
    android-lib
    android
)

target_link_libraries(
    solus_llama
    PRIVATE
    llama
    llama-common
    mtmd
    ggml
    ${log-lib}
    ${vulkan-lib}
    ${android-lib}
)

# Isolated stable-diffusion.cpp native shared library (libsolus_sd.so).
# Built in a separate ExternalProject so its bundled ggml targets and symbols cannot
# collide with llama.cpp's ggml targets, and all non-JNI symbols remain hidden.
include(ExternalProject)
set(SOLUS_SD_OUT_DIR "${CMAKE_CURRENT_BINARY_DIR}/sd_external_libs")
set(SOLUS_SD_STATIC_LIB "${SOLUS_SD_OUT_DIR}/libstable-diffusion.a")
set(SOLUS_SD_GGML_LIB "${SOLUS_SD_OUT_DIR}/libggml.a")
set(SOLUS_SD_GGML_BASE_LIB "${SOLUS_SD_OUT_DIR}/libggml-base.a")
set(SOLUS_SD_GGML_CPU_LIB "${SOLUS_SD_OUT_DIR}/libggml-cpu.a")
set(SOLUS_SD_THIRDPARTY_LIB "${SOLUS_SD_OUT_DIR}/libsolus_sd_thirdparty.a")
set(SOLUS_SD_BYPRODUCTS
    "${SOLUS_SD_STATIC_LIB}"
    "${SOLUS_SD_GGML_LIB}"
    "${SOLUS_SD_GGML_BASE_LIB}"
    "${SOLUS_SD_GGML_CPU_LIB}"
    "${SOLUS_SD_THIRDPARTY_LIB}"
)
set(SOLUS_SD_EXTRA_LIBS)
if(SOLUS_SD_ENABLE_VULKAN)
    set(SOLUS_SD_GGML_VULKAN_LIB "${SOLUS_SD_OUT_DIR}/libggml-vulkan.a")
    list(APPEND SOLUS_SD_BYPRODUCTS "${SOLUS_SD_GGML_VULKAN_LIB}")
    list(APPEND SOLUS_SD_EXTRA_LIBS "${SOLUS_SD_GGML_VULKAN_LIB}")
    if(vulkan-lib)
        list(APPEND SOLUS_SD_EXTRA_LIBS "${vulkan-lib}")
    endif()
endif()

set(SOLUS_SD_CMAKE_ARGS
    "-DCMAKE_BUILD_TYPE=Release"
    "-DCMAKE_TOOLCHAIN_FILE=${CMAKE_TOOLCHAIN_FILE}"
    "-DCMAKE_MAKE_PROGRAM=${CMAKE_MAKE_PROGRAM}"
    "-DANDROID_ABI=${ANDROID_ABI}"
    "-DANDROID_PLATFORM=${ANDROID_PLATFORM}"
    "-DANDROID_NDK=${ANDROID_NDK}"
    "-DANDROID_LD=${ANDROID_LD}"
    "-DSD_CPP_SOURCE_DIR=${CMAKE_CURRENT_SOURCE_DIR}/third_party/stable-diffusion.cpp"
    "-DSOLUS_SD_OUT_DIR=${SOLUS_SD_OUT_DIR}"
    "-DSOLUS_SD_ENABLE_VULKAN=${SOLUS_SD_ENABLE_VULKAN}"
)
if(DEFINED ANDROID_STL)
    list(APPEND SOLUS_SD_CMAKE_ARGS "-DANDROID_STL=${ANDROID_STL}")
endif()

ExternalProject_Add(
    solus_sd_external
    SOURCE_DIR "${CMAKE_CURRENT_SOURCE_DIR}/sd_external"
    BINARY_DIR "${CMAKE_CURRENT_BINARY_DIR}/sd_external_build"
    BUILD_ALWAYS OFF
    INSTALL_COMMAND ""
    CMAKE_ARGS ${SOLUS_SD_CMAKE_ARGS}
    BUILD_BYPRODUCTS ${SOLUS_SD_BYPRODUCTS}
)

add_library(solus_sd SHARED sd_jni.cpp)
add_dependencies(solus_sd solus_sd_external)

set_target_properties(
    solus_sd
    PROPERTIES
    INTERPROCEDURAL_OPTIMIZATION OFF
    CXX_VISIBILITY_PRESET hidden
    C_VISIBILITY_PRESET hidden
    VISIBILITY_INLINES_HIDDEN ON
    LINK_DEPENDS "${CMAKE_CURRENT_SOURCE_DIR}/solus-sd.map"
)

target_include_directories(
    solus_sd
    PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}/third_party/stable-diffusion.cpp/include"
)

target_compile_options(
    solus_sd
    PRIVATE
    -O3
    -DNDEBUG
    -ffunction-sections
    -fdata-sections
    -fvisibility=hidden
    $<$<COMPILE_LANGUAGE:CXX>:-fvisibility-inlines-hidden>
)

target_link_options(
    solus_sd
    PRIVATE
    "-Wl,--exclude-libs,ALL"
    "-Wl,--version-script,${CMAKE_CURRENT_SOURCE_DIR}/solus-sd.map"
    "-Wl,--no-undefined-version"
    "-Wl,--gc-sections"
    "-Wl,-z,max-page-size=16384"
)

target_link_libraries(
    solus_sd
    PRIVATE
    "${SOLUS_SD_STATIC_LIB}"
    "${SOLUS_SD_GGML_LIB}"
    "${SOLUS_SD_GGML_CPU_LIB}"
    "${SOLUS_SD_GGML_BASE_LIB}"
    "${SOLUS_SD_THIRDPARTY_LIB}"
    ${SOLUS_SD_EXTRA_LIBS}
    ${log-lib}
    ${android-lib}
)

# Native test harness executable for deterministic C++ verification (opt-in)
option(SOLUS_BUILD_TEST_RUNNER "Build native verification test runner" OFF)
if(SOLUS_BUILD_TEST_RUNNER)
    add_executable(
        llama_native_test_runner
        llama-native-test-runner.cpp
    )

    target_include_directories(
        llama_native_test_runner
        PRIVATE
        llama.cpp/include
        llama.cpp/src
        llama.cpp/common
        llama.cpp/tools/mtmd
        llama.cpp/ggml/include
        llama.cpp/ggml/src
    )

    target_link_libraries(
        llama_native_test_runner
        PRIVATE
        llama
        llama-common
        mtmd
        ggml
        ${log-lib}
        ${vulkan-lib}
    )
endif()

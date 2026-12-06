cmake_minimum_required(VERSION 3.22.1)

project("solus_sd_external" C CXX ASM)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

if(NOT DEFINED SD_CPP_SOURCE_DIR)
    message(FATAL_ERROR "SD_CPP_SOURCE_DIR must be provided")
endif()
if(NOT DEFINED SOLUS_SD_OUT_DIR)
    message(FATAL_ERROR "SOLUS_SD_OUT_DIR must be provided")
endif()

option(SOLUS_SD_ENABLE_VULKAN "Enable Vulkan backend in stable-diffusion.cpp" OFF)

# Force isolated static build options for stable-diffusion.cpp and its bundled ggml.
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(SD_BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(SD_BUILD_SHARED_GGML_LIB OFF CACHE BOOL "" FORCE)
set(SD_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(SD_OPENSSL OFF CACHE BOOL "" FORCE)
set(SD_WEBP OFF CACHE BOOL "" FORCE)
set(SD_WEBM OFF CACHE BOOL "" FORCE)
set(SD_BUILD_PCH OFF CACHE BOOL "" FORCE)
set(SD_CUDA OFF CACHE BOOL "" FORCE)
set(SD_HIPBLAS OFF CACHE BOOL "" FORCE)
set(SD_METAL OFF CACHE BOOL "" FORCE)
set(SD_OPENCL OFF CACHE BOOL "" FORCE)
set(SD_SYCL OFF CACHE BOOL "" FORCE)
set(SD_MUSA OFF CACHE BOOL "" FORCE)
set(SD_VULKAN ${SOLUS_SD_ENABLE_VULKAN} CACHE BOOL "" FORCE)

set(GGML_STATIC OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
set(GGML_CPU_ALL_VARIANTS OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_VULKAN ${SOLUS_SD_ENABLE_VULKAN} CACHE BOOL "" FORCE)
set(GGML_CCACHE OFF CACHE BOOL "" FORCE)
set(GGML_LTO OFF CACHE BOOL "" FORCE)

if(ANDROID_ABI STREQUAL "arm64-v8a")
    # ARM NEON + dotprod optimizations for quantization kernels on 64-bit Android SoCs.
    set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod" CACHE STRING "" FORCE)
endif()

# Keep Release optimization and hide all symbols so internal ggml symbols stay local.
add_compile_options(
    -O3
    -DNDEBUG
    -ffunction-sections
    -fdata-sections
    -fvisibility=hidden
    $<$<COMPILE_LANGUAGE:CXX>:-fvisibility-inlines-hidden>
)

add_subdirectory("${SD_CPP_SOURCE_DIR}" sd_upstream EXCLUDE_FROM_ALL)

# Archive OBJECT libraries from thirdparty/ into a real static archive so the parent
# CMake build can link every archive cleanly into libsolus_sd.so without symbol collisions.
add_library(solus_sd_thirdparty STATIC
    $<TARGET_OBJECTS:onig>
    $<TARGET_OBJECTS:sd-utf8proc>
)

file(MAKE_DIRECTORY "${SOLUS_SD_OUT_DIR}")

set(_sd_export_targets stable-diffusion ggml ggml-base ggml-cpu solus_sd_thirdparty)
if(SOLUS_SD_ENABLE_VULKAN AND TARGET ggml-vulkan)
    list(APPEND _sd_export_targets ggml-vulkan)
endif()

add_custom_target(solus_sd_export_libs ALL
    DEPENDS ${_sd_export_targets}
    COMMAND ${CMAKE_COMMAND} -E copy_if_different
        $<TARGET_FILE:stable-diffusion>
        $<TARGET_FILE:ggml>
        $<TARGET_FILE:ggml-base>
        $<TARGET_FILE:ggml-cpu>
        $<TARGET_FILE:solus_sd_thirdparty>
        "${SOLUS_SD_OUT_DIR}/"
    COMMENT "Copying isolated static stable-diffusion.cpp and ggml archives to ${SOLUS_SD_OUT_DIR}"
)

if(SOLUS_SD_ENABLE_VULKAN AND TARGET ggml-vulkan)
    add_custom_command(TARGET solus_sd_export_libs POST_BUILD
        COMMAND ${CMAKE_COMMAND} -E copy_if_different
            $<TARGET_FILE:ggml-vulkan>
            "${SOLUS_SD_OUT_DIR}/"
    )
endif()

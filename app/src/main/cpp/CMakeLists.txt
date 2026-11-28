cmake_minimum_required(VERSION 3.22.1)

project(hypercam-native LANGUAGES CXX)

# Collect all .cpp sources
file(GLOB HYPERCAM_SOURCES "${CMAKE_CURRENT_SOURCE_DIR}/*.cpp")

add_library(hypercam-native SHARED ${HYPERCAM_SOURCES})

# ---- C++17 standard ----
set_target_properties(hypercam-native PROPERTIES
    CXX_STANDARD 17
    CXX_STANDARD_REQUIRED ON
    CXX_EXTENSIONS OFF
)

# ---- Find required Android NDK libraries ----
find_library(LOG_LIB      log)
find_library(JNIGFX_LIB   jnigraphics)
find_library(ANDROID_LIB  android)
find_library(EGL_LIB      EGL)
find_library(GLES_LIB     GLESv3)
find_library(Z_LIB        z)
find_library(M_LIB        m)

target_link_libraries(hypercam-native
    ${LOG_LIB}
    ${JNIGFX_LIB}
    ${ANDROID_LIB}
    ${EGL_LIB}
    ${GLES_LIB}
    ${Z_LIB}
    ${M_LIB}
)

# ---- Compile definitions ----
target_compile_definitions(hypercam-native PRIVATE ANDROID)

# ---- Optimization flags for release builds ----
target_compile_options(hypercam-native PRIVATE
    $<$<CONFIG:Release>:-O3 -ffast-math -funroll-loops -fvectorize -DNDEBUG>
    $<$<CONFIG:Debug>:-O2 -g>
)

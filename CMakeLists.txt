cmake_minimum_required(VERSION 3.22)
project(UNative VERSION 0.1.0 LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

option(UNATIVE_BUILD_CLI "Build the unative-cli diagnostic and static lifter tool" ON)
option(UNATIVE_BUILD_TESTS "Build automated C++20 core tests" ON)
option(UNATIVE_ENABLE_VULKAN "Enable Vulkan 1.3 GX2 rendering backend" OFF)

if(ANDROID)
    set(UNATIVE_BUILD_CLI OFF)
    set(UNATIVE_BUILD_TESTS OFF)
    set(UNATIVE_ENABLE_VULKAN ON)
endif()

include(FetchContent)

if(POLICY CMP0169)
    cmake_policy(SET CMP0169 OLD)
endif()

# 1. zlib (zlib license) - required for SHF_RPL_ZLIB section decompression in Wii U RPX/RPL binaries
FetchContent_Declare(
    zlib
    GIT_REPOSITORY https://github.com/madler/zlib.git
    GIT_TAG v1.3.1
    GIT_SHALLOW TRUE
)

# 2. zstd (BSD-3-Clause) - required for .wua (ZArchive) block decompression
set(ZSTD_BUILD_PROGRAMS OFF CACHE BOOL "" FORCE)
set(ZSTD_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(ZSTD_BUILD_SHARED OFF CACHE BOOL "" FORCE)
set(ZSTD_BUILD_STATIC ON CACHE BOOL "" FORCE)
set(ZSTD_BUILD_CONTRIB OFF CACHE BOOL "" FORCE)
FetchContent_Declare(
    zstd
    GIT_REPOSITORY https://github.com/facebook/zstd.git
    GIT_TAG v1.5.7
    GIT_SHALLOW TRUE
    SOURCE_SUBDIR build/cmake
)

# 3. Exzap/ZArchive (MIT-0) - official open-source .wua (Wii U Archive) reader & writer
FetchContent_Declare(
    zarchive
    GIT_REPOSITORY https://github.com/Exzap/ZArchive.git
    GIT_TAG 965b66c8d67b6b7e30fd63b3b75aa91a99ff303b
)

FetchContent_MakeAvailable(zstd)

# Build zlib as a clean static library (avoids unnecessary DLL/windres issues on Windows/NDK)
FetchContent_GetProperties(zlib)
if(NOT zlib_POPULATED)
    FetchContent_Populate(zlib)
endif()
if(NOT EXISTS "${zlib_SOURCE_DIR}/zconf.h" AND EXISTS "${zlib_SOURCE_DIR}/zconf.h.included")
    configure_file("${zlib_SOURCE_DIR}/zconf.h.included" "${CMAKE_BINARY_DIR}/unative_zlib_inc/zconf.h" COPYONLY)
elseif(EXISTS "${zlib_SOURCE_DIR}/zconf.h")
    configure_file("${zlib_SOURCE_DIR}/zconf.h" "${CMAKE_BINARY_DIR}/unative_zlib_inc/zconf.h" COPYONLY)
endif()
add_library(unative_zlib STATIC
    ${zlib_SOURCE_DIR}/adler32.c
    ${zlib_SOURCE_DIR}/compress.c
    ${zlib_SOURCE_DIR}/crc32.c
    ${zlib_SOURCE_DIR}/deflate.c
    ${zlib_SOURCE_DIR}/infback.c
    ${zlib_SOURCE_DIR}/inffast.c
    ${zlib_SOURCE_DIR}/inflate.c
    ${zlib_SOURCE_DIR}/inftrees.c
    ${zlib_SOURCE_DIR}/trees.c
    ${zlib_SOURCE_DIR}/uncompr.c
    ${zlib_SOURCE_DIR}/zutil.c
)
target_include_directories(unative_zlib PUBLIC
    ${CMAKE_BINARY_DIR}/unative_zlib_inc
    ${zlib_SOURCE_DIR}
)

# Build ZArchive as a clean static library linked against our fetched zstd
FetchContent_GetProperties(zarchive)
if(NOT zarchive_POPULATED)
    FetchContent_Populate(zarchive)
endif()

add_library(unative_zarchive STATIC
    ${zarchive_SOURCE_DIR}/src/zarchivereader.cpp
    ${zarchive_SOURCE_DIR}/src/zarchivewriter.cpp
    ${zarchive_SOURCE_DIR}/src/sha_256.c
)
target_include_directories(unative_zarchive SYSTEM PUBLIC
    ${zarchive_SOURCE_DIR}/include
)
target_link_libraries(unative_zarchive PUBLIC libzstd_static)
set_target_properties(unative_zarchive PROPERTIES CXX_STANDARD 20)

# 4. bylaws/libadrenotools (BSD-2-Clause) - rootless custom Adreno/Turnip .zip Vulkan driver & BCn patching on Android ARM64
if(ANDROID AND CMAKE_ANDROID_ARCH_ABI STREQUAL "arm64-v8a")
    FetchContent_Declare(
        adrenotools
        GIT_REPOSITORY https://github.com/bylaws/libadrenotools.git
        GIT_TAG 8fae8ce254dfc1344527e05301e43f37dea2df80
        GIT_SUBMODULES_RECURSE TRUE
    )
    FetchContent_MakeAvailable(adrenotools)
endif()

add_subdirectory(core)

if(UNATIVE_BUILD_CLI)
    add_subdirectory(tools/unative-cli)
endif()

if(UNATIVE_BUILD_TESTS)
    enable_testing()
    add_subdirectory(tests)
endif()

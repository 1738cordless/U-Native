cmake_minimum_required(VERSION 3.22)
project(unative_android LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Pull in the shared U Native C++20 core (WUA, RPX, PowerPC AOT, Cafe OS HLE, GX2 Vulkan)
set(UNATIVE_BUILD_CLI OFF CACHE BOOL "" FORCE)
set(UNATIVE_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(UNATIVE_ENABLE_VULKAN ON CACHE BOOL "" FORCE)

add_subdirectory(${CMAKE_CURRENT_SOURCE_DIR}/../../../../.. ${CMAKE_CURRENT_BINARY_DIR}/unative_root)

add_library(unative_jni SHARED
    unative_jni.cpp
)

target_link_libraries(unative_jni PRIVATE
    unative_core
    android
    log
    vulkan
    aaudio
)

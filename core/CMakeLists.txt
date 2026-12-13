add_library(unative_core STATIC
    src/common/logger.cpp
    src/common/tga.cpp
    src/audio/audio_backend.cpp
    src/wua/wua_archive.cpp
    src/rpx/rpx_loader.cpp
    src/ppc/ppc_decoder.cpp
    src/ppc/ppc_cfg.cpp
    src/ppc/ppc_lifter_cpp.cpp
    src/ppc/ppc_aot_engine.cpp
    src/cafe/memory.cpp
    src/cafe/cafe_os.cpp
    src/cafe/runtime.cpp
    src/gx2/gx2_state.cpp
    src/gx2/latte_spirv.cpp
    src/gx2/vulkan_backend.cpp
)

target_include_directories(unative_core PUBLIC
    ${CMAKE_CURRENT_SOURCE_DIR}/include
)

target_link_libraries(unative_core PUBLIC
    unative_zarchive
    unative_zlib
)

if(UNATIVE_ENABLE_VULKAN)
    target_compile_definitions(unative_core PUBLIC UNATIVE_ENABLE_VULKAN=1)
    if(ANDROID)
        target_link_libraries(unative_core PUBLIC vulkan android log aaudio)
        if(TARGET adrenotools)
            target_link_libraries(unative_core PUBLIC adrenotools)
            target_compile_definitions(unative_core PUBLIC UNATIVE_HAS_ADRENOTOOLS=1)
        endif()
    endif()
endif()

if(MSVC)
    target_compile_options(unative_core PRIVATE /W4)
else()
    target_compile_options(unative_core PRIVATE -Wall -Wextra)
endif()

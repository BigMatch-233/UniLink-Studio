cmake_minimum_required(VERSION 3.5.0)
project(unilink_companion_audio)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(NATIVERENDER_ROOT_PATH ${CMAKE_CURRENT_SOURCE_DIR})
include_directories(${NATIVERENDER_ROOT_PATH})

if(DEFINED ENV{DEVECO_SDK_HOME})
    include_directories($ENV{DEVECO_SDK_HOME}/default/openharmony/native/sysroot/usr/include)
endif()

add_library(entry SHARED
    unilink_audio_engine.cpp
    napi_bridge.cpp
)

target_link_libraries(entry PUBLIC
    libace_napi.z.so
    libnative_avscreen_capture.so
    libnative_buffer.so
    libnative_media_core.so
    libnative_media_codecbase.so
)

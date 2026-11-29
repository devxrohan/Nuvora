cmake_minimum_required(VERSION 3.22.1)
project(nuvora_quickjs C CXX)

set(UPSTREAM ${CMAKE_CURRENT_SOURCE_DIR}/../../../cxx)
set(QUICKJS ${UPSTREAM}/quickjs)
add_library(nuvora_quickjs SHARED
    quickjs_bridge.cpp
    ${QUICKJS}/quickjs.c
    ${QUICKJS}/dtoa.c
    ${QUICKJS}/libregexp.c
    ${QUICKJS}/libunicode.c)
target_include_directories(nuvora_quickjs PRIVATE ${QUICKJS})
target_compile_definitions(nuvora_quickjs PRIVATE CONFIG_VERSION="2020-11-08" QUICKJS)
target_link_options(nuvora_quickjs PRIVATE "-Wl,-z,max-page-size=16384")
target_compile_features(nuvora_quickjs PRIVATE cxx_std_17)
target_link_libraries(nuvora_quickjs PRIVATE m)

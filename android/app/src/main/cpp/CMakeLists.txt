cmake_minimum_required(VERSION 3.22.1)
project(paperbutterfly_openui LANGUAGES CXX)

add_library(jsc SHARED IMPORTED)
set_target_properties(jsc PROPERTIES
    IMPORTED_LOCATION "${JSC_DIR}/jni/${ANDROID_ABI}/libjsc.so"
    INTERFACE_INCLUDE_DIRECTORIES "${JSC_DIR}/include"
)
add_library(paperbutterfly_openui SHARED jsc.cpp)
target_link_libraries(paperbutterfly_openui PRIVATE jsc)

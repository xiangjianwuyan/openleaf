cmake_minimum_required(VERSION 3.22.1)
project(appmodules LANGUAGES CXX)

find_package(ReactAndroid REQUIRED CONFIG)
find_package(fbjni REQUIRED CONFIG)

add_library(appmodules SHARED OnLoad.cpp)
target_compile_features(appmodules PRIVATE cxx_std_20)
target_compile_definitions(appmodules PRIVATE FOLLY_NO_CONFIG=1 RN_SERIALIZABLE_STATE HERMES_V1_ENABLED=1)
target_link_libraries(appmodules PRIVATE ReactAndroid::reactnative ReactAndroid::jsi fbjni::fbjni)

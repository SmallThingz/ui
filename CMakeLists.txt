cmake_minimum_required(VERSION 3.21)
project(SmallThingzUI LANGUAGES CXX)

if(CMAKE_SOURCE_DIR STREQUAL CMAKE_CURRENT_SOURCE_DIR)
    include(CTest)
    set(SMALLTHINGZ_STANDALONE ON)
endif()

add_subdirectory(qt)
add_subdirectory(native/applications/bettermail)

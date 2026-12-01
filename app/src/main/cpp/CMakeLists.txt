cmake_minimum_required(VERSION 3.22.1)
project(nativeeq LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

include(FetchContent)
set(OBOE_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(OBOE_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
FetchContent_Declare(
    oboe
    GIT_REPOSITORY https://github.com/google/oboe.git
    GIT_TAG 1.8.1
    GIT_SHALLOW TRUE
)
FetchContent_MakeAvailable(oboe)

add_library(nativeeq SHARED nativeeq.cpp)
target_include_directories(nativeeq PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})
target_link_libraries(nativeeq PRIVATE oboe::oboe log android)

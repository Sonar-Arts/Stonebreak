# stonebreak-replay: plays what Testing/record.sh recorded of the Java server on this one (Testing/replay.sh). No test by itself.
find_package(Threads REQUIRED)
add_executable(stonebreak-replay main.cpp recording.cpp ../../src/server/runtime.cpp)
target_include_directories(stonebreak-replay PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/../game)
target_link_libraries(stonebreak-replay PRIVATE stonebreak_game_obj stonebreak_warnings Threads::Threads ${CMAKE_DL_LIBS})
target_compile_options(stonebreak-replay PRIVATE $<IF:$<CXX_COMPILER_ID:MSVC>,/fp:precise,-ffp-contract=off>)

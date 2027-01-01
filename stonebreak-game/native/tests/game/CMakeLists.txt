# libstonebreak's own tests. Java compares it with the Java it replaced (…ParityTest); these need neither.
#
# game_rules, game_world, game_weather, game_containers, game_saves, game_generation, game_terrain_model: what needs no files. game_engine: the engine's library behind sbg_engine, and one file. game_content: every shipped block and item,
# inventories, a reload; data-intensive, so never on CI (Testing/README.md).

find_package(Threads REQUIRED)
# The engine to run with: the SDK's for this machine, or a checkout's build.
find_package(OpenMason CONFIG QUIET COMPONENTS engine PATHS "${STONEBREAK_ENGINE_CENDA_DIR}" NO_DEFAULT_PATH)
set(_sbg_resources "${CMAKE_CURRENT_SOURCE_DIR}/../../../src/main/resources")

function(sbg_test name source)
    add_executable(${name}_test ${source})
    target_link_libraries(${name}_test PRIVATE stonebreak_game_obj stonebreak_warnings Threads::Threads ${CMAKE_DL_LIBS})
    target_compile_options(${name}_test PRIVATE $<IF:$<CXX_COMPILER_ID:MSVC>,/fp:precise,-ffp-contract=off>)
    add_test(NAME ${name} COMMAND ${name}_test ${ARGN})
    set_tests_properties(${name} PROPERTIES TIMEOUT 120)
endfunction()

sbg_test(game_rules rules_test.cpp)
sbg_test(game_world world_test.cpp)
sbg_test(game_weather weather_test.cpp)
sbg_test(game_containers containers_test.cpp)
sbg_test(game_saves saves_test.cpp)
sbg_test(game_generation generation_test.cpp)
sbg_test(game_terrain_model terrain_model_test.cpp)
if(OpenMason_FOUND)
    sbg_test(game_engine engine_test.cpp "$<TARGET_FILE:OpenMason::engine>" "${_sbg_resources}")
    sbg_test(game_content content_test.cpp "$<TARGET_FILE:OpenMason::engine>" "${_sbg_resources}")
    set_tests_properties(game_content PROPERTIES LABELS data)
    sbg_test(game_spawning spawning_test.cpp "$<TARGET_FILE:OpenMason::engine>" "${_sbg_resources}")
else()
    message(STATUS "libstonebreak: ${OpenMason_NOT_FOUND_MESSAGE}, so game_engine and game_content are left out")
endif()

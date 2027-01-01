# libstonebreak: the game in C++ (#477), sbg_*. Headers: include/stonebreak/{game,content,blocks,items,options,world,containers,saves,weather,generation,terrain_model}.h.
#
# It does not link the engine: its host hands over the address of an engine function (engine.cpp says why and how). The engine's headers and
# the C++ helpers over them (mason/host) come from the Cenda SDK like everything else here.

set(_sbg_formats "${CMAKE_CURRENT_SOURCE_DIR}/../../../../stonebreak-formats/src/main/resources/com/stonebreak/format")
# The descriptions of the containers, which Java's formats module has too.
set(_sbg_descriptions "")
foreach(kind IN ITEMS sbo sbe)
    set(_sbg_inc "${CMAKE_CURRENT_BINARY_DIR}/generated/${kind}_format.inc")
    add_custom_command(OUTPUT "${_sbg_inc}"
            COMMAND ${CMAKE_COMMAND} -E make_directory "${CMAKE_CURRENT_BINARY_DIR}/generated"
            COMMAND ${CMAKE_COMMAND} -DIN=${_sbg_formats}/${kind}/${kind}.json -DOUT=${_sbg_inc} -P "${CMAKE_CURRENT_SOURCE_DIR}/../terrain/cmake/EmbedText.cmake"
            DEPENDS "${_sbg_formats}/${kind}/${kind}.json" "${CMAKE_CURRENT_SOURCE_DIR}/../terrain/cmake/EmbedText.cmake" VERBATIM)
    list(APPEND _sbg_descriptions "${_sbg_inc}")
endforeach()

# A folder for each part: the world (#480), and who lives in it (#481).
file(GLOB _sbg_parts CONFIGURE_DEPENDS */*.cpp)

add_library(stonebreak_game_obj OBJECT
        block_state.cpp blocks_abi.cpp content.cpp content_abi.cpp dice.cpp drops.cpp engine.cpp game_abi.cpp gameplay.cpp halves.cpp image.cpp java.cpp java_math.cpp
        inventory.cpp items.cpp items_abi.cpp json.cpp options.cpp options_abi.cpp sbo.cpp shapes.cpp world_rules.cpp
        ${_sbg_parts}
        ${_sbg_descriptions})
target_include_directories(stonebreak_game_obj
        PUBLIC ${CMAKE_CURRENT_SOURCE_DIR}/../../include ${CMAKE_CURRENT_SOURCE_DIR}/..
        PRIVATE ${CMAKE_CURRENT_BINARY_DIR}/generated)
target_include_directories(stonebreak_game_obj SYSTEM
        PUBLIC ${STONEBREAK_ENGINE_CENDA_DIR}/native/kernels/include ${STONEBREAK_ENGINE_CENDA_DIR}/native/host/include)
target_link_libraries(stonebreak_game_obj PRIVATE stonebreak_warnings)
target_compile_definitions(stonebreak_game_obj PUBLIC STONEBREAK_GAME_BUILD)
set_target_properties(stonebreak_game_obj PROPERTIES
        POSITION_INDEPENDENT_CODE ON CXX_VISIBILITY_PRESET hidden VISIBILITY_INLINES_HIDDEN ON)
# Values are compared with Java's to the last bit.
target_compile_options(stonebreak_game_obj PRIVATE $<IF:$<CXX_COMPILER_ID:MSVC>,/fp:precise,-ffp-contract=off>)

find_package(Threads REQUIRED)
add_library(stonebreak SHARED $<TARGET_OBJECTS:stonebreak_game_obj>)
target_link_libraries(stonebreak PRIVATE Threads::Threads ${CMAKE_DL_LIBS})
# Here with every generator: Visual Studio would add a folder for the configuration.
set_target_properties(stonebreak PROPERTIES
        LIBRARY_OUTPUT_DIRECTORY "$<1:${CMAKE_CURRENT_BINARY_DIR}>" RUNTIME_OUTPUT_DIRECTORY "$<1:${CMAKE_CURRENT_BINARY_DIR}>")
if(CMAKE_SYSTEM_NAME STREQUAL "Linux")
    target_link_options(stonebreak PRIVATE "LINKER:--version-script=${CMAKE_CURRENT_SOURCE_DIR}/exports.map" "LINKER:-z,defs")
    set_property(TARGET stonebreak APPEND PROPERTY LINK_DEPENDS "${CMAKE_CURRENT_SOURCE_DIR}/exports.map")
endif()

# stonebreak-server (#482): the game's library in a program of its own, without Java. It links the library and the engine, so there is one of each.
find_package(OpenMason CONFIG QUIET COMPONENTS engine PATHS "${STONEBREAK_ENGINE_CENDA_DIR}" NO_DEFAULT_PATH)
if(NOT OpenMason_FOUND)
    message(STATUS "stonebreak-server: ${OpenMason_NOT_FOUND_MESSAGE}, so it is left out")
    return()
endif()
find_package(Threads REQUIRED)
add_executable(stonebreak-server main.cpp config.cpp log_file.cpp runtime.cpp signals.cpp typed.cpp)
target_include_directories(stonebreak-server PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/.. ${CMAKE_CURRENT_SOURCE_DIR}/../../include)
target_include_directories(stonebreak-server SYSTEM PRIVATE ${STONEBREAK_ENGINE_CENDA_DIR}/native/host/include)
target_compile_definitions(stonebreak-server PRIVATE STONEBREAK_LINKS_ENGINE)
target_link_libraries(stonebreak-server PRIVATE stonebreak OpenMason::engine stonebreak_warnings Threads::Threads ${CMAKE_DL_LIBS})
add_dependencies(stonebreak-server stonebreak_worldgen)
if(CMAKE_SYSTEM_NAME STREQUAL "Linux")
    set_target_properties(stonebreak-server PROPERTIES BUILD_RPATH_USE_ORIGIN ON INSTALL_RPATH "$ORIGIN" BUILD_WITH_INSTALL_RPATH OFF)
endif()

# The folder a server runs from: cmake --install <build> --component server --prefix <folder>
install(TARGETS stonebreak-server stonebreak stonebreak_worldgen
        RUNTIME DESTINATION . COMPONENT server
        LIBRARY DESTINATION . COMPONENT server)
install(FILES $<TARGET_FILE:OpenMason::engine> DESTINATION . COMPONENT server)
foreach(_folder IN ITEMS sbo sbe animgraphs appearance worldgen)  # what the library reads of the game's files
    install(DIRECTORY ${CMAKE_CURRENT_SOURCE_DIR}/../../../src/main/resources/${_folder} DESTINATION resources COMPONENT server)
endforeach()

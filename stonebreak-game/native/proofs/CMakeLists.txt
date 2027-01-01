cmake_minimum_required(VERSION 3.25)

# Two proofs for the port to C++ and C# (Stonebreak #478). run.sh configures, builds and runs them; see README.md.
project(stonebreak_native_proofs LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)
set(CMAKE_SKIP_RPATH ON) # nobody may find the engine through a path from this build

set(ENGINE_SDK "" CACHE PATH "Open Mason's Cenda SDK: the folder with native/kernels/include")
set(ENGINE_LIBRARY "" CACHE FILEPATH "Linux: the engine library the linked variant names")
set(HOSTFXR_INCLUDE "" CACHE PATH ".NET's hostfxr.h and coreclr_delegates.h")

if(MSVC)
    add_compile_options(/W3 /permissive- /utf-8 /EHsc)
else()
    add_compile_options(-Wall -Wextra)
endif()

function(engine_headers target)
    target_include_directories(${target} SYSTEM PRIVATE
            ${ENGINE_SDK}/native/kernels/include ${ENGINE_SDK}/native/paint/include ${ENGINE_SDK}/native/platform/include)
    target_link_libraries(${target} PRIVATE ${CMAKE_DL_LIBS})
endfunction()

if(ENGINE_LIBRARY)
    add_library(game SHARED one-engine/game.cpp)
    engine_headers(game)

    add_library(game_linked SHARED one-engine/game.cpp)
    engine_headers(game_linked)
    target_compile_definitions(game_linked PRIVATE PROOF_LINKED)
    if(WIN32)
        # An import library for the functions game.cpp uses; the SDK has none.
        set(def ${CMAKE_CURRENT_BINARY_DIR}/cenda_kernels.def)
        file(WRITE ${def} "LIBRARY cenda_kernels.dll\nEXPORTS\nck_abi_version\nce_abi_version\nce_last_error\nce_type_define\nce_spawn\nce_commit_spawns\nce_count\nce_body_get\nce_despawn\ncx_gl_load\ncx_gl_loaded\n")
        add_custom_command(OUTPUT cenda_kernels_import.lib
                COMMAND ${CMAKE_AR} /nologo /def:cenda_kernels.def /machine:x64 /out:cenda_kernels_import.lib
                WORKING_DIRECTORY ${CMAKE_CURRENT_BINARY_DIR})
        add_custom_target(engine_import DEPENDS cenda_kernels_import.lib)
        add_dependencies(game_linked engine_import)
        target_link_libraries(game_linked PRIVATE ${CMAKE_CURRENT_BINARY_DIR}/cenda_kernels_import.lib)
    else()
        target_link_libraries(game_linked PRIVATE ${ENGINE_LIBRARY})
    endif()
endif()

if(HOSTFXR_INCLUDE)
    find_package(Threads REQUIRED)
    add_executable(dotnet_host dotnet-host/main.cpp)
    engine_headers(dotnet_host)
    target_include_directories(dotnet_host SYSTEM PRIVATE ${HOSTFXR_INCLUDE})
    target_link_libraries(dotnet_host PRIVATE Threads::Threads)
endif()

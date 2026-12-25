# Allulator's name for a core's library, and only the retro_* functions seen from outside. Android installs only what is called lib*.so,
# and the cores call theirs <name>_libretro_android.so. Included by the core's own project() call (CMAKE_PROJECT_INCLUDE), it waits until
# the core's build has made the library.
if(PROJECT_NAME STREQUAL CORE_PROJECT AND CMAKE_CURRENT_SOURCE_DIR STREQUAL CMAKE_SOURCE_DIR)
    if(PROJECT_NAME STREQUAL "PPSSPP")
        # the version its saved states carry: the one that is vendored, not a tag of Allulator's
        file(WRITE "${CMAKE_BINARY_DIR}/git-version.cpp" "const char *PPSSPP_GIT_VERSION = \"${CORE_VERSION}\";\n#define PPSSPP_GIT_VERSION_NO_UPDATE 1\n")
    endif()
    function(allulator_name_core)
        set_target_properties(${CORE_TARGET} PROPERTIES PREFIX "lib" OUTPUT_NAME "${CORE_LIBRARY}" SUFFIX ".so" LINK_DEPENDS "${CORE_EXPORTS}")
        target_link_options(${CORE_TARGET} PRIVATE "-Wl,--version-script=${CORE_EXPORTS}" "-Wl,-z,max-page-size=16384" "-Wl,--gc-sections")
    endfunction()
    cmake_language(DEFER CALL allulator_name_core)
endif()

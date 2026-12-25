# In the place of Vita3K's external/psvpfstools (psvpfsparser and libzrif), which take the encryption off a package from Sony's shop.
# Neither has a licence, so Allulator may not ship them. These answer "that did not work" to everything: Vita3K then does not install such a
# package, and says so. Homebrew (.vpk) and games that are not encrypted never come here.
add_library(psvpfsparser INTERFACE)
target_include_directories(psvpfsparser INTERFACE "${CMAKE_CURRENT_SOURCE_DIR}/include")

# Vita3K expects these two from the same place
find_package(ZLIB REQUIRED)
if(NOT TARGET zlib)
    add_library(zlib INTERFACE)
    target_link_libraries(zlib INTERFACE ZLIB::ZLIB)
endif()

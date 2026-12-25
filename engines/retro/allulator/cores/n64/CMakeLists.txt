# The Nintendo 64 core (Mupen64Plus-Next) as one library, libn64core.so. Its own build is for make and ndk-build; this is the same list of
# files and the same flags as its Makefile.common has for arm64 Android with OpenGL ES 3, for Gradle and for tools/vendor.py.
#
# Left out: Angrylion's renderer (HAVE_THR_AL), which came without a licence that lets it be passed on.
cmake_minimum_required(VERSION 3.22)
project(AllulatorN64 C CXX ASM)

set(ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../mupen64plus-next" CACHE PATH "the vendored sources")
get_filename_component(ROOT "${ROOT}" ABSOLUTE)
set(CORE "${ROOT}/mupen64plus-core")
set(COMMON "${ROOT}/libretro-common")
set(GLIDE "${ROOT}/GLideN64/src")
set(RSP "${ROOT}/mupen64plus-rsp-paraLLEl")
set(RDP "${ROOT}/mupen64plus-video-paraLLEl/parallel-rdp")
set(CMAKE_CXX_STANDARD 11)
set(CMAKE_C_STANDARD 11)

set(DEFINES __LIBRETRO__ OS_ANDROID ANDROID USE_FILE32API M64P_PLUGIN_API M64P_CORE_PROTOTYPES _ENDUSER_RELEASE SINC_LOWER_QUALITY MUPENPLUSAPI TXFILTER_LIB __VEC4_OPT
    DYNAREC NEW_DYNAREC=4 EGL EGL_EGLEXT_PROTOTYPES GLES3 HAVE_OPENGLES HAVE_OPENGLES3 HAVE_POSIX_MEMALIGN=1 HAVE_LLE HAVE_MMAP=1
    HAVE_PARALLEL_RDP HAVE_PARALLEL_RSP PARALLEL_INTEGRATION GRANITE_VULKAN_MT "GIT_VERSION=\" ${CORE_VERSION}\"")
set(INCLUDES "${ROOT}/custom" "${ROOT}/custom/mupen64plus-core" "${ROOT}/custom/android/include" "${ROOT}/custom/GLideN64" "${GLIDE}" "${GLIDE}/osal"
    "${CORE}/src" "${CORE}/src/api" "${ROOT}/custom/mupen64plus-core/plugin/audio_libretro" "${COMMON}/include" "${ROOT}/libretro" "${GLIDE}/inc" "${GLIDE}/GLideNHQ/inc"
    "${CORE}/subprojects/md5" "${CORE}/subprojects/minizip" "${ROOT}/custom/dependencies/libpng" "${ROOT}/custom/dependencies/libzlib" "${ROOT}/xxHash"
    "${RDP}/parallel-rdp" "${RDP}/volk" "${RDP}/vulkan" "${RDP}/vulkan-headers/include" "${RDP}/util" "${RSP}/arch/simd/rsp" "${RSP}/lightning/include")

# The recompiler's assembly needs to know where C puts the fields of its structs: compiled first, and read out of the object.
add_library(asm_defines OBJECT "${CORE}/src/asm_defines/asm_defines.c")
target_compile_definitions(asm_defines PRIVATE ${DEFINES})
target_include_directories(asm_defines PRIVATE ${INCLUDES})
set(OFFSETS "${CMAKE_CURRENT_BINARY_DIR}/asm_defines")
file(MAKE_DIRECTORY "${OFFSETS}")
add_custom_command(OUTPUT "${OFFSETS}/asm_defines_gas.h"
    COMMAND "${CMAKE_COMMAND}" "-DFROM=$<TARGET_OBJECTS:asm_defines>" "-DTO=${OFFSETS}/asm_defines_gas.h" -P "${CMAKE_CURRENT_SOURCE_DIR}/offsets.cmake"
    DEPENDS asm_defines "$<TARGET_OBJECTS:asm_defines>" "${CMAKE_CURRENT_SOURCE_DIR}/offsets.cmake")

set(FILES "")
function(add folder)
    foreach(name ${ARGN})
        list(APPEND FILES "${folder}/${name}")
    endforeach()
    set(FILES "${FILES}" PARENT_SCOPE)
endfunction()

add("${CORE}/src" api/callbacks.c api/debugger.c api/frontend.c
    backends/plugins_compat/audio_plugin_compat.c backends/api/video_capture_backend.c backends/plugins_compat/input_plugin_compat.c backends/clock_ctime_plus_delta.c
    backends/dummy_video_capture.c backends/file_storage.c
    device/cart/cart.c device/cart/af_rtc.c device/cart/cart_rom.c device/cart/eeprom.c device/cart/flashram.c device/cart/is_viewer.c device/cart/sram.c
    device/controllers/game_controller.c device/controllers/vru_controller.c device/controllers/paks/biopak.c device/controllers/paks/mempak.c
    device/controllers/paks/rumblepak.c device/controllers/paks/transferpak.c device/dd/dd_controller.c device/dd/disk.c device/device.c
    device/gb/gb_cart.c device/gb/mbc3_rtc.c device/gb/m64282fp.c device/memory/memory.c device/pif/bootrom_hle.c device/pif/cic.c device/pif/n64_cic_nus_6105.c device/pif/pif.c
    device/r4300/cached_interp.c device/r4300/cp0.c device/r4300/cp1.c device/r4300/cp2.c device/r4300/idec.c device/r4300/interrupt.c device/r4300/pure_interp.c
    device/r4300/r4300_core.c device/r4300/tlb.c device/r4300/new_dynarec/new_dynarec.c device/r4300/new_dynarec/arm64/linkage_arm64.S
    device/rcp/ai/ai_controller.c device/rcp/mi/mi_controller.c device/rcp/pi/pi_controller.c device/rcp/rdp/fb.c device/rcp/rdp/rdp_core.c device/rcp/ri/ri_controller.c
    device/rcp/rsp/rsp_core.c device/rcp/si/si_controller.c device/rcp/vi/vi_controller.c device/rdram/rdram.c
    main/main.c main/util.c main/cheat.c main/rom.c main/savestates.c plugin/plugin.c plugin/dummy_audio.c plugin/dummy_input.c)
add("${CORE}/subprojects" md5/md5.c minizip/zip.c minizip/unzip.c minizip/ioapi.c)
add("${ROOT}/custom/dependencies/libpng" png.c pngerror.c pngget.c pngmem.c pngpread.c pngread.c pngrio.c pngrtran.c pngrutil.c pngset.c pngtrans.c pngwio.c pngwrite.c pngwtran.c pngwutil.c)
add("${ROOT}/custom/dependencies/libzlib" adler32.c compress.c crc32.c deflate.c gzclose.c gzlib.c gzread.c gzwrite.c infback.c inffast.c inflate.c inftrees.c trees.c uncompr.c zutil.c)
add("${ROOT}/custom" mupen64plus-core/api/config.c mupen64plus-core/api/vidext_libretro.c mupen64plus-core/plugin/emulate_game_controller_via_libretro.c
    mupen64plus-core/plugin/audio_libretro/audio_backend_libretro.c GLideN64/mupenplus/Config_mupenplus.cpp GLideN64/mupenplus/CommonAPIImpl_mupenplus.cpp)
add("${ROOT}/libretro" libretro.c)
add("${COMMON}" memmap/memalign.c audio/resampler/drivers/sinc_resampler.c audio/resampler/drivers/nearest_resampler.c audio/resampler/audio_resampler.c
    file/config_file.c file/config_file_userdata.c file/file_path.c file/file_path_io.c time/rtime.c compat/compat_strl.c compat/compat_posix_string.c compat/compat_strcasestr.c
    compat/fopen_utf8.c audio/conversion/float_to_s16.c audio/conversion/s16_to_float.c audio/conversion/float_to_s16_neon.S audio/conversion/s16_to_float_neon.S
    audio/resampler/drivers/sinc_resampler_neon.S features/features_cpu.c lists/string_list.c encodings/encoding_utf.c string/stdstring.c vfs/vfs_implementation.c
    streams/file_stream.c glsm/glsm.c glsym/glsym_es3.c glsym/rglgen.c libco/libco.c)

# GLideN64: all of its library but what is for other systems, and the plain twins of the NEON code
file(GLOB GLIDE_FILES "${GLIDE}/*.cpp" "${GLIDE}/BufferCopy/*.cpp" "${GLIDE}/DepthBufferRender/*.cpp" "${GLIDE}/Graphics/*.cpp" "${GLIDE}/Graphics/OpenGLContext/*.cpp"
    "${GLIDE}/Graphics/OpenGLContext/GLSL/*.cpp" "${GLIDE}/Graphics/OpenGLContext/ThreadedOpenGl/*.cpp" "${GLIDE}/uCodes/*.cpp" "${GLIDE}/GLideNHQ/*.cpp" "${GLIDE}/Neon/*.cpp")
foreach(name 3DMath.cpp CRC32.cpp CRC32_ARMV8.cpp Log_android.cpp RSP_LoadMatrixX86.cpp TextDrawerStub.cpp TxFilterStub.cpp ZilmarPluginAPI.cpp iob.cpp Neon/CRC_OPT_NEON.cpp Neon/RSP_LoadMatrixNeon.cpp)
    list(REMOVE_ITEM GLIDE_FILES "${GLIDE}/${name}")
endforeach()
list(APPEND FILES ${GLIDE_FILES})
add("${GLIDE}" osal/osal_files_unix.c common/CommonAPIImpl_common.cpp mupenplus/MemoryStatus_mupenplus.cpp mupenplus/MupenPlusAPIImpl.cpp
    Graphics/OpenGLContext/mupen64plus/mupen64plus_DisplayWindow.cpp Graphics/OpenGLContext/GraphicBuffer/PrivateApi/GraphicBuffer.cpp
    Graphics/OpenGLContext/GraphicBuffer/GraphicBufferWrapper.cpp Graphics/OpenGLContext/GraphicBuffer/PublicApi/android_hardware_buffer_compat.cpp)

add("${ROOT}/mupen64plus-rsp-hle/src" alist.c alist_audio.c alist_naudio.c alist_nead.c audio.c cicx105.c hle.c hvqm.c jpeg.c memory.c mp3.c musyx.c re2.c plugin.c)
add("${ROOT}/mupen64plus-rsp-cxd4" rsp.c)

file(GLOB RDP_FILES "${RDP}/parallel-rdp/*.cpp")
list(APPEND FILES ${RDP_FILES})
add("${RDP}/vulkan" buffer.cpp buffer_pool.cpp command_buffer.cpp command_pool.cpp context.cpp cookie.cpp descriptor_set.cpp device.cpp event_manager.cpp fence.cpp fence_manager.cpp
    image.cpp memory_allocator.cpp pipeline_event.cpp query_pool.cpp render_pass.cpp sampler.cpp semaphore.cpp semaphore_manager.cpp shader.cpp texture_format.cpp)
add("${RDP}/util" arena_allocator.cpp logging.cpp thread_id.cpp aligned_alloc.cpp timer.cpp timeline_trace_file.cpp thread_name.cpp)
add("${RDP}" volk/volk.c)
add("${ROOT}/mupen64plus-video-paraLLEl" parallel.cpp rdp.cpp)

file(GLOB RSP_FILES "${RSP}/rsp/*.cpp" "${RSP}/arch/simd/rsp/*.cpp")
list(APPEND FILES ${RSP_FILES})
add("${RSP}" parallel.cpp rsp_disasm.cpp jit_allocator.cpp rsp_jit.cpp)
add("${RSP}/lightning/lib" jit_disasm.c jit_memory.c jit_names.c jit_note.c jit_print.c jit_size.c lightning.c)

add_library(n64core SHARED ${FILES} "$<TARGET_OBJECTS:asm_defines>" "${OFFSETS}/asm_defines_gas.h")
target_compile_definitions(n64core PRIVATE ${DEFINES})
target_include_directories(n64core PRIVATE ${INCLUDES} "${OFFSETS}")
target_compile_options(n64core PRIVATE -O2 -w)
set_source_files_properties("${CORE}/src/device/r4300/new_dynarec/arm64/linkage_arm64.S" PROPERTIES OBJECT_DEPENDS "${OFFSETS}/asm_defines_gas.h")
target_link_libraries(n64core PRIVATE log EGL GLESv3 dl m)
target_link_options(n64core PRIVATE "-Wl,--version-script=${CORE_EXPORTS}" -Wl,-z,defs -Wl,-z,max-page-size=16384 -Wl,--gc-sections -Wl,-Bsymbolic)
set_target_properties(n64core PROPERTIES LINK_DEPENDS "${CORE_EXPORTS}")

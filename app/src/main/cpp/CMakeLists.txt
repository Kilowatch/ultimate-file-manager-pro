cmake_minimum_required(VERSION 3.22)
project(ufm_native C CXX)

# ── Build libnfs as a static library ────────────────────────────────────────
# We use libnfs's own CMakeLists.txt which handles all source files,
# platform checks, and config.h generation.
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(ENABLE_TESTS OFF CACHE BOOL "" FORCE)
set(ENABLE_DOCUMENTATION OFF CACHE BOOL "" FORCE)
set(ENABLE_UTILS OFF CACHE BOOL "" FORCE)
set(ENABLE_MULTITHREADING ON CACHE BOOL "" FORCE)

# Android does not have a separate libpthread (it is part of libc), so CMAKE_REQUIRED_LIBRARIES=pthread fails.
# We force HAVE_PTHREAD to ON since pthreads are built into Android libc.
set(HAVE_PTHREAD ON CACHE BOOL "" FORCE)

add_subdirectory(libnfs)


# ── JNI wrapper shared library ──────────────────────────────────────────────
add_library(nfs_jni SHARED nfs_jni.c)
target_include_directories(nfs_jni PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/libnfs/include
    ${CMAKE_CURRENT_SOURCE_DIR}/libnfs/include/nfsc
    ${CMAKE_CURRENT_SOURCE_DIR}/libnfs/mount
    ${CMAKE_CURRENT_SOURCE_DIR}/libnfs/nfs
    ${CMAKE_CURRENT_SOURCE_DIR}/libnfs/nfs4
    ${CMAKE_CURRENT_SOURCE_DIR}/libnfs/nlm
    ${CMAKE_CURRENT_SOURCE_DIR}/libnfs/nsm
    ${CMAKE_CURRENT_SOURCE_DIR}/libnfs/portmap
    ${CMAKE_CURRENT_SOURCE_DIR}/libnfs/rquota
    ${CMAKE_CURRENT_BINARY_DIR}/libnfs   # for generated config.h
    ${CMAKE_CURRENT_SOURCE_DIR}/libnfs/lib   # for libnfs-private.h (rpc struct access)
)

# Link the libnfs static library (target name is "nfs" from libnfs's CMake)
target_link_libraries(nfs_jni
    nfs       # libnfs static lib
    log       # Android __android_log_print
)


# ── FFmpeg JNI wrapper shared library ──────────────────────────────────────
if (ANDROID_ABI STREQUAL "arm64-v8a" OR ANDROID_ABI STREQUAL "armeabi-v7a")
    # Define the paths based on target ABI
    set(FFMPEG_LIBS_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../jniLibs/${ANDROID_ABI}")

    # Helper function to import FFmpeg shared libraries
    function(import_ffmpeg_lib name)
        add_library(${name} SHARED IMPORTED)
        set_target_properties(${name} PROPERTIES
            IMPORTED_LOCATION "${FFMPEG_LIBS_DIR}/lib${name}.so"
        )
    endfunction()

    import_ffmpeg_lib(avutil)
    import_ffmpeg_lib(avcodec)
    import_ffmpeg_lib(avformat)
    import_ffmpeg_lib(swscale)
    import_ffmpeg_lib(swresample)

    add_library(ffmpeg_jni SHARED ffmpeg_jni.c)

    target_include_directories(ffmpeg_jni PRIVATE
        ${CMAKE_CURRENT_SOURCE_DIR}/ffmpeg_include
    )

    target_link_options(ffmpeg_jni PRIVATE
        -Wl,-z,max-page-size=16384
    )

    target_link_libraries(ffmpeg_jni
        avformat
        avcodec
        avutil
        swscale
        swresample
        jnigraphics
        log
    )

    # ── libmpv + libass JNI bridge (optional until built via scripts/build_mpv_android.sh) ──
    set(MPV_SO "${FFMPEG_LIBS_DIR}/libmpv.so")
    set(MPV_HEADER "${CMAKE_CURRENT_SOURCE_DIR}/mpv_include/mpv/client.h")
    if (EXISTS "${MPV_SO}" AND EXISTS "${MPV_HEADER}")
        add_library(mpv SHARED IMPORTED)
        set_target_properties(mpv PROPERTIES
            IMPORTED_LOCATION "${MPV_SO}"
        )

        add_library(mpv_jni SHARED mpv_jni.cpp)
        target_include_directories(mpv_jni PRIVATE
            ${CMAKE_CURRENT_SOURCE_DIR}/mpv_include
            ${CMAKE_CURRENT_SOURCE_DIR}/ffmpeg_include
        )
        target_compile_options(mpv_jni PRIVATE
            -std=c++17
            -O2
            -fvisibility=hidden
        )
        target_link_options(mpv_jni PRIVATE
            -Wl,-z,max-page-size=16384
        )
        target_link_libraries(mpv_jni
            mpv
            avcodec
            android
            log
        )
    endif()
endif()

# ── LibRaw 0.22.3 shared library (CDDL-1.0 / LGPL-2.1) + JNI wrapper ────────
set(LIBRAW_DIR "${CMAKE_CURRENT_SOURCE_DIR}/libraw")
set(LIBRAW_SOURCES
    ${LIBRAW_DIR}/src/libraw_c_api.cpp
    ${LIBRAW_DIR}/src/libraw_datastream.cpp
    ${LIBRAW_DIR}/src/decoders/canon_600.cpp
    ${LIBRAW_DIR}/src/decoders/crx.cpp
    ${LIBRAW_DIR}/src/decoders/pana8.cpp
    ${LIBRAW_DIR}/src/decoders/decoders_dcraw.cpp
    ${LIBRAW_DIR}/src/decoders/sonycc.cpp
    ${LIBRAW_DIR}/src/decompressors/losslessjpeg.cpp
    ${LIBRAW_DIR}/src/decoders/decoders_libraw_dcrdefs.cpp
    ${LIBRAW_DIR}/src/decoders/olympus14.cpp
    ${LIBRAW_DIR}/src/decoders/decoders_libraw.cpp
    ${LIBRAW_DIR}/src/decoders/dng.cpp
    ${LIBRAW_DIR}/src/decoders/fp_dng.cpp
    ${LIBRAW_DIR}/src/decoders/fuji_compressed.cpp
    ${LIBRAW_DIR}/src/decoders/generic.cpp
    ${LIBRAW_DIR}/src/decoders/kodak_decoders.cpp
    ${LIBRAW_DIR}/src/decoders/load_mfbacks.cpp
    ${LIBRAW_DIR}/src/decoders/smal.cpp
    ${LIBRAW_DIR}/src/decoders/unpack_thumb.cpp
    ${LIBRAW_DIR}/src/decoders/unpack.cpp
    ${LIBRAW_DIR}/src/demosaic/aahd_demosaic.cpp
    ${LIBRAW_DIR}/src/demosaic/ahd_demosaic.cpp
    ${LIBRAW_DIR}/src/demosaic/dcb_demosaic.cpp
    ${LIBRAW_DIR}/src/demosaic/dht_demosaic.cpp
    ${LIBRAW_DIR}/src/demosaic/misc_demosaic.cpp
    ${LIBRAW_DIR}/src/demosaic/xtrans_demosaic.cpp
    ${LIBRAW_DIR}/src/integration/dngsdk_glue.cpp
    ${LIBRAW_DIR}/src/integration/rawspeed_glue.cpp
    ${LIBRAW_DIR}/src/metadata/adobepano.cpp
    ${LIBRAW_DIR}/src/metadata/canon.cpp
    ${LIBRAW_DIR}/src/metadata/ciff.cpp
    ${LIBRAW_DIR}/src/metadata/cr3_parser.cpp
    ${LIBRAW_DIR}/src/metadata/epson.cpp
    ${LIBRAW_DIR}/src/metadata/exif_gps.cpp
    ${LIBRAW_DIR}/src/metadata/fuji.cpp
    ${LIBRAW_DIR}/src/metadata/identify_tools.cpp
    ${LIBRAW_DIR}/src/metadata/identify.cpp
    ${LIBRAW_DIR}/src/metadata/kodak.cpp
    ${LIBRAW_DIR}/src/metadata/leica.cpp
    ${LIBRAW_DIR}/src/metadata/makernotes.cpp
    ${LIBRAW_DIR}/src/metadata/mediumformat.cpp
    ${LIBRAW_DIR}/src/metadata/minolta.cpp
    ${LIBRAW_DIR}/src/metadata/misc_parsers.cpp
    ${LIBRAW_DIR}/src/metadata/nikon.cpp
    ${LIBRAW_DIR}/src/metadata/normalize_model.cpp
    ${LIBRAW_DIR}/src/metadata/olympus.cpp
    ${LIBRAW_DIR}/src/metadata/hasselblad_model.cpp
    ${LIBRAW_DIR}/src/metadata/p1.cpp
    ${LIBRAW_DIR}/src/metadata/pentax.cpp
    ${LIBRAW_DIR}/src/metadata/samsung.cpp
    ${LIBRAW_DIR}/src/metadata/sony.cpp
    ${LIBRAW_DIR}/src/metadata/tiff.cpp
    ${LIBRAW_DIR}/src/postprocessing/aspect_ratio.cpp
    ${LIBRAW_DIR}/src/postprocessing/dcraw_process.cpp
    ${LIBRAW_DIR}/src/postprocessing/mem_image.cpp
    ${LIBRAW_DIR}/src/postprocessing/postprocessing_aux.cpp
    ${LIBRAW_DIR}/src/postprocessing/postprocessing_utils_dcrdefs.cpp
    ${LIBRAW_DIR}/src/postprocessing/postprocessing_utils.cpp
    ${LIBRAW_DIR}/src/preprocessing/ext_preprocess.cpp
    ${LIBRAW_DIR}/src/preprocessing/raw2image.cpp
    ${LIBRAW_DIR}/src/preprocessing/subtract_black.cpp
    ${LIBRAW_DIR}/src/tables/cameralist.cpp
    ${LIBRAW_DIR}/src/tables/colorconst.cpp
    ${LIBRAW_DIR}/src/tables/colordata.cpp
    ${LIBRAW_DIR}/src/tables/wblists.cpp
    ${LIBRAW_DIR}/src/utils/curves.cpp
    ${LIBRAW_DIR}/src/utils/decoder_info.cpp
    ${LIBRAW_DIR}/src/utils/init_close_utils.cpp
    ${LIBRAW_DIR}/src/utils/open.cpp
    ${LIBRAW_DIR}/src/utils/phaseone_processing.cpp
    ${LIBRAW_DIR}/src/utils/read_utils.cpp
    ${LIBRAW_DIR}/src/utils/thumb_utils.cpp
    ${LIBRAW_DIR}/src/utils/utils_dcraw.cpp
    ${LIBRAW_DIR}/src/utils/utils_libraw.cpp
    ${LIBRAW_DIR}/src/write/apply_profile.cpp
    ${LIBRAW_DIR}/src/write/file_write.cpp
    ${LIBRAW_DIR}/src/write/tiff_writer.cpp
    ${LIBRAW_DIR}/src/x3f/x3f_parse_process.cpp
    ${LIBRAW_DIR}/src/x3f/x3f_utils_patched.cpp
)

add_library(raw SHARED ${LIBRAW_SOURCES})
target_include_directories(raw PUBLIC
    ${LIBRAW_DIR}
)
target_compile_definitions(raw PRIVATE
    USE_ZLIB
)
target_compile_options(raw PRIVATE
    -std=c++17
    -O2
    -w
)
target_link_options(raw PRIVATE
    -Wl,-z,max-page-size=16384
)
target_link_libraries(raw
    z
    m
)

add_library(raw_jni SHARED libraw_jni.cpp)
target_include_directories(raw_jni PRIVATE
    ${LIBRAW_DIR}
)
target_compile_options(raw_jni PRIVATE
    -std=c++17
    -O2
    -fvisibility=hidden
)
target_link_options(raw_jni PRIVATE
    -Wl,-z,max-page-size=16384
)
target_link_libraries(raw_jni
    raw
    jnigraphics
    log
)


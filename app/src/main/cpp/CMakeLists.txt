cmake_minimum_required(VERSION 3.22.1)
project(tellyporter C CXX)

set(TP ${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party)
set(UX ${TP}/UxPlay/lib)
set(PL ${TP}/libplist)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_FLAGS "${CMAKE_C_FLAGS} -O2 -Wno-unused-parameter -Wno-unused-variable -Wno-sign-compare -Wno-deprecated-declarations")

# OpenSSL 3.5 (Apache-2.0), built as a static libcrypto by scripts/build-openssl.sh.
set(OPENSSL_DIR ${TP}/openssl/${ANDROID_ABI})
if(NOT EXISTS ${OPENSSL_DIR}/lib/libcrypto.a)
    message(FATAL_ERROR "OpenSSL for ${ANDROID_ABI} not found in ${OPENSSL_DIR}. "
            "Run `bash scripts/build-openssl.sh` once from the repository root (see README).")
endif()
add_library(openssl_crypto STATIC IMPORTED)
set_target_properties(openssl_crypto PROPERTIES
        IMPORTED_LOCATION ${OPENSSL_DIR}/lib/libcrypto.a
        INTERFACE_INCLUDE_DIRECTORIES ${OPENSSL_DIR}/include)

# ---------------------------------------------------------------- libplist
add_library(plist STATIC
        ${PL}/src/base64.c ${PL}/src/bplist.c ${PL}/src/bytearray.c ${PL}/src/common.c
        ${PL}/src/hashtable.c ${PL}/src/jplist.c ${PL}/src/jsmn.c ${PL}/src/oplist.c
        ${PL}/src/out-default.c ${PL}/src/out-limd.c ${PL}/src/out-plutil.c ${PL}/src/plist.c
        ${PL}/src/ptrarray.c ${PL}/src/time64.c ${PL}/src/xplist.c
        ${PL}/libcnary/node.c ${PL}/libcnary/node_list.c)
target_include_directories(plist PUBLIC ${PL}/include PRIVATE ${PL}/src ${PL}/libcnary/include)
target_compile_definitions(plist PRIVATE
        PACKAGE_VERSION="2.8.1" HAVE_STRNDUP HAVE_MEMMEM HAVE_TM_TM_GMTOFF HAVE_TM_TM_ZONE
        HAVE_LOCALTIME_R HAVE_GMTIME_R)

# ---------------------------------------------------------------- UxPlay helpers
file(GLOB PLAYFAIR_SRC ${UX}/playfair/*.c)
add_library(playfair STATIC ${PLAYFAIR_SRC})
target_include_directories(playfair PUBLIC ${UX}/playfair)

file(GLOB LLHTTP_SRC ${UX}/llhttp/*.c)
add_library(llhttp STATIC ${LLHTTP_SRC})
target_include_directories(llhttp PUBLIC ${UX}/llhttp)

file(GLOB FAIRPLAY_V2_SRC ${UX}/fairplay_v2/*.c)
add_library(fairplay_v2 STATIC ${FAIRPLAY_V2_SRC})
target_include_directories(fairplay_v2 PUBLIC ${UX}/fairplay_v2)
target_compile_definitions(fairplay_v2 PUBLIC OPENSSL_API_COMPAT=0x10101000L)
target_link_libraries(fairplay_v2 PUBLIC openssl_crypto)

# ---------------------------------------------------------------- UxPlay core (RAOP / AirPlay)
# Top-level lib/*.c only: the dns_sd/ and mdnsd/ backends are replaced by android_dnssd.c,
# which hands the service records to Android's NsdManager.
file(GLOB AIRPLAY_SRC ${UX}/*.c)
add_library(airplay STATIC ${AIRPLAY_SRC} android_dnssd.c)
target_include_directories(airplay PUBLIC ${UX})
target_compile_definitions(airplay PUBLIC
        STANDALONE __STDC_CONSTANT_MACROS __STDC_LIMIT_MACROS _REENTRANT NOHOLD
        PLIST_210 PLIST_230 OPENSSL_API_COMPAT=0x10101000L)
target_link_libraries(airplay PUBLIC playfair fairplay_v2 llhttp plist openssl_crypto)

# ---------------------------------------------------------------- JNI bridge + renderers
add_library(tellyporter SHARED
        airplay_jni.c
        video_decoder.c
        audio_player.c)
target_link_libraries(tellyporter airplay mediandk aaudio android log)
target_link_options(tellyporter PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)

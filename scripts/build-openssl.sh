#!/usr/bin/env bash
# Builds OpenSSL's libcrypto as a static library for each Android ABI the app ships.
# Output: third_party/openssl/<abi>/{include,lib/libcrypto.a}, which app/src/main/cpp/CMakeLists.txt links.
#
# Run once before the first build, and again after changing OPENSSL_VERSION:
#   bash scripts/build-openssl.sh
#
# Needs: bash, curl, tar, perl, make (on Windows, Git Bash plus the make.exe that ships with the NDK).
# NDK: $ANDROID_NDK_ROOT, else $ANDROID_HOME/ndk/<NDK_VERSION>, else the default SDK location.
set -euo pipefail

OPENSSL_VERSION="3.5.10" # 3.5 is the current OpenSSL LTS line (supported until April 2030).
OPENSSL_SHA256="809c73022dfbda5dc7c6c6908cb838d59cbbace61c02f4e6b5cbf0b3c456ca03"
NDK_VERSION="28.2.13676358" # keep in step with ndkVersion in app/build.gradle.kts
MIN_API=26                  # keep in step with minSdk in app/build.gradle.kts
ABIS="${ABIS:-armeabi-v7a arm64-v8a}"

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$ROOT/third_party/openssl"
WORK="$OUT/.work"
STAMP="$OUT/VERSION"

if [ -f "$STAMP" ] && [ "$(cat "$STAMP")" = "$OPENSSL_VERSION $ABIS" ] && [ "${1:-}" != "--force" ]; then
    echo "OpenSSL $OPENSSL_VERSION already built for: $ABIS (use --force to rebuild)"
    exit 0
fi

case "$(uname -s)" in
    Linux*) HOST_TAG=linux-x86_64 ;;
    Darwin*) HOST_TAG=darwin-x86_64 ;;
    MINGW* | MSYS* | CYGWIN*) HOST_TAG=windows-x86_64 ;;
    *) echo "Unsupported build host: $(uname -s)" >&2; exit 1 ;;
esac

if [ -z "${ANDROID_NDK_ROOT:-}" ]; then
    SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
    if [ -z "$SDK" ]; then
        case "$HOST_TAG" in
            windows-*) SDK="$(cygpath -u "$LOCALAPPDATA")/Android/Sdk" ;;
            darwin-*) SDK="$HOME/Library/Android/sdk" ;;
            *) SDK="$HOME/Android/Sdk" ;;
        esac
    fi
    ANDROID_NDK_ROOT="$SDK/ndk/$NDK_VERSION"
fi
# OpenSSL's Configure compares this against $PATH entries, so it must be a POSIX-style path.
case "$HOST_TAG" in windows-*) ANDROID_NDK_ROOT="$(cygpath -u "$ANDROID_NDK_ROOT")" ;; esac
if [ ! -d "$ANDROID_NDK_ROOT" ]; then
    echo "NDK not found at $ANDROID_NDK_ROOT. Install NDK $NDK_VERSION or set ANDROID_NDK_ROOT." >&2
    exit 1
fi
export ANDROID_NDK_ROOT
if ! perl -MLocale::Maketext::Simple -MExtUtils::MakeMaker -MPod::Usage -e1 2>/dev/null; then
    export PERL5LIB="$ROOT/scripts/perl-compat${PERL5LIB:+:$PERL5LIB}"
    # The NDK's make.exe is a native Windows program: stop MSYS rewriting PERL5LIB to D:/...,
    # which perl would then split at the colon.
    export MSYS2_ENV_CONV_EXCL="PERL5LIB${MSYS2_ENV_CONV_EXCL:+;$MSYS2_ENV_CONV_EXCL}"
fi
export PATH="$ANDROID_NDK_ROOT/toolchains/llvm/prebuilt/$HOST_TAG/bin:$ANDROID_NDK_ROOT/prebuilt/$HOST_TAG/bin:$PATH"

mkdir -p "$WORK"
TARBALL="$WORK/openssl-$OPENSSL_VERSION.tar.gz"
if [ ! -f "$TARBALL" ]; then
    echo "Downloading OpenSSL $OPENSSL_VERSION"
    curl -fsSL -o "$TARBALL.part" \
        "https://github.com/openssl/openssl/releases/download/openssl-$OPENSSL_VERSION/openssl-$OPENSSL_VERSION.tar.gz"
    mv "$TARBALL.part" "$TARBALL"
fi
if command -v sha256sum >/dev/null; then
    ACTUAL="$(sha256sum "$TARBALL" | cut -d' ' -f1)"
else
    ACTUAL="$(shasum -a 256 "$TARBALL" | cut -d' ' -f1)"
fi
if [ "$ACTUAL" != "$OPENSSL_SHA256" ]; then
    echo "Checksum mismatch for $TARBALL" >&2
    rm -f "$TARBALL"
    exit 1
fi

JOBS="$(getconf _NPROCESSORS_ONLN 2>/dev/null || echo 4)"

for ABI in $ABIS; do
    case "$ABI" in
        armeabi-v7a) TARGET=android-arm ;;
        arm64-v8a) TARGET=android-arm64 ;;
        x86) TARGET=android-x86 ;;
        x86_64) TARGET=android-x86_64 ;;
        *) echo "Unknown ABI: $ABI" >&2; exit 1 ;;
    esac
    echo "Building OpenSSL $OPENSSL_VERSION for $ABI"
    SRC="$WORK/src-$ABI"
    rm -rf "$SRC"
    mkdir -p "$SRC"
    tar -xzf "$TARBALL" -C "$SRC" --strip-components=1
    (
        cd "$SRC"
        # Only libcrypto is needed (no TLS, no CLI). no-asm keeps the build free of a
        # host-specific assembler setup; AirPlay's crypto load is small.
        ./Configure "$TARGET" -D__ANDROID_API__="$MIN_API" \
            no-shared no-tests no-apps no-docs no-asm no-engine no-dso no-ui-console \
            -fPIC
        make -j"$JOBS" build_generated >/dev/null
        make -j"$JOBS" libcrypto.a >/dev/null
    )
    DEST="$OUT/$ABI"
    rm -rf "$DEST"
    mkdir -p "$DEST/lib" "$DEST/include"
    cp "$SRC/libcrypto.a" "$DEST/lib/"
    cp -R "$SRC/include/openssl" "$DEST/include/"
    cp "$SRC/LICENSE.txt" "$OUT/LICENSE.txt"
    rm -rf "$SRC"
done

echo "$OPENSSL_VERSION $ABIS" >"$STAMP"
echo "Done: $OUT"

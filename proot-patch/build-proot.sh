#!/usr/bin/env bash
set -euo pipefail

# Build Nuxora syscall-hardened PRoot + loader + libtalloc.so.2 for all 4 Android ABIs using Android NDK.
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
OUT_DIR="${1:-$(pwd)/release-proot}"
WORK_DIR="$(mktemp -d)"
trap 'rm -rf "$WORK_DIR"' EXIT

mkdir -p "$OUT_DIR"

# Locate Android NDK toolchain
if [ -n "${ANDROID_NDK_HOME:-}" ] && [ -d "$ANDROID_NDK_HOME" ]; then
    NDK_DIR="$ANDROID_NDK_HOME"
elif [ -n "${ANDROID_HOME:-}" ] && [ -d "$ANDROID_HOME/ndk" ]; then
    NDK_DIR="$(ls -d "$ANDROID_HOME"/ndk/* | sort -V | tail -n 1)"
elif [ -n "${ANDROID_SDK_ROOT:-}" ] && [ -d "$ANDROID_SDK_ROOT/ndk" ]; then
    NDK_DIR="$(ls -d "$ANDROID_SDK_ROOT"/ndk/* | sort -V | tail -n 1)"
else
    echo "ERROR: Android NDK not found!" >&2
    exit 1
fi

TOOLCHAIN="$NDK_DIR/toolchains/llvm/prebuilt/linux-x86_64"
echo "[Nuxora PRoot Build] Using NDK: $NDK_DIR"

# 1. Clone termux/proot
echo "[Nuxora PRoot Build] Cloning termux/proot..."
git clone --depth 1 https://github.com/termux/proot.git "$WORK_DIR/proot"

# 2. Inject Nuxora syscall-level sdcard guard into termux/proot
cp "$SCRIPT_DIR/nuxora_sdcard_guard.h" "$WORK_DIR/proot/src/syscall/nuxora_sdcard_guard.h"
cp "$SCRIPT_DIR/nuxora_sdcard_guard.c" "$WORK_DIR/proot/src/syscall/nuxora_sdcard_guard.c"

python3 - "$WORK_DIR/proot" <<'PYEOF'
import os, sys

proot_dir = sys.argv[1]

# Patch src/GNUmakefile to compile syscall/nuxora_sdcard_guard.o
mk_path = os.path.join(proot_dir, "src", "GNUmakefile")
mk = open(mk_path, encoding="utf-8").read()
assert "syscall/enter.o" in mk, "syscall/enter.o not found in GNUmakefile"
mk = mk.replace("syscall/enter.o", "syscall/enter.o\t\t\\\n\tsyscall/nuxora_sdcard_guard.o", 1)
open(mk_path, "w", encoding="utf-8").write(mk)

# Patch src/syscall/enter.c to include header and invoke nuxora_guard_syscall_enter()
enter_path = os.path.join(proot_dir, "src", "syscall", "enter.c")
enter = open(enter_path, encoding="utf-8").read()
assert '#include "syscall/sysnum.h"' in enter, "include anchor not found in enter.c"
enter = enter.replace(
    '#include "syscall/sysnum.h"',
    '#include "syscall/sysnum.h"\n#include "syscall/nuxora_sdcard_guard.h"',
    1
)

anchor = "end:\n\tstatus2 = notify_extensions(tracee, SYSCALL_ENTER_END, status, 0);"
assert anchor in enter, "end: anchor not found in enter.c"
replacement = (
    "end:\n"
    "\tif (status >= 0) {\n"
    "\t\tint guard_status = nuxora_guard_syscall_enter(tracee, syscall_number);\n"
    "\t\tif (guard_status < 0)\n"
    "\t\t\tstatus = guard_status;\n"
    "\t}\n"
    "\tstatus2 = notify_extensions(tracee, SYSCALL_ENTER_END, status, 0);"
)
enter = enter.replace(anchor, replacement, 1)
open(enter_path, "w", encoding="utf-8").write(enter)
print("[Nuxora PRoot Build] Successfully patched GNUmakefile and src/syscall/enter.c")
PYEOF

# 3. Download talloc source
echo "[Nuxora PRoot Build] Downloading talloc 2.4.2..."
curl -fsSL "https://www.samba.org/ftp/talloc/talloc-2.4.2.tar.gz" -o "$WORK_DIR/talloc.tar.gz"
tar -xzf "$WORK_DIR/talloc.tar.gz" -C "$WORK_DIR"
TALLOC_SRC="$WORK_DIR/talloc-2.4.2"

# Minimal replace.h for standalone Android NDK compilation of talloc.c
cat > "$TALLOC_SRC/replace.h" <<'EOF'
#ifndef _NUXORA_REPLACE_H
#define _NUXORA_REPLACE_H
#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <stdbool.h>
#include <stdarg.h>
#include <stddef.h>
#include <string.h>
#include <strings.h>
#include <errno.h>
#include <limits.h>
#include <unistd.h>
#include <sys/types.h>

#ifndef _PUBLIC_
#define _PUBLIC_ __attribute__((visibility("default")))
#endif
#ifndef MIN
#define MIN(a,b) ((a)<(b)?(a):(b))
#endif
#ifndef MAX
#define MAX(a,b) ((a)>(b)?(a):(b))
#endif
#ifndef HAVE_STRNLEN
#define HAVE_STRNLEN 1
#endif
#ifndef HAVE_VA_COPY
#define HAVE_VA_COPY 1
#endif
#ifndef HAVE_AUXV_HEADER
#define HAVE_AUXV_HEADER 1
#endif
#ifndef HAVE_GETAUXVAL
#define HAVE_GETAUXVAL 1
#endif
#ifndef discard_const_p
#define discard_const_p(type, ptr) ((type *)(uintptr_t)(ptr))
#endif
#endif
EOF

build_abi() {
    local ABI="$1"
    local TRIPLE="$2"
    local API="$3"
    local EXTRA_CFLAGS="${4:-}"

    echo "=========================================="
    echo "[Nuxora PRoot Build] Building ABI: $ABI ($TRIPLE, API $API)"
    echo "=========================================="

    local CC="$TOOLCHAIN/bin/${TRIPLE}${API}-clang"
    local STRIP="$TOOLCHAIN/bin/llvm-strip"
    local OBJCOPY="$TOOLCHAIN/bin/llvm-objcopy"
    local OBJDUMP="$TOOLCHAIN/bin/llvm-objdump"
    local AR="$TOOLCHAIN/bin/llvm-ar"

    local ABI_BUILD="$WORK_DIR/build-$ABI"
    local ABI_STAGE="$WORK_DIR/stage-$ABI"
    mkdir -p "$ABI_BUILD" "$ABI_STAGE"

    # Build libtalloc.so.2
    "$CC" -shared -fPIC -O2 -D_GNU_SOURCE -I"$TALLOC_SRC" \
        -DTALLOC_BUILD_VERSION_MAJOR=2 \
        -DTALLOC_BUILD_VERSION_MINOR=4 \
        -DTALLOC_BUILD_VERSION_RELEASE=2 \
        -Wl,-soname,libtalloc.so.2 \
        "$TALLOC_SRC/talloc.c" \
        -o "$ABI_STAGE/libtalloc.so.2"
    "$STRIP" --strip-unneeded "$ABI_STAGE/libtalloc.so.2"
    ln -sf libtalloc.so.2 "$ABI_STAGE/libtalloc.so"

    # Build proot + unbundled loader
    cp -a "$WORK_DIR/proot" "$ABI_BUILD/proot"
    make -C "$ABI_BUILD/proot/src" -j"$(nproc)" \
        CC="$CC" \
        LD="$CC" \
        AR="$AR" \
        STRIP="$STRIP" \
        OBJCOPY="$OBJCOPY" \
        OBJDUMP="$OBJDUMP" \
        HAS_LOADER_32BIT="" \
        PROOT_UNBUNDLE_LOADER="/data/local/tmp/loader" \
        CFLAGS="-I$TALLOC_SRC -O2 -Wall -Wno-error=implicit-function-declaration -Wno-implicit-function-declaration $EXTRA_CFLAGS -DARG_MAX=131072 -DPROOT_UNBUNDLE_LOADER=\\\"/data/local/tmp/loader\\\"" \
        LDFLAGS="-L$ABI_STAGE -ltalloc -Wl,-z,noexecstack" \
        proot

    cp "$ABI_BUILD/proot/src/proot" "$ABI_STAGE/proot"
    cp "$ABI_BUILD/proot/src/loader/loader" "$ABI_STAGE/loader"
    "$STRIP" --strip-unneeded "$ABI_STAGE/proot" || true
    "$STRIP" --strip-unneeded "$ABI_STAGE/loader" || true
    chmod 755 "$ABI_STAGE/proot" "$ABI_STAGE/loader" "$ABI_STAGE/libtalloc.so.2"

    # Build static zero-dependency Shizuku bridge client (runs cleanly inside glibc/musl PRoot)
    "$CC" -static -O2 -Wall -Wextra -Wl,-z,noexecstack \
        "$SCRIPT_DIR/nuxora_shizuku.c" \
        -o "$ABI_STAGE/nuxora-shizuku"
    "$STRIP" --strip-unneeded "$ABI_STAGE/nuxora-shizuku" || true
    chmod 755 "$ABI_STAGE/nuxora-shizuku"
    if "$TOOLCHAIN/bin/llvm-readelf" -l "$ABI_STAGE/nuxora-shizuku" | grep -q 'INTERP'; then
        echo "ERROR: nuxora-shizuku for $ABI is dynamically linked (PT_INTERP found)!" >&2
        exit 1
    fi
    if [ "$ABI" = "x86_64" ]; then
        "$ABI_STAGE/nuxora-shizuku" --version
    fi

    tar -czf "$OUT_DIR/proot-${ABI}.tar.gz" -C "$ABI_STAGE" proot loader libtalloc.so.2 nuxora-shizuku
    ls -lh "$OUT_DIR/proot-${ABI}.tar.gz"
}

build_abi "arm64-v8a"   "aarch64-linux-android"   24
build_abi "armeabi-v7a" "armv7a-linux-androideabi" 24
build_abi "x86_64"      "x86_64-linux-android"    24
build_abi "x86"         "i686-linux-android"      24

echo "[Nuxora PRoot Build] All 4 ABIs built successfully!"

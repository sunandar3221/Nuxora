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
    # Verify no PT_INTERP and strict PT_TLS alignment (Bionic requires >=64 on ARM64, >=32 on ARM32, skew 0)
    python3 - "$ABI" "$ABI_STAGE/nuxora-shizuku" <<'PYEOF'
import struct, sys
abi, path = sys.argv[1], sys.argv[2]
with open(path, "rb") as f:
    data = f.read()
assert data[:4] == b"\x7fELF", f"{abi}: not an ELF file"
ei_class = data[4]
ei_data = data[5]
assert ei_data == 1, f"{abi}: expected little-endian ELF"
if ei_class == 2:
    e_phoff = struct.unpack_from("<Q", data, 32)[0]
    e_phentsize, e_phnum = struct.unpack_from("<HH", data, 54)
    fmt = "<IIQQQQQQ"
    unpack_ph = lambda p: (p[0], p[3], p[7]) # p_type, p_vaddr, p_align
elif ei_class == 1:
    e_phoff = struct.unpack_from("<I", data, 28)[0]
    e_phentsize, e_phnum = struct.unpack_from("<HH", data, 42)
    fmt = "<IIIIIIII"
    unpack_ph = lambda p: (p[0], p[2], p[7]) # p_type, p_vaddr, p_align
else:
    raise AssertionError(f"{abi}: unknown ELF class {ei_class}")

PT_INTERP, PT_TLS = 3, 7
tls_found = False
for idx in range(e_phnum):
    off = e_phoff + idx * e_phentsize
    ph = unpack_ph(struct.unpack_from(fmt, data, off))
    p_type, p_vaddr, p_align = ph
    assert p_type != PT_INTERP, f"{abi}: dynamically linked (PT_INTERP present)"
    if p_type == PT_TLS:
        tls_found = True
        skew = (p_vaddr % p_align) if p_align else -1
        print(f"[PT_TLS] {abi}: p_vaddr={hex(p_vaddr)} p_align={p_align} skew={skew}")
        assert p_align >= 64, f"{abi}: PT_TLS p_align={p_align} < 64 (Bionic will abort)"
        assert skew == 0, f"{abi}: PT_TLS skew={skew} != 0 (Bionic will abort)"
        assert (p_vaddr % 64) == 0, f"{abi}: PT_TLS p_vaddr={hex(p_vaddr)} not 64-byte aligned"
assert tls_found, f"{abi}: PT_TLS segment missing (expected aligned TLS segment)"
PYEOF

    local RUNNER=""
    case "$ABI" in
        arm64-v8a)   RUNNER="qemu-aarch64" ;;
        armeabi-v7a) RUNNER="qemu-arm" ;;
        x86_64)      RUNNER="" ;;
        x86)         RUNNER="qemu-i386" ;;
    esac
    if [ -n "$RUNNER" ] && ! command -v "$RUNNER" >/dev/null 2>&1; then
        echo "ERROR: $RUNNER not found for cross-ABI test of $ABI!" >&2
        exit 1
    fi

    # Smoke test --version + full loopback NXSZ v1 TCP E2E suite on this ABI
    local VER_OUT
    VER_OUT="$($RUNNER "$ABI_STAGE/nuxora-shizuku" --version)"
    echo "[E2E] $ABI --version -> $VER_OUT"
    if [ "$VER_OUT" != "nuxora-shizuku 1.7.2" ]; then
        echo "ERROR: unexpected version output for $ABI: $VER_OUT" >&2
        exit 1
    fi

    python3 - "$ABI" "$ABI_STAGE/nuxora-shizuku" "$RUNNER" <<'PYEOF'
import os, socket, struct, subprocess, sys, threading

abi, bin_path, runner = sys.argv[1], sys.argv[2], sys.argv[3]
cmd_prefix = [runner, bin_path] if runner else [bin_path]
token = "a1b2c3d4" * 8
token_bytes = token.encode("utf-8")
written_store = {}
stop_evt = threading.Event()

def recv_exact(conn, n):
    buf = bytearray()
    while len(buf) < n:
        c = conn.recv(n - len(buf))
        if not c:
            return None
        buf.extend(c)
    return bytes(buf)

def send_frame(conn, ftype, payload):
    conn.sendall(ftype + struct.pack(">I", len(payload)) + payload)

def handle(conn):
    with conn:
        hdr = recv_exact(conn, 12)
        if not hdr or hdr[:4] != b"NXSZ" or hdr[4] != 1:
            send_frame(conn, b"X", struct.pack(">i", 124)); return
        mode = hdr[5]
        tlen, clen, argc = struct.unpack(">HHH", hdr[6:12])
        req_tok = recv_exact(conn, tlen)
        _cwd = recv_exact(conn, clen) if clen else b""
        args = []
        for _ in range(argc):
            alen = struct.unpack(">I", recv_exact(conn, 4))[0]
            args.append(recv_exact(conn, alen).decode("utf-8") if alen else "")
        if req_tok != token_bytes:
            send_frame(conn, b"X", struct.pack(">i", 124)); return
        if mode == 5: # ping
            recv_exact(conn, 5)
            send_frame(conn, b"O", b"uid=2000\n")
            send_frame(conn, b"X", struct.pack(">i", 0))
        elif mode == 2: # test-dir
            recv_exact(conn, 5)
            rc = 0 if (args and os.path.isdir(args[0])) else 1
            send_frame(conn, b"X", struct.pack(">i", rc))
        elif mode == 1: # exec
            recv_exact(conn, 5)
            p = subprocess.run(args, capture_output=True)
            if p.stdout: send_frame(conn, b"O", p.stdout)
            if p.stderr: send_frame(conn, b"E", p.stderr)
            send_frame(conn, b"X", struct.pack(">i", p.returncode))
        elif mode == 4: # write
            buf = bytearray()
            while True:
                fh = recv_exact(conn, 5)
                if not fh: break
                ft, fl = fh[0:1], struct.unpack(">I", fh[1:5])[0]
                if ft != b"I" or fl == 0: break
                buf.extend(recv_exact(conn, fl))
            written_store[args[0]] = bytes(buf)
            send_frame(conn, b"X", struct.pack(">i", 0))
        elif mode == 3: # read
            recv_exact(conn, 5)
            data = written_store.get(args[0], b"")
            send_frame(conn, b"O", data)
            send_frame(conn, b"X", struct.pack(">i", 0))
        else:
            send_frame(conn, b"X", struct.pack(">i", 2))

srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
srv.bind(("127.0.0.1", 0))
srv.listen(16)
srv.settimeout(0.2)
port = srv.getsockname()[1]

def loop():
    while not stop_evt.is_set():
        try:
            c, _ = srv.accept()
        except socket.timeout:
            continue
        except OSError:
            break
        threading.Thread(target=handle, args=(c,), daemon=True).start()

th = threading.Thread(target=loop, daemon=True)
th.start()
base_env = dict(os.environ, NUXORA_SHIZUKU_PORT=str(port), NUXORA_SHIZUKU_TOKEN=token)
try:
    r = subprocess.run(cmd_prefix + ["--no-stdin", "ping"], env=base_env, capture_output=True, timeout=15)
    assert r.returncode == 0 and r.stdout == b"uid=2000\n", f"{abi} ping failed: {r}"

    r = subprocess.run(cmd_prefix + ["--no-stdin", "test-dir", "/tmp"], env=base_env, capture_output=True, timeout=15)
    assert r.returncode == 0, f"{abi} test-dir failed: {r}"

    r = subprocess.run(cmd_prefix + ["--no-stdin", "exec", "--", "/bin/echo", "hello_abi"], env=base_env, capture_output=True, timeout=15)
    assert r.returncode == 0 and r.stdout == b"hello_abi\n", f"{abi} exec failed: {r}"

    payload = bytes(range(256)) * 16
    r = subprocess.run(cmd_prefix + ["write", "/virt/test.bin"], input=payload, env=base_env, capture_output=True, timeout=15)
    assert r.returncode == 0 and written_store.get("/virt/test.bin") == payload, f"{abi} write failed: {r}"

    r = subprocess.run(cmd_prefix + ["--no-stdin", "read", "/virt/test.bin"], env=base_env, capture_output=True, timeout=15)
    assert r.returncode == 0 and r.stdout == payload, f"{abi} read failed: {r}"

    bad_env = dict(base_env, NUXORA_SHIZUKU_TOKEN="deadbeef")
    r = subprocess.run(cmd_prefix + ["--quiet-unauth", "--no-stdin", "ping"], env=bad_env, capture_output=True, timeout=15)
    assert r.returncode == 124, f"{abi} wrong-token expected 124, got {r.returncode}"

    no_env = {k: v for k, v in os.environ.items() if k not in ("NUXORA_SHIZUKU_PORT", "NUXORA_SHIZUKU_TOKEN")}
    r = subprocess.run(cmd_prefix + ["--quiet-unauth", "--no-stdin", "ping"], env=no_env, capture_output=True, timeout=15)
    assert r.returncode == 125, f"{abi} missing-env expected 125, got {r.returncode}"

    print(f"[E2E PASS] {abi}: ping, test-dir, exec, write/read 4KB binary, wrong-token(124), missing-env(125)")
finally:
    stop_evt.set()
    srv.close()
    th.join(timeout=2)
PYEOF

    tar -czf "$OUT_DIR/proot-${ABI}.tar.gz" -C "$ABI_STAGE" proot loader libtalloc.so.2 nuxora-shizuku
    ls -lh "$OUT_DIR/proot-${ABI}.tar.gz"
}

build_abi "arm64-v8a"   "aarch64-linux-android"   24
build_abi "armeabi-v7a" "armv7a-linux-androideabi" 24
build_abi "x86_64"      "x86_64-linux-android"    24
build_abi "x86"         "i686-linux-android"      24

echo "[Nuxora PRoot Build] All 4 ABIs built successfully!"

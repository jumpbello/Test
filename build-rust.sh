#!/usr/bin/env sh
# Kompilasi engine Rust untuk Android. Butuh rustup + Android NDK.
# ABIS="arm64-v8a x86_64" untuk memilih arsitektur.
set -eu
cd "$(dirname "$0")"
NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_LATEST_HOME:?set ANDROID_NDK_HOME ke folder NDK}}"
HOST="${NDK_HOST:-linux-x86_64}"   # macOS: NDK_HOST=darwin-x86_64
BIN="$NDK/toolchains/llvm/prebuilt/$HOST/bin"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$BIN/aarch64-linux-android26-clang"
export CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER="$BIN/x86_64-linux-android26-clang"
for abi in ${ABIS:-arm64-v8a}; do
    case "$abi" in
        arm64-v8a) target=aarch64-linux-android ;;
        x86_64) target=x86_64-linux-android ;;
        *) echo "ABI tidak dikenal: $abi" >&2; exit 1 ;;
    esac
    rustup target add "$target"
    cargo build --release --lib --target "$target" --manifest-path rust/Cargo.toml
    mkdir -p "app/src/main/jniLibs/$abi"
    cp "rust/target/$target/release/libsmoothcore.so" "app/src/main/jniLibs/$abi/"
done

#!/usr/bin/env sh
# Kompilasi engine Rust untuk Android arm64. Butuh rustup + Android NDK.
set -eu
cd "$(dirname "$0")"
NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_LATEST_HOME:?set ANDROID_NDK_HOME ke folder NDK}}"
HOST="${NDK_HOST:-linux-x86_64}"   # macOS: NDK_HOST=darwin-x86_64
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$NDK/toolchains/llvm/prebuilt/$HOST/bin/aarch64-linux-android26-clang"
rustup target add aarch64-linux-android
cargo build --release --lib --target aarch64-linux-android --manifest-path rust/Cargo.toml
mkdir -p app/src/main/jniLibs/arm64-v8a
cp rust/target/aarch64-linux-android/release/libsmoothcore.so app/src/main/jniLibs/arm64-v8a/

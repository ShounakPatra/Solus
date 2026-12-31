#!/usr/bin/env bash
set -euo pipefail
task_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
task_ndk="${1:?Android NDK directory required}"
task_output="${2:?JNI output directory required}"
case "$(uname -s)" in
  Linux) task_host=linux-x86_64 ;;
  Darwin) task_host=darwin-x86_64 ;;
  *) echo 'Use build-candle.ps1 on Windows' >&2; exit 1 ;;
esac
task_bin="$task_ndk/toolchains/llvm/prebuilt/$task_host/bin"
task_abis="${SOLUS_TARGET_ABIS:-arm64-v8a}"
export CARGO_BUILD_JOBS=4
task_cargo_home="${CARGO_HOME:-$HOME/.cargo}"
export PATH="$task_cargo_home/bin:$PATH"
export RUSTUP_TOOLCHAIN="${RUSTUP_TOOLCHAIN:-1.90.0}"
export RUSTFLAGS="${RUSTFLAGS:-} --remap-path-prefix=$task_root=/solus --remap-path-prefix=$task_cargo_home=/cargo"

IFS=',' read -r -a abi_list <<< "$task_abis"
for raw_abi in "${abi_list[@]}"; do
  abi="$(echo "$raw_abi" | tr -d '[:space:]')"
  case "$abi" in
    arm64-v8a)
      target="aarch64-linux-android"
      clang_bin="$task_bin/aarch64-linux-android28-clang"
      export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$clang_bin"
      export CC_aarch64_linux_android="$clang_bin"
      export AR_aarch64_linux_android="$task_bin/llvm-ar"
      export CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS="${CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS:-} -C link-arg=-Wl,-z,max-page-size=16384"
      export CFLAGS_aarch64_linux_android="${CFLAGS_aarch64_linux_android:-} -ffile-prefix-map=$task_root=/solus -ffile-prefix-map=$task_cargo_home=/cargo"
      ;;
    x86_64)
      target="x86_64-linux-android"
      clang_bin="$task_bin/x86_64-linux-android30-clang"
      export CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER="$clang_bin"
      export CC_x86_64_linux_android="$clang_bin"
      export AR_x86_64_linux_android="$task_bin/llvm-ar"
      export CARGO_TARGET_X86_64_LINUX_ANDROID_RUSTFLAGS="${CARGO_TARGET_X86_64_LINUX_ANDROID_RUSTFLAGS:-} -C link-arg=-Wl,-z,max-page-size=16384"
      export CFLAGS_x86_64_linux_android="${CFLAGS_x86_64_linux_android:-} -ffile-prefix-map=$task_root=/solus -ffile-prefix-map=$task_cargo_home=/cargo"
      ;;
    *)
      echo "Unsupported SOLUS_TARGET_ABIS entry: $abi (supported: arm64-v8a, x86_64)" >&2
      exit 1
      ;;
  esac
  cargo build --workspace --locked --manifest-path "$task_root/app/src/main/rust/Cargo.toml" --target "$target" --release
  mkdir -p -- "$task_output/$abi"
  for lib in libsolus_candle.so librag_rs.so libai_rs.so; do
    cp -- "$task_root/app/src/main/rust/target/$target/release/$lib" "$task_output/$abi/"
  done
done

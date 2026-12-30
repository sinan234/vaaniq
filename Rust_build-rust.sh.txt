#!/usr/bin/env bash
# Builds the Rust vaaniq-core static library for the current Xcode
# platform and places it where the linker expects it:
#   Rust/build/<CONFIGURATION>-<PLATFORM>/libvaaniq_core.a
#
# Called automatically by an Xcode Run Script build phase, and by CI.
# Requires: rustup with the iOS targets:
#   rustup target add aarch64-apple-ios aarch64-apple-ios-sim
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CRATE_DIR="$SCRIPT_DIR/vaaniq-core"

# Xcode sets PLATFORM_NAME / CONFIGURATION; defaults make the script
# usable standalone (device release build).
PLATFORM_NAME="${PLATFORM_NAME:-iphoneos}"
CONFIGURATION="${CONFIGURATION:-Release}"

case "$PLATFORM_NAME" in
  iphoneos)        TARGET="aarch64-apple-ios" ;;
  iphonesimulator) TARGET="aarch64-apple-ios-sim" ;;
  *) echo "error: unsupported PLATFORM_NAME=$PLATFORM_NAME" >&2; exit 1 ;;
esac

if [[ "$CONFIGURATION" == "Debug" ]]; then
  PROFILE_DIR="debug"
  CARGO_FLAGS=()
else
  PROFILE_DIR="release"
  CARGO_FLAGS=(--release)
fi

if ! command -v cargo >/dev/null 2>&1; then
  echo "error: cargo not found. Install Rust: https://rustup.rs then run:" >&2
  echo "  rustup target add aarch64-apple-ios aarch64-apple-ios-sim" >&2
  exit 1
fi

# Make sure the target is installed (no-op if it already is).
if command -v rustup >/dev/null 2>&1; then
  rustup target add "$TARGET" >/dev/null 2>&1 || true
fi

# Pin the deployment target so the Rust objects match the Swift app.
export IPHONEOS_DEPLOYMENT_TARGET="${IPHONEOS_DEPLOYMENT_TARGET:-17.0}"

cd "$CRATE_DIR"
cargo build --target "$TARGET" ${CARGO_FLAGS[@]+"${CARGO_FLAGS[@]}"}

OUT_DIR="$SCRIPT_DIR/build/${CONFIGURATION}-${PLATFORM_NAME}"
mkdir -p "$OUT_DIR"
cp "target/${TARGET}/${PROFILE_DIR}/libvaaniq_core.a" "$OUT_DIR/libvaaniq_core.a"
echo "vaaniq-core: $OUT_DIR/libvaaniq_core.a"

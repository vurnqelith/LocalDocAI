#!/usr/bin/env bash
set -euo pipefail

# Clones llama.cpp at a pinned, tested release tag for building liblocaldoc_llama.so.
LLAMA_TAG="${LLAMA_TAG:-b13843}"
TARGET_DIR="$(cd "$(dirname "$0")/.." && pwd)/app/src/main/cpp/llama.cpp"

if [ -d "$TARGET_DIR/.git" ]; then
    echo "llama.cpp already present at $TARGET_DIR"
    git -C "$TARGET_DIR" status -s
    exit 0
fi

echo "Cloning ggml-org/llama.cpp ($LLAMA_TAG) into $TARGET_DIR ..."
git clone --depth 1 --branch "$LLAMA_TAG" https://github.com/ggml-org/llama.cpp.git "$TARGET_DIR"
echo "Done. Android Gradle will now compile liblocaldoc_llama.so automatically."

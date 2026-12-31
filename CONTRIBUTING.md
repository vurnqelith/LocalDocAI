# Contributing to LocalDoc AI

Thank you for helping improve **LocalDoc AI**! This project is committed to staying offline-first by default, open-source, free of ads/paywalls, and fast on 6 GB RAM Android devices.

## Ground Rules
- **Offline-by-default strictly enforced:** Network access (`android.permission.INTERNET`, added in v1.3.0) must remain strictly gated behind **Settings → Online Web Tools (OFF by default)** with zero sockets opened while OFF. Do not add cloud LLMs, API keys, telemetry, or analytics.
- **6 GB RAM budget:** Keep allocations bounded (`LLAMA_LOAD_MODE_MMAP` weights without mlock, recycle PDF/OCR bitmaps immediately, avoid heavy desktop libraries).
- **No proprietary SDKs:** Use only free, open-source libraries.

## Local Setup
1. Fork and clone the repository.
2. Run `./scripts/setup_llama_cpp.sh` if modifying `app/src/main/cpp/`.
3. Verify changes with:
   ```bash
   ./gradlew testDebugUnitTest lintDebug assembleDebug
   ```
4. Open a pull request describing your change and test results.

## Good First Areas
- Additional document formats (e.g., RTF, ODT)
- Extra offline ML Kit OCR scripts (e.g., Devanagari, CJK, Korean)
- Quantized KV cache options in `llama_jni.cpp`
- More unit & instrumented Compose UI tests

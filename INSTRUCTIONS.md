# LocalDoc AI — Setup & User Instructions

**LocalDoc AI** is an offline-first Android Document & E-Book AI Assistant built with Kotlin, Jetpack Compose (Material 3), Clean Architecture (MVVM), Room, WorkManager, PdfBox-Android, Google ML Kit offline OCR, ONNX Runtime Mobile, and `llama.cpp` (JNI/NDK), tuned specifically for devices with **6 GB RAM** (with automatic low-free-RAM protection).

- **Zero cloud LLMs, zero API keys, zero ads, zero subscriptions**
- **Offline by default:** `Online Web Tools` is strictly **OFF by default** in Settings. Zero network sockets are opened unless you turn it ON.
- **Minimum Android version:** Android 8.0 (API 26) | **Target SDK:** 34 | **Version:** `1.4.0`
- **Native Engine:** `llama.cpp` **`b13843`** (Dec 2026) — supports **Qwen3, Qwen3.5, Gemma 3/4, SmolLM3, Llama 3.2/4, LFM2/2.5, Phi-3/4, Mistral, MiniCPM**, and more.

### What's New in v1.4.0
- **Upgraded `llama.cpp` Engine (`b4920` → `b13843`):** Run modern compact models like **`Qwen3-0.6B` (~397 MB)**, **`Qwen3.5-0.8B`**, **`SmolLM3`**, **`LFM2.5`**, and **`Gemma 4`** right inside LocalDoc AI.
- **Future-Proof One-Click Rebuilds:** When a brand-new GGUF architecture releases in the future, open **GitHub → Actions → Build Android APK (with llama.cpp) → Run workflow**, type the new `llama.cpp` tag (e.g., `b14500` or `master`) in **`llama_cpp_ref`**, and click **Run workflow** — no coding needed.
- **Labeled GitHub Releases:** Download ready-to-install APKs straight from the **Releases** tab.

### Features from v1.3.0
- **Opt-In Online Web Tools (OFF by default):** Enable **Settings → Internet & Agentic Tools → Online Web Tools** for free **DuckDuckGo / Wikipedia search** and **public webpage reading** (no API keys required, SSRF-protected). Turn it OFF anytime to stay 100% offline.
- **Agentic Tools in General Chat:** Built-in local tools (**Calculator**, **Current Date & Time**, **List Library**, **Search Library**) plus optional **Web Search** and **Read Webpage** when online tools are enabled, with fast-path shortcuts for math, time, and URLs.
- **Safe Phone Folder Organizer:** Tap the folder-move icon in the Library top bar (or in Settings) to pick any folder via Android's Storage Access Framework (`OpenDocumentTree`), preview proposed subfolders, optionally ask your local `.gguf` model to refine names, confirm before moving, and **Undo** anytime. Nothing is ever deleted and no broad storage permission is required.

---

## 1. Fastest Way to Get the Ready-to-Install APK (No Coding Needed)

- **Recommended:** Open the repository's **Releases** page on GitHub and download `LocalDocAI-v1.4.0-debug.apk` directly.
- **Latest CI build / Future `llama.cpp` upgrades:** Open **Actions → Build Android APK (with llama.cpp)**, download **`LocalDocAI-debug-apk`** from **Artifacts**, unzip it, and tap `app-debug.apk` (enable **Install unknown apps** if prompted).

---

## 2. Building Locally in Android Studio / CLI

### Prerequisites
- Android Studio Ladybug (or newer) or JDK 17–21 + Android SDK 34
- Android NDK (`ndk;26.3.11579264` or newer) and CMake `3.22.1`
- `git` (to fetch `llama.cpp`)

### Steps
```bash
# 1. Clone the repository
git clone https://github.com/vurnqelith/LocalDocAI.git
cd LocalDocAI

# 2. Fetch pinned llama.cpp (tag b13843)
chmod +x scripts/setup_llama_cpp.sh
./scripts/setup_llama_cpp.sh

# 3. Build APK with native liblocaldoc_llama.so + run unit tests
./gradlew testDebugUnitTest assembleDebug
```

The built APK will be at:
```
app/build/outputs/apk/debug/app-debug.apk
```

> **Tip:** To build without Android NDK (Kotlin/Compose UI + parsers only, no LLM inference), simply skip step 2 and run `./gradlew assembleDebug`. The app launches cleanly without crashing and displays a status notice in **Models**.

---

## 3. Importing a Local LLM (`.gguf` Model)

1. Download any open-weight quantized `.gguf` chat model to your phone's storage (for example from Hugging Face).
2. **Recommended models by available free RAM (check the live RAM badge in the app):**
   - **Low free RAM (0.6 – 1.2 GB free):**
     - `SmolLM2-360M-Instruct` (`Q4_K_M`, ~270 MB) — runs almost everywhere
     - `Qwen2.5-0.5B-Instruct` (`Q4_K_M`, ~400 MB) — best tiny general chat model
   - **Moderate free RAM (1.2 – 2.2 GB free):**
     - `Llama-3.2-1B-Instruct` (`Q4_K_M`, ~770 MB) — light & responsive
     - `Qwen2.5-1.5B-Instruct` (`Q4_K_M`, ~1.0 GB) — great balance of speed & quality
   - **Plenty of free RAM (2.5+ GB free on 6 GB+ phones):**
     - `Gemma-2-2B-it` (`Q4_K_M`, ~1.6 GB) or `Llama-3.2-3B-Instruct` (`Q4_K_M`, ~2.0 GB)
   > **Automatic Low-RAM Protection:** When free RAM drops below 2.2 GB (or 1.2 GB), LocalDoc AI automatically lowers context window (`1024` / `512`), batch size (`64`), thread count (`2–3`), and switches to a quantized **`Q8_0` KV cache** with `LLAMA_LOAD_MODE_MMAP` (no mlock). Startup auto-load is also skipped after tight RAM or any interrupted load so the app never gets stuck crash-looping.
3. Open **LocalDoc AI → Models → Import .gguf**.
4. Pick the `.gguf` file via Android's file picker. LocalDoc AI automatically:
   - Reads the GGUF header (architecture, quantization, parameter count, context length)
   - Shows a **RAM Safety Warning** if the file exceeds **2.8 GB**
   - Streams weights using `LLAMA_LOAD_MODE_MMAP` (without mlock) so Android's Low Memory Killer does not terminate the app
   - Auto-detects the embedded chat template (`llama_model_chat_template`) for Llama, Qwen, Gemma, Phi, and Mistral automatically

---

## 4. Optional: Enabling Neural Embeddings (`all-MiniLM-L6-v2` ONNX)

Out of the box, the app runs a deterministic **384-d lexical feature-hashing fallback** so search and Q&A work immediately offline with zero extra downloads.

To upgrade to neural semantic vector search using **ONNX Runtime Mobile**:
1. Download quantized **`all-MiniLM-L6-v2.onnx`** (~23 MB) and its matching **`vocab.txt`**.
2. **Option A (in-app):** Open **Models → RAG Embedding Model** → tap **Import .onnx** and **Import vocab**, then tap **Re-index Library with ONNX**.
3. **Option B (bundle into APK before building):** Place both files at:
   - `app/src/main/assets/models/all-MiniLM-L6-v2.onnx`
   - `app/src/main/assets/models/vocab.txt`

---

## 5. Using LocalDoc AI

- **General Chat (No Files)**
  - Tap **General Chat** right from the **Library** screen (or **Start General Chat** when your library is empty) to ask everyday questions offline without importing any documents.
  - Multi-turn conversations use a dedicated helpful assistant prompt with a sliding context window capped safely within the configured token limit.
  - Past General Chats are saved in Room history alongside Document Chats, with **Rename**, **Delete**, **Copy**, **New Chat**, and **Markdown/PDF export**.
- **Library Screen**
  - Tap **Import** to add `.pdf` (digital or scanned), `.epub`, `.docx`, `.txt`, `.md`, `.csv`, or `.html` files.
  - Indexing runs in the background via `WorkManager` with a foreground notification, progress bar, and **Cancel** button.
  - Scanned PDF pages automatically trigger bundled offline **Google ML Kit Text Recognition OCR**.
  - **Long-press** multiple documents to select them and launch **Multi-Document Chat**.
- **Reader & AI Chat Screen**
  - **Phones:** Switch between **Reader** and **AI Chat** tabs.
  - **Tablets / Landscape:** Side-by-side split view.
  - **One-tap Map-Reduce Summaries:** Tap **TL;DR**, **Chapters**, or **Takeaways** to summarize even large books sequentially without overflowing the 2048-token context window.
  - **Clickable Citations:** Tap inline `[Page X]` / `[Chapter Y]` links or citation chips to open the exact source passage bottom sheet and jump straight to that page in the Reader.
  - **History & Export:** Tap the **History** icon for saved chat sessions, or **Download** to export as Markdown (`.md`) or PDF (`.pdf`).
- **Settings Screen**
  - Theme: **OLED Dark (`#000000`)**, **Light**, or **System**, plus Material You dynamic accent colors.
  - Context Window: `512`–`4096` (default `2048` for 6 GB RAM safety).
  - Temperature (`0.7`), Top-P (`0.9`), Repeat Penalty (`1.1`), CPU Threads (auto-detected performance cores), Max Output Tokens, and editable **System Prompt**.
  - Toggle automatic **KV cache clearing** on Android `onTrimMemory` events and **OCR fallback**.
- **Live RAM Monitor Badge**
  - Visible in the top app bar showing real-time used/total device RAM with green/amber/red status dot.

---

## 6. Troubleshooting

| Issue | Solution |
| --- | --- |
| "Native llama.cpp engine not linked" | Download the APK built by GitHub Actions, or run `./scripts/setup_llama_cpp.sh` with Android NDK installed and rebuild. |
| App closes or slows down on a large model | Use a `Q4_K_M` model ≤ **2.8 GB**, keep Context Window at `2048`, and leave **Auto-clear KV Cache** enabled. |
| Slow indexing on a scanned PDF | Scanned pages run offline OCR page-by-page; you can pause/cancel anytime from the notification or Library card. |
| No text extracted from a PDF | Make sure **Offline OCR Fallback for Scanned PDFs** is enabled in **Settings**. |
| Poor semantic search results | Import `all-MiniLM-L6-v2.onnx` + `vocab.txt` in **Models** and tap **Re-index Library with ONNX**. |

---

## 7. Running Tests & Lint

```bash
./gradlew testDebugUnitTest lintDebug
```

Key unit tests cover `RecursiveTextSplitter`, `VectorSearchEngine`, `WordPieceTokenizer`, `GgufMetadataParser`, Room `Converters`, `DocumentFormat` detection, `Formatters`, `TokenEstimator`, and the 2.8 GB RAM safety threshold.

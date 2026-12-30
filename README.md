# LocalDoc AI

100% offline-first Android Document & E-Book AI Assistant built with **Kotlin**, **Jetpack Compose (Material 3)**, **Clean Architecture (MVVM)**, **Room**, **WorkManager**, **PdfBox-Android**, **Google ML Kit Offline OCR**, **ONNX Runtime Mobile**, and **llama.cpp (JNI/NDK)** — strictly engineered for devices with **6GB RAM**.

- Zero cloud APIs, zero billing/paywalls, and **no `android.permission.INTERNET`** in `AndroidManifest.xml`.
- Target SDK: `34` | Min SDK: `26` | `android:largeHeap="true"`.

## Enabling the Native `llama.cpp` Engine

To compile `liblocaldoc_llama.so` (configured with `use_mmap = true`, `use_mlock = false`, automatic `llama_model_chat_template` detection, UTF-8 safe token streaming, and KV cache clearing):

```bash
chmod +x scripts/setup_llama_cpp.sh
./scripts/setup_llama_cpp.sh   # clones pinned llama.cpp tag b4920
./gradlew assembleDebug
```

Or pass `-PenableNativeBuild=true -PfetchLlamaCpp=true` to Gradle to fetch `llama.cpp` via CMake `FetchContent`.

## Optional: Bundling `all-MiniLM-L6-v2` ONNX Embeddings

Place the quantized model and WordPiece vocabulary in `app/src/main/assets/models/`:
- `app/src/main/assets/models/all-MiniLM-L6-v2.onnx`
- `app/src/main/assets/models/vocab.txt`

Alternatively, import both files at runtime inside **Model Manager → RAG Embedding Model**. When absent, the app transparently runs a deterministic 384-d lexical feature-hashing fallback so indexing and Q&A work immediately out of the box.

## Architecture Overview

- `app/src/main/cpp/`: `CMakeLists.txt`, `llama_jni.cpp`, and `gguf_inspector.cpp`
- `domain/`: Pure models, repository interfaces, `ImportDocumentUseCase`, `RagQueryUseCase`, and sequential `MapReduceSummarizeUseCase`
- `data/`: Room DB (`documents`, `document_pages`, `document_chunks` BLOB vectors, `local_models`, `chat_sessions`, `chat_messages`), DataStore Preferences, PDF+OCR / EPUB / DOCX / TXT / MD / CSV / HTML parsers, `RecursiveTextSplitter` (400 tokens / 80 overlap), `OnnxEmbeddingEngine`, `VectorSearchEngine`, `GgufMetadataParser`, `LlamaEngine`, and `DocumentIndexingWorker`
- `presentation/`: Material 3 OLED Dark / Light / Dynamic themes, live `RamMonitorBadge`, pure-Compose `MarkdownContent` (tables + clickable `[Page X]` / `[Chapter Y]` inline citations), `CitationBottomSheet`, `LibraryScreen`, responsive split/tabbed `ReaderChatScreen`, `ModelManagerScreen`, and `SettingsScreen`

&lt;div align=&quot;center&quot;&gt;

&lt;img src=&quot;https://github.com/user-attachments/assets/6d0fec0c-5f12-4c6d-83b4-9478065aca5b&quot; width=&quot;160&quot; alt=&quot;Solus logo&quot; /&gt;

# Solus

### The All-in-One Offline AI Studio for Android.

**ChatGPT-style Offline Voice · 512×512 Image Gen · NPU + Vulkan · Rust RAG · Free Local API · Zero Paywalls**

**v7.0.0 · Android 11+ · ARM64-v8a · 100% Free & Open Source**

&lt;p&gt;
  &lt;a href=&quot;https://github.com/ShounakPatra/Solus/releases/latest&quot; title=&quot;Download Solus from GitHub&quot;&gt;
    &lt;img src=&quot;https://raw.githubusercontent.com/ShounakPatra/Solus/main/docs/assets/download-solus-apk.svg?v=7.0.0&quot; alt=&quot;Download the signed Solus APK from GitHub&quot; width=&quot;300&quot; height=&quot;60&quot; /&gt;
  &lt;/a&gt;
&lt;/p&gt;

&lt;img src=&quot;docs/assets/google-play-coming-soon.svg&quot; alt=&quot;Coming soon on Google Play&quot; width=&quot;180&quot; height=&quot;53&quot; /&gt;

&lt;sub&gt;Get Solus from &lt;a href=&quot;https://github.com/ShounakPatra/Solus/releases/latest&quot;&gt;GitHub Releases&lt;/a&gt;.&lt;/sub&gt;

[](https://github.com/ShounakPatra/Solus/actions/workflows/android-ci.yml)



[](https://github.com/ShounakPatra/Solus/releases)

[Why Solus](#why-solus) · [Screenshots](#app-preview) · [Compare Apps](#how-solus-compares) · [Get Started](#get-started) · [Model Formats](#model-compatibility) · [Build from Source](#build-from-source)

&lt;/div&gt;

> [!TIP]
> **Everything works in Airplane Mode.** Zero accounts, zero analytics, zero cloud lock-in, and zero paywalled "Plus" features. Models are downloaded on demand inside the in-app **Model Manager** so the APK stays lean.

---

## App preview

&lt;p align=&quot;center&quot;&gt;
  &lt;img src=&quot;docs/screenshots/Screenshot_20261127-005851.jpg&quot; width=&quot;210&quot; alt=&quot;Solus chat home with Live Aurora background, telemetry capsule, and Hands-Free Voice launcher&quot; /&gt;
  &amp;nbsp;
  &lt;img src=&quot;docs/screenshots/Screenshot_20261127-005036.jpg&quot; width=&quot;210&quot; alt=&quot;Solus offline image generation in chat using MiniT2I B/16 Flow&quot; /&gt;
  &amp;nbsp;
  &lt;img src=&quot;docs/screenshots/Screenshot_20261127-004937.jpg&quot; width=&quot;210&quot; alt=&quot;Solus Hands-Free Offline Voice Mode with Silero VAD, Whisper STT, and TinyVoca TTS&quot; /&gt;
  &amp;nbsp;
  &lt;img src=&quot;docs/screenshots/Screenshot_20261127-005020.jpg&quot; width=&quot;210&quot; alt=&quot;Solus Settings with TinyVoca voice, Personas, Memory, and Agent tools&quot; /&gt;
&lt;/p&gt;

&lt;p align=&quot;center&quot;&gt;&lt;sub&gt;&lt;b&gt;Aurora Glass UI:&lt;/b&gt; Live Aurora home with real-time NPU/RAM/thermal HUD · Inline 512×512 offline image generation · Hands-Free Voice Mode (Silero VAD + Whisper + TinyVoca) · 74+ searchable on-device settings.&lt;/sub&gt;&lt;/p&gt;

---

## Why Solus

Most Android local LLM apps wrap a single runtime in a basic chat list — and lock voice mode or a local API server behind a subscription. **Solus** packs a full desktop-class, multi-engine AI stack into a native Kotlin + C++ + Rust Android app with every feature unlocked for free:

- **🎙️ ChatGPT-Style Hands-Free Offline Voice:** Talk naturally with zero internet. **Silero VAD** listens locally, **Whisper** transcribes on-device, **TinyVoca** neural TTS speaks back sentence-by-sentence with **audio-locked live word highlighting**, and speaking over Solus triggers instant **barge-in interruption**.
- **🎨 On-Device 512×512 Image Generation:** Generate images directly inside chat using compact ONNX flow models (like `MiniT2I B/16`) with seed control and gallery export — no cloud credits required.
- **⚡ Multi-Runtime + Hardware NPU & Vulkan:** Run **6 model formats** (`.gguf`, `.litertlm`, `.task`, `.onnx`, `.safetensors`, `.tflite`) across `llama.cpp` (Vulkan GPU + dynamic ARM CPU dispatch), **LiteRT-LM 0.19.1** (Qualcomm Hexagon & MediaTek NPU), **ONNX Runtime 1.31.1**, and our in-tree **Rust `solus_candle`** core.
- **🦀 Rust-Accelerated Offline RAG & Knowledge Bases:** Index PDFs, DOCX, and notes locally in seconds using our Rust JNI engine (`librag_rs.so`) + optional `7.5 MB` `potion-base-2M` embeddings, with collapsible **Sources** citations and persistent cross-chat Workspaces.
- **🔌 Free Local OpenAI-Compatible API Server:** Turn your phone into a private local AI server (`/v1/chat/completions` with SSE streaming, `/v1/models`, `/v1/embeddings`) for Obsidian, Termux, or LAN tools — localhost by default, optional bearer token for LAN, **no paid tier**.
- **🧠 Passive Template-Native Thinking & Autonomous Web Search:** Native `enable_thinking` toggle across GGUF, LiteRT-LM, ONNX, and Candle with collapsible reasoning blocks (`<think>`, `<|channel>thought`), optional DuckDuckGo web search, Personas, Memory, and zero-server shareable chat links.
- **✨ Aurora Glass UI Built for Speed:** Native Jetpack Compose + Haze `1.7.3` frosted glass, live hardware telemetry (`t/s`, context, NPU/GPU badge, RAM, temperature), LaTeX math rendering, and a ranked search bar indexing **74+ settings across 19 submenus**.

---

## How Solus compares

| Feature | **Solus v7.0.0** | PocketPal AI | AnythingLLM Mobile | AI Edge Gallery | MLC Chat |
| --- | :---: | :---: | :---: | :---: | :---: |
| **100% Free & All Features Unlocked** | ✅ Apache 2.0 | 💰 Plus sub for extras | 💰 Optional Cloud | ✅ Apache 2.0 | ✅ Apache 2.0 |
| **Hands-Free Offline Voice + Barge-In** | ✅ VAD + Whisper + TinyVoca | 💰 Paid Plus on Play | ❌ | ⚠️ Audio Scribe only | ❌ |
| **Sample-Exact Live Word Highlighting** | ✅ Duration-synced TTS | ❌ | ❌ | ❌ | ❌ |
| **Offline 512×512 Image Generation** | ✅ Inline in chat | ❌ | ❌ | ❌ | ❌ |
| **Local OpenAI-Compatible API Server** | ✅ Free (localhost / LAN) | 💰 Paid Plus | ❌ | ❌ | ❌ |
| **Qualcomm & MediaTek NPU Support** | ✅ LiteRT NPU + Vulkan | ✅ Snapdragon NPU | ❌ CPU (`llama.rn`) | ✅ LiteRT NPU | ⚠️ OpenCL GPU |
| **Multi-Format Local Runtimes** | ✅ **6 formats** (4 engines) | GGUF only | GGUF + Cloud APIs | LiteRT only | Compiled MLC only |
| **Offline PDF/DOCX RAG + Sources** | ✅ Rust + `potion-base-2M` | ❌ | ✅ Workspace RAG | ⚠️ Media search | ❌ |
| **Zero Telemetry & No Account** | ✅ 100% Zero Telemetry | ✅ Local-first | ⚠️ PostHog opt-out | ✅ Local | ✅ Local |

&lt;sub&gt;Publicly documented features as of late 2026 from [PocketPal AI](https://github.com/a-ghorbani/pocketpal-ai), [AnythingLLM Mobile](https://github.com/Mintplex-Labs/anythingllm-mobile), [AI Edge Gallery](https://github.com/google-ai-edge/gallery), and [MLC LLM](https://github.com/mlc-ai/mlc-llm). Features and pricing can change; check each project's latest release.&lt;/sub&gt;

---

## Get started in 60 seconds

1. **Install** the [signed APK](https://github.com/ShounakPatra/Solus/releases/latest) (**Android 11+**, **ARM64-v8a**). Verify integrity with the matching `.sha256` checksum in release assets.
2. **Download a model** inside **Models** (try **Gemma 3 270M** for instant low-RAM testing, **Llama 3.2 1B / Qwen3.5 4B** for daily chat, or **Gemma 4 E2B IT** for vision & audio) — or tap **+ Add model** to import any Hugging Face repo, direct URL, or local phone file.
3. **Start chatting, talking, or generating:**
   - Tap the **voice orb** for hands-free offline voice mode (downloads Silero VAD, Whisper, and TinyVoca on demand).
   - Tap **+ → Files (RAG)** to query PDFs and DOCX files offline.
   - Enable the **Local API Server** in Settings to connect external tools over `127.0.0.1` or LAN.

&lt;sub&gt;Existing installs update in place without losing chats (back up important chats first under **Settings → Backup and import**). Model weights are stored separately and excluded from workspace backups.&lt;/sub&gt;

---

## Model compatibility

| Format | Native Engine | Typical Use |
| --- | --- | --- |
| **`.gguf`** | `llama.cpp` (Vulkan GPU + runtime ARMv8.0 / ARMv8.2 `dotprod+fp16` CPU dispatch) | Best universal chat, coding, reasoning & vision (`mmproj`) |
| **`.litertlm`** | LiteRT-LM **0.19.1** (Qualcomm/MediaTek NPU, GPU, CPU) | Fast hardware-accelerated Gemma 3 / Gemma 4 multimodal |
| **`.task`** | MediaPipe GenAI | Packaged lightweight mobile LLMs |
| **`.onnx`** | ONNX Runtime **1.31.1** (XNNPACK / CPU) | `MiniT2I` 512×512 image gen, `TinyVoca` TTS, `Silero VAD`, `Whisper`, `potion-base-2M` RAG |
| **`.safetensors`** | In-tree Rust **Candle** (`solus_candle`, `candle-core` 0.9.1) | Memory-safe portable text, Whisper & media adapters |
| **`.tflite`** | LiteRT / TensorFlow Lite | Compact on-device graph models |

&lt;details&gt;
&lt;summary&gt;&lt;b&gt;Detailed compatibility notes, import methods &amp;amp; privacy guarantees&lt;/b&gt;&lt;/summary&gt;

### Import Methods
- **Hugging Face / URL:** Paste any repository, folder, or file link. Solus resolves immutable revisions, pulls required companion files (`.onnx.data`, tokenizers, configs), and checks compatibility before downloading full weights.
- **Phone files:** Import directly from local storage or `.zip` / `.solusmodel` bundles. Use **Relink files** if you move external files later.

### Technical Notes
- A file extension alone does not guarantee compatibility; architecture adapters and tensor contracts must match the export.
- SafeTensors adapters cover dense GPT-2, Qwen2/2.5, Llama, Mistral, Gemma, Phi, and Phi-3 layouts (and can require more RAM than disk size when loaded in FP32).
- Text-based PDF and DOCX files work out of the box; scanned image-only PDFs require OCR or a Vision model.
- See [portable-model contracts](https://www.google.com/search?q=docs/portable-models.md) and [llama.cpp integration notes](https://www.google.com/search?q=docs/llama-upstream.md) for deep runtime details.

### Privacy & Security
- **Zero telemetry:** Solus never uploads conversations, documents, voice recordings, or crash reports automatically.
- **Explicit network boundaries:** Network access is used only when you trigger model downloads, optional web search, update checks, or explicitly enable LAN mode on the local API server (protected by a generated bearer token).
- **Encrypted credentials:** Hugging Face tokens are stored with Android Keystore encryption and excluded from backups. Read [SECURITY.md](SECURITY.md) for full details.

&lt;/details&gt;

---

## Build from source







Solus is built with **Kotlin 2.4.21** (Jetpack Compose + Haze `1.7.3` + `latexRenderer` `1.8.0`), **Rust** (in-tree Cargo workspace: `solus_candle`, `solus-rag-rs`, `solus-ai-rs`), and **C/C++** (`llama.cpp` + `GGML_VULKAN`), using **Gradle 9.9.2**, **Android SDK 37**, **NDK 28.2.13676358**, and **CMake 3.22.1**.

```bash
git clone https://github.com/ShounakPatra/Solus.git
cd Solus
rustup target add aarch64-linux-android

./gradlew testDebugUnitTest
./gradlew lintDebug
./gradlew assembleDebug
```

On Windows, use `.\gradlew.bat` (see [tools/prepare-native-tools.ps1](https://www.google.com/search?q=tools/prepare-native-tools.ps1) and [tools/build-candle.ps1](https://www.google.com/search?q=tools/build-candle.ps1)). For a signed release build with your local `keystore.properties`:

```bash
./gradlew assembleRelease
```

---

&lt;div align=&quot;center&quot;&gt;

**If Solus is useful to you, consider giving the repo a ⭐ — it helps more people discover private, 100% free offline AI on Android.**

Licensed under [Apache 2.0](https://www.google.com/search?q=LICENSE) · Built by [Shounak Patra](https://github.com/ShounakPatra)

&lt;/div&gt;

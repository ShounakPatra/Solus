<div align="center">

<img src="https://github.com/user-attachments/assets/6d0fec0c-5f12-4c6d-83b4-9478065aca5b" width="160" alt="Solus logo" />

# Solus

### The All-in-One Offline AI Studio for Android.

**ChatGPT-style Offline Voice · 512×512 Image Gen · NPU + Vulkan · Rust RAG · Free Local API · Zero Paywalls**

**v7.26.0 · Android 11+ · ARM64-v8a · 100% Free & Open Source**

<p>
  <a href="https://github.com/ShounakPatra/Solus/releases/download/v7.2.0/app-release.apk" title="Download latest signed Solus APK from GitHub">
    <img src="docs/assets/download-solus-apk.svg" alt="Download the signed Solus APK from GitHub" width="300" height="60" />
  </a>
</p>

<img src="docs/assets/google-play-coming-soon.svg" alt="Coming soon on Google Play" width="180" height="53" />

<sub>Source is at v7.26.0. Latest published signed APK on <a href="https://github.com/ShounakPatra/Solus/releases/tag/v7.2.0">GitHub Releases</a> is v7.2.0.</sub>

<p>
  <a href="https://github.com/ShounakPatra/Solus/actions/workflows/android-ci.yml"><img src="https://github.com/ShounakPatra/Solus/actions/workflows/android-ci.yml/badge.svg" alt="Android CI" /></a>
  <a href="https://github.com/ShounakPatra/Solus/actions/workflows/native-deps-drift.yml"><img src="https://github.com/ShounakPatra/Solus/actions/workflows/native-deps-drift.yml/badge.svg" alt="Native Deps" /></a>
  <a href="https://github.com/ShounakPatra/Solus/releases"><img src="https://img.shields.io/badge/version-v7.26.0-0EA5E9?style=flat-square" alt="Version v7.26.0" /></a>
  <img src="https://img.shields.io/badge/Android-11%2B%20(API%2030%E2%80%9337)-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 11+ (API 30-37)" />
  <img src="https://img.shields.io/badge/ABI-arm64--v8a-22C55E?style=flat-square" alt="ABI arm64-v8a" />
  <img src="https://img.shields.io/badge/16KB_Page_Size-Compliant-06B6D4?style=flat-square" alt="16KB Page Size Compliant" />
  <img src="https://img.shields.io/badge/Telemetry-Zero-10B981?style=flat-square" alt="Zero Telemetry" />
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache_2.0-A970FF?style=flat-square" alt="Apache 2.0 License" /></a>
  <a href="https://github.com/ShounakPatra/Solus/releases"><img src="https://img.shields.io/github/downloads/ShounakPatra/Solus/total?style=flat-square&label=Downloads&color=14B8A6" alt="Total downloads" /></a>
  <a href="https://github.com/ShounakPatra/Solus/stargazers"><img src="https://img.shields.io/github/stars/ShounakPatra/Solus?style=flat-square&color=F59E0B" alt="GitHub Stars" /></a>
</p>

[What's New](#whats-new-in-v7260) · [Why Solus](#why-solus) · [Screenshots](#app-preview) · [Compare Apps](#how-solus-compares) · [Get Started](#get-started-in-60-seconds) · [Model Formats](#model-compatibility) · [Build from Source](#build-from-source)

</div>

> [!TIP]
> **Everything works in Airplane Mode.** Zero accounts, zero analytics, zero cloud lock-in, and zero paywalled "Plus" features. Models are downloaded on demand inside the in-app **Model Manager** so the APK stays lean.

---

## What's New in v7.26.0

*Changes since v7.2.0:*

- **Deep LiteRT-LM Speed Optimizations:** Reused the real conversation with `prefillPrefaceOnInit` instead of a throwaway warmup conversation, persisted `RuntimeSpeedTuner` receipts across rebuilds, compacted tool schemas, defaulted `warmupAfterLoading = false`, moved cache cleanup off the critical load/close path, and added an O(1) fast path in `LiteRtStreamAdapter` — plus expanded pre-generation wait messages and blank-answer recovery after `web_search`.
- **Syntax-Highlighted Code Blocks & Clickable Links:** Shared Aurora Glass `SolusCodeBlock` across Chat, Image Gen, and Markdown previews with auto-detection and syntax highlighting across **35+ languages** (**JavaScript, TypeScript, Bash, Shell, CMD, PowerShell, Rust**, Python, Kotlin, etc.), plus tilde (`~~~`) & multi-backtick fences. Bare domains (`example.com`), `www.` links, URLs, and inline-code domains (`` `example.com` ``) now open safely in your browser.
- **Live Hugging Face Download Badges & Repository Files Viewer:** Queued repo files show live **`Downloading • XX%`** (spinner + progress bar) and **`Paused`** badges, and downloaded companion files persist inside a collapsible **Repository Files** drawer with an instant full-screen Aurora Glass viewer (virtualized scrolling, long-tap multi-line selection, Copy, HF Repo link, and Open with).
- **Aurora Glass Update Available Dialog & Quiet Reminders:** Blurred glass update dialog with full Markdown, links, tables, and images — update notifications are throttled to once every 3 days instead of firing on every app open.
- **Multi-Select Chat Deletion & Opt-In Tools/Skills:** Batch-delete multiple text or vision chats from the History sidebar; **Tool calling** and all **Skills** now default to **OFF** (enabling any skill turns Tool calling on; turning Tool calling off clears all skills).
- **Security, Stability & Compatibility Polish:** `ModelSecurityPrecheck` for local & HF imports, smoothed average ETAs (`DownloadSpeedSmoother`), friendly network errors, fixed `"Loading model…"` / backend-switch indicators, hallucinated date/time placeholder suppression, `serde_json 1.0.157` + `llama.cpp` dependency security updates, cold-start-only splash, real Telegram icon in About Solus, and a 68-file Kotlin/Rust/C++ stability audit.

<sub>Full release notes are in [`docs/releases/v7.26.0.md`](docs/releases/v7.26.0.md); previous releases (including `v7.2.0`) are archived in [`CHANGELOG.md`](CHANGELOG.md) and [`docs/releases/`](docs/releases/).</sub>

---

## App preview

<p align="center">
  <img src="docs/screenshots/Screenshot_20261127-005851.jpg" width="210" alt="Solus chat home with Live Aurora background, telemetry capsule, and Hands-Free Voice launcher" />
  &nbsp;
  <img src="docs/screenshots/Screenshot_20261127-005036.jpg" width="210" alt="Solus offline image generation in chat using MiniT2I B/16 Flow" />
  &nbsp;
  <img src="docs/screenshots/Screenshot_20261127-004937.jpg" width="210" alt="Solus Hands-Free Offline Voice Mode with Silero VAD, Whisper STT, and TinyVoca TTS" />
  &nbsp;
  <img src="docs/screenshots/Screenshot_20261127-005020.jpg" width="210" alt="Solus Settings with TinyVoca voice, Personas, Memory, and Agent tools" />
</p>

<p align="center"><sub><b>Aurora Glass UI:</b> Live Aurora home with real-time NPU/RAM/thermal HUD · Inline 512×512 offline image generation · Hands-Free Voice Mode (Silero VAD + Whisper + TinyVoca) · 74+ searchable on-device settings.</sub></p>

---

## Why Solus

Most Android local LLM apps wrap a single runtime in a basic chat list — and lock voice mode or a local API server behind a subscription. **Solus** packs a full desktop-class, multi-engine AI stack into a native Kotlin + C++ + Rust Android app with every feature unlocked for free:

- **🎙️ ChatGPT-Style Hands-Free Offline Voice:** Talk naturally with zero internet. **Silero VAD** listens locally, **Whisper** transcribes on-device, **TinyVoca** neural TTS speaks back sentence-by-sentence with **audio-locked live word highlighting**, and speaking over Solus triggers instant **barge-in interruption**.
- **🎨 On-Device 512×512 Image Generation:** Generate images directly inside chat using compact ONNX flow models (like `MiniT2I B/16`) with seed control and gallery export — no cloud credits required.
- **⚡ Multi-Runtime + Hardware NPU & Vulkan:** Run **6 model formats** (`.gguf`, `.litertlm`, `.task`, `.onnx`, `.safetensors`, `.tflite`) across `llama.cpp` (Vulkan GPU + dynamic ARM CPU dispatch), **LiteRT-LM 0.20.1** (Qualcomm Hexagon & MediaTek NPU), **ONNX Runtime**, and our in-tree **Rust `solus_candle`** core.
- **🦀 Rust-Accelerated Offline RAG & Knowledge Bases:** Index PDFs, DOCX, and notes locally in seconds using our Rust JNI engine (`librag_rs.so`) + optional `7.5 MB` `potion-base-2M` embeddings, with collapsible **Sources** citations and persistent cross-chat Workspaces.
- **🔌 Free Local OpenAI-Compatible API Server:** Turn your phone into a private local AI server (`/v1/chat/completions` with SSE streaming, `/v1/models`, `/v1/embeddings`) for Obsidian, Termux, or LAN tools — localhost by default, optional bearer token for LAN, **no paid tier**.
- **🧠 Passive Template-Native Thinking & Autonomous Web Search:** Native `enable_thinking` toggle across GGUF, LiteRT-LM, ONNX, and Candle with collapsible reasoning blocks (`<think>`, `<|channel>thought`), optional DuckDuckGo web search, Personas, Memory, and zero-server shareable chat links.
- **✨ Aurora Glass UI Built for Speed:** Native Jetpack Compose + Haze `1.7.3` frosted glass, live hardware telemetry (`t/s`, context, NPU/GPU badge, RAM, temperature), LaTeX math rendering, and a ranked search bar indexing **74+ settings across 19 submenus**.

---

## How Solus compares

| Feature | **Solus v7.26.0** | PocketPal AI | AnythingLLM Mobile | AI Edge Gallery | MLC Chat |
| --- | :---: | :---: | :---: | :---: | :---: |
| **100% Free & All Features Unlocked** | ✅ 100% Free (No paywall) | 💰 Optional Plus tier | 💰 Optional Cloud sync | ✅ 100% Free | ✅ 100% Free |
| **Hands-Free Offline Voice + Barge-In** | ✅ VAD + Whisper + TinyVoca | ✅ Hands-free voice & Whisper (some extras in Plus) | ❌ | ⚠️ Audio Scribe (STT) | ❌ |
| **Sample-Exact Live Word Highlighting** | ✅ Duration-synced TTS | ❌ | ❌ | ❌ | ❌ |
| **Offline 512×512 Image Generation** | ✅ Inline in chat | ❌ | ❌ | ❌ | ❌ |
| **Local OpenAI-Compatible API Server** | ✅ Free (localhost / LAN) | ✅ Local API server (PoC / Plus) | ❌ | ❌ | ❌ |
| **Hardware Acceleration** | ✅ LiteRT NPU (Hexagon & MediaTek) + Vulkan | ✅ Snapdragon NPU & OpenCL | ⚠️ CPU (`llama.rn`) | ✅ First-party LiteRT NPU & Tensor/TPU | ✅ OpenCL GPU (Adreno & Mali) |
| **Multi-Format Local Runtimes** | ✅ **6 formats** (4 engines) | GGUF (`llama.cpp`) | GGUF + Cloud/Desktop sync | LiteRT only | Compiled MLC packages |
| **Offline Document RAG & Workspaces** | ✅ Rust + `potion-base-2M` (PDF/DOCX) | ❌ | ✅ On-device embeddings, vector search, reranking & multi-format | ⚠️ Media search | ❌ |
| **Zero Telemetry & No Account** | ✅ 100% Zero Telemetry | ✅ Local-first | ⚠️ Optional PostHog opt-out | ✅ Local | ✅ Local |

<sub>Publicly documented features as of late 2026 from [PocketPal AI](https://github.com/a-ghorbani/pocketpal-ai), [AnythingLLM Mobile](https://github.com/Mintplex-Labs/anythingllm-mobile), [AI Edge Gallery](https://github.com/google-ai-edge/gallery), and [MLC LLM](https://github.com/mlc-ai/mlc-llm). Features and pricing can change; check each project's latest release.</sub>

---

## Get started in 60 seconds

1. **Install** the [signed APK](https://github.com/ShounakPatra/Solus/releases/download/v7.2.0/app-release.apk) (**Android 11+**, **ARM64-v8a**). Verify integrity with the matching [`.sha256` checksum](https://github.com/ShounakPatra/Solus/releases/download/v7.2.0/app-release.apk.sha256) in [v7.2.0 release assets](https://github.com/ShounakPatra/Solus/releases/tag/v7.2.0).
2. **Download a model** inside **Models** (try **Gemma 3 270M** for instant low-RAM testing, **Llama 3.2 1B / Qwen3.5 4B** for daily chat, or **Gemma 4 E2B IT** for vision & audio) — or tap **+ Add model** to import any Hugging Face repo, direct URL, or local phone file.
3. **Start chatting, talking, or generating:**
   - Tap the **voice orb** for hands-free offline voice mode (downloads Silero VAD, Whisper, and TinyVoca on demand).
   - Tap **+ → Files (RAG)** to query PDFs and DOCX files offline.
   - Enable the **Local API Server** in Settings to connect external tools over `127.0.0.1` or LAN.

<sub>Existing installs update in place without losing chats (back up important chats first under **Settings → Backup and import**). Model weights are stored separately and excluded from workspace backups.</sub>

---

## Model compatibility

| Format | Native Engine | Typical Use |
| --- | --- | --- |
| **`.gguf`** | `llama.cpp` (Vulkan GPU + runtime ARMv8.0 / ARMv8.2 `dotprod+fp16` CPU dispatch) | Best universal chat, coding, reasoning & vision (`mmproj`) |
| **`.litertlm`** | LiteRT-LM **0.20.1** (Qualcomm/MediaTek NPU, GPU, CPU) | Fast hardware-accelerated Gemma 3 / Gemma 4 multimodal |
| **`.task`** | MediaPipe GenAI **0.10.35** | Packaged lightweight mobile LLMs |
| **`.onnx`** | ONNX Runtime (XNNPACK / CPU) | `MiniT2I` 512×512 image gen, `TinyVoca` TTS, `Silero VAD`, `Whisper`, `potion-base-2M` RAG |
| **`.safetensors`** | In-tree Rust **Candle** (`solus_candle`, `candle-core` 0.9.1) | Memory-safe portable text, Whisper & media adapters |
| **`.tflite`** | LiteRT / TensorFlow Lite | Compact on-device graph models |

<details>
<summary><b>Detailed compatibility notes, import methods &amp; privacy guarantees</b></summary>

### Import Methods
- **Hugging Face / URL:** Paste any repository, folder, or file link. Solus resolves immutable revisions, pulls required companion files (`.onnx.data`, tokenizers, configs), and checks compatibility before downloading full weights.
- **Phone files:** Import directly from local storage or `.zip` / `.solusmodel` bundles. Use **Relink files** if you move external files later.

### Technical Notes
- A file extension alone does not guarantee compatibility; architecture adapters and tensor contracts must match the export.
- SafeTensors adapters cover dense GPT-2, Qwen2/2.5, Llama, Mistral, Gemma, Phi, and Phi-3 layouts (and can require more RAM than disk size when loaded in FP32).
- Text-based PDF and DOCX files work out of the box; scanned image-only PDFs require OCR or a Vision model.
- See [portable-model contracts](docs/portable-models.md) and [llama.cpp integration notes](docs/llama-upstream.md) for deep runtime details.

### Privacy & Security
- **Zero telemetry:** Solus never uploads conversations, documents, voice recordings, or crash reports automatically.
- **Explicit network boundaries:** Network access is used only when you trigger model downloads, optional web search, update checks, or explicitly enable LAN mode on the local API server (protected by a generated bearer token).
- **Encrypted credentials:** Hugging Face tokens are stored with Android Keystore encryption and excluded from backups. Read [SECURITY.md](SECURITY.md) and our [Privacy Policy](https://shounakpatra.github.io/Solus/privacy-policy.html) for full details.

</details>

---

## Build from source

![Kotlin](https://img.shields.io/badge/Kotlin-2.5.0-7F52FF?style=flat-square&logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack_Compose-BOM_2026.06.01-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white)
![Rust](https://img.shields.io/badge/Rust-1.90.0-DEA584?style=flat-square&logo=rust&logoColor=white)
![C++17](https://img.shields.io/badge/C%2B%2B-17-00599C?style=flat-square&logo=cplusplus&logoColor=white)
![CMake](https://img.shields.io/badge/CMake-3.22.1-064F8C?style=flat-square&logo=cmake&logoColor=white)
![Gradle](https://img.shields.io/badge/Gradle-9.9.2-02303A?style=flat-square&logo=gradle&logoColor=white)
![AGP](https://img.shields.io/badge/AGP-9.5.3-3DDC84?style=flat-square&logo=android&logoColor=white)
![Python](https://img.shields.io/badge/Python-3.12-3776AB?style=flat-square&logo=python&logoColor=white)

Solus is built with **Kotlin 2.5.0** (AGP `9.5.3`, Jetpack Compose BOM `2026.06.01`, Haze `1.7.3`, `latexRenderer` `1.8.0`), **Rust 1.90.0** (in-tree Cargo workspace: `solus_candle`, `solus-rag-rs`, `solus-ai-rs`), and **C/C++17** (`llama.cpp` + `GGML_VULKAN` + `stable-diffusion.cpp` submodule), using **Gradle 9.9.2**, **Android SDK 37**, **NDK 28.2.13676358**, and **CMake 3.22.1**.

```bash
git clone https://github.com/ShounakPatra/Solus.git
cd Solus
git submodule update --init --depth 1
git -C app/src/main/cpp/third_party/stable-diffusion.cpp submodule update --init --depth 1 ggml
rustup target add aarch64-linux-android

./gradlew testDebugUnitTest
./gradlew lintDebug
./gradlew assembleDebug
```

If you need to re-fetch the pinned C++ submodules (`stable-diffusion.cpp` + nested `ggml`, and `vulkan-headers`) later, run the two `git submodule update` commands above (avoid cloning `thirdparty/cutlass`, which is unused and exceeds Windows' default path-length limit).

On Windows, use `.\gradlew.bat` (see [tools/prepare-native-tools.ps1](tools/prepare-native-tools.ps1) and [tools/build-candle.ps1](tools/build-candle.ps1)). For a signed release build with your local `keystore.properties`:

```bash
./gradlew assembleRelease
```

---

<div align="center">

**If Solus is useful to you, consider giving the repo a ⭐ — it helps more people discover private, 100% free offline AI on Android.**

### Contact & Maintainer

Built & maintained by **[Shounak Patra](https://github.com/ShounakPatra)**  
𝕏 [X (@shounakpatra)](https://x.com/shounakpatra) · ✈️ [Telegram](https://t.me/shounakpatra) · 🔒 [Privacy Policy](https://shounakpatra.github.io/Solus/privacy-policy.html) · 🐛 Bugs & Feature Requests: [GitHub Issues](https://github.com/ShounakPatra/Solus/issues)

Licensed under [Apache 2.0](LICENSE)

</div>

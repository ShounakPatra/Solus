<div align="center">

<img src="https://github.com/user-attachments/assets/6d0fec0c-5f12-4c6d-83b4-9478065aca5b" width="160" alt="Solus logo" />

# Solus

### The All-in-One Offline AI Studio for Android.

**ChatGPT-style Offline Voice · 512×512 Image Gen · NPU + Vulkan · Rust RAG · Free Local API · Zero Paywalls**

**v7.1.0 · Android 11+ · ARM64-v8a · 100% Free & Open Source**

<p>
  <a href="https://github.com/ShounakPatra/Solus/releases/download/v7.1.0/app-release.apk" title="Download Solus v7.1.0 APK from GitHub">
    <img src="docs/assets/download-solus-apk.svg" alt="Download the signed Solus APK from GitHub" width="300" height="60" />
  </a>
</p>

<img src="docs/assets/google-play-coming-soon.svg" alt="Coming soon on Google Play" width="180" height="53" />

<sub>Get Solus v7.1.0 from <a href="https://github.com/ShounakPatra/Solus/releases/tag/v7.1.0">GitHub Releases</a>.</sub>

<p>
  <a href="https://github.com/ShounakPatra/Solus/actions/workflows/android-ci.yml"><img src="https://github.com/ShounakPatra/Solus/actions/workflows/android-ci.yml/badge.svg" alt="Android CI" /></a>
  <a href="https://github.com/ShounakPatra/Solus/actions/workflows/native-deps-drift.yml"><img src="https://github.com/ShounakPatra/Solus/actions/workflows/native-deps-drift.yml/badge.svg" alt="Native Deps" /></a>
  <a href="https://github.com/ShounakPatra/Solus/releases/tag/v7.1.0"><img src="https://img.shields.io/badge/version-v7.1.0-0EA5E9?style=flat-square" alt="Version v7.1.0" /></a>
  <img src="https://img.shields.io/badge/Android-11%2B%20(API%2030%E2%80%9337)-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 11+ (API 30-37)" />
  <img src="https://img.shields.io/badge/ABI-arm64--v8a-22C55E?style=flat-square" alt="ABI arm64-v8a" />
  <img src="https://img.shields.io/badge/16KB_Page_Size-Compliant-06B6D4?style=flat-square" alt="16KB Page Size Compliant" />
  <img src="https://img.shields.io/badge/Telemetry-Zero-10B981?style=flat-square" alt="Zero Telemetry" />
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache_2.0-A970FF?style=flat-square" alt="Apache 2.0 License" /></a>
  <a href="https://github.com/ShounakPatra/Solus/releases"><img src="https://img.shields.io/github/downloads/ShounakPatra/Solus/total?style=flat-square&label=Downloads&color=14B8A6" alt="Total downloads" /></a>
  <a href="https://github.com/ShounakPatra/Solus/stargazers"><img src="https://img.shields.io/github/stars/ShounakPatra/Solus?style=flat-square&color=F59E0B" alt="GitHub Stars" /></a>
</p>

[What's New](#whats-new-in-v709) · [Advisor & Multilingual](#model-advisor-multilingual-voicerag--agent-tools-contribution-on-top-of-v709) · [Why Solus](#why-solus) · [Screenshots](#app-preview) · [Compare Apps](#how-solus-compares) · [Get Started](#get-started-in-60-seconds) · [Model Formats](#model-compatibility) · [Build from Source](#build-from-source)

</div>

> [!TIP]
> **Everything works in Airplane Mode.** Zero accounts, zero analytics, zero cloud lock-in, and zero paywalled "Plus" features. Models are downloaded on demand inside the in-app **Model Manager** so the APK stays lean.

---

## What's New in v7.1.0

- **Model Advisor, multilingual voice and RAG, vectorized memory and agent tools** (PR #95, details below).
- **Tidier Model Manager:** the Model Advisor card is collapsed by default and shows a one-line best pick; Hugging Face rows are two short lines with "Show more", and Hub searches only run while the card is open.
- **Automatic chat backup fixed:** it now actually runs when you leave the app (at most once a minute), never overwrites a backup with an empty history, and shows the last backup time under **Settings → Backup & Import**. After a reinstall, if Android blocks reading the old file, Solus says so and points to **Restore backup**.

---

## What's New in v7.0.9

- **Custom Animated GIF & Image Chat Backgrounds (#94):** Under **Settings → Appearance → Chat Background**, pick **Aurora**, **Custom Image**, or **Custom GIF** from local files with live **Dim** & **Blur** Aurora Glass sliders + reset pills, automatic low-RAM downsampling (`960 px` on 4 GB phones), and a **Pause animation when typing or generating** battery/RAM saver toggle.
- **Custom App Text Color (`Edit Colors`):** Under **Settings → Appearance → Visual Themes → App Text Color**, customize global app text color via an Aurora Glass HSV/Hex/RGB picker with 32 basic swatches, savable custom swatches (long-press to delete), and one-tap **Reset / Default** restore, alongside unified Aurora Glass sliders across **Chat defaults**.
- **Dizione v4 TinyVoca English Pronunciation & Normalization:** Ported upstream Dizione v4 normalization and morphology in pure offline Kotlin—speaking currencies (`$12.50`), decimals (`3.14`), dates, times, units (`24kHz`, `50km`), ordinals, contractions, voicing-aware plurals/`-ed`/`-ing`, silent-letter G2P fallback, vowel liaison, and context-aware homographs (`read`, `live`, `wind`, `present`), with validated `lexicon.tsv` + `homographs.json` downloads and user pronunciation overrides.
- **Sample-Locked Word Highlighting (Zero Mid-Sentence Drift):** Rebuilt `PlaybackClockTracker` to hold through startup HAL pre-roll and mid-sentence `getTimestamp == false` glitches, switched ONNX durations to `Double`-precision cumulative sums anchored to real PCM sample counts (plus leading-silence trim compensation), fixed early `awaitAudioTrackDrain` cutoffs, and kept expanded tokens mapped to exact UI highlight spans.
- **TinyVoca Auto-Pause & ANR Diagnostics Fix (#92):** Switching chats, opening a new chat, deleting the active chat, backgrounding, or exiting Solus stops active TinyVoca playback cleanly; Android ANR exits (`AnrTraceParser`) now extract main-thread state cleanly without mislabeling `libLiteRtClGlAccelerator.so` as a native crash (`docs/releases/v7.0.9.md`).

---

## Model Advisor, Multilingual Voice/RAG & Agent Tools (v7.1.0)

All of these are opt-in, keep the APK under the 80 MB budget (models are downloaded on demand), touch the network only on an explicit user action, and respect the existing RAM guards.

- **Model Advisor (Models tab):** Profiles the device (RAM, SoC, free storage) and scores catalog models with a fit level (Ideal / Works / Tight / Too big). Two Aurora Glass dropdowns pick the **Category** (Chat, Code, Vision, Multimodal, Image, Voice) and the **Style** (Instruct, Reasoning, Coder, Distill, Base, Abliterated, Heretic, Uncensored). With a Hugging Face token saved, a **From Hugging Face** section lists live Hub recommendations that are actually loadable by Solus (real GGUF variant sizes, quant tag, `mmproj` required for Vision/Multimodal) and opens them directly in **+ Add model → Hugging Face**.
- **Pre-download Security Check:** Before a model is downloaded, Solus inspects the repo metadata, file list and GGUF header (`GgufHeaderProbe`) and flags risky files (pickle formats such as `.pt`/`.pkl`/`.ckpt`, scripts or executables, and downloads whose size differs from the published one by more than 5%). An optional small on-device model (Gemma via LiteRT-LM/MediaPipe) explains the report in plain language.
- **Multilingual Whisper selector:** Voice mode is no longer limited to Whisper Tiny EN. Choose `whisper-base`, `whisper-small` (int8) or `whisper-large-v3-turbo` (q4, 128 mel bins) from `onnx-community`, force a language (e.g. Spanish), or **import a Whisper ONNX folder** from the phone. Downloads are pinned to a Hub commit and verified by SHA-256.
- **More read-aloud AIs and voices:** The Voice & Speech screen picks the read-aloud **language** first (English, Español, Português, Français, Deutsch, Italiano, other), then the engine and voice for that language, then its voice and speed. Italian uses Piper voices (`it_IT` serena, paola, riccardo) with a rule-based Italian phonemizer; MMS ships English, French, Portuguese and German voices besides Spanish. The read-aloud engine is picked then shows that engine's voice and speed. Besides TinyVoca: **Piper** VITS voices for Spanish (México, España, Argentina, from `x_low` to `high`, including multi-speaker voices with a speaker picker), read with a pure-Kotlin rule-based es-419 phonemizer (no espeak); and **MMS-TTS by Meta** (`Xenova/mms-tts-spa`, int8 ONNX, about 38 MB), a character-based VITS model that needs no phonemizer, so "Browse Hugging Face…" can also offer MMS voices for other languages (uroman and phonemizer tokenizers are filtered out). MMS speed is applied on playback with the pitch kept. Piper voices can also be imported from a folder.
- **Voice downloads survive navigation:** Whisper and read-aloud downloads run in an app-wide scope, so scrolling away or leaving the screen no longer cancels them (fixes "rememberCoroutineScope left the composition").
- **Multilingual document search (RAG):** Adds `potion-multilingual-128M` alongside `potion-base-2M`, a `tokenizer.json` (SentencePiece/WordPiece) tokenizer path through the Rust Candle bridge, Hub-compatible embedding models and local embedding-folder import.
- **Browse Hugging Face…:** Voice (speech-to-text and read-aloud) and Document Search cards gain a Hub browser that only shows models compatible with the selected engine (Whisper ONNX, Piper voices, Model2Vec/BERT ONNX embedders).
- **Vectorized memory:** Persistent memories are now retrieved by meaning using the active embedding model (falls back to keyword relevance), with Spanish save triggers, semantic de-duplication and a search box in the Memory dialog.
- **`run_javascript` agent tool:** Runs model-written JavaScript in an isolated `androidx.javascriptengine` sandbox (separate process, no network, no DOM, 5 s limit, 32 MB heap) and shows each step, `console.log` output and the result in an expandable card in chat. Off by default in **Tools & Skills**.
- **`generate_image` agent tool:** Any chat model can request an image; the request is queued, and when the reply ends Solus releases the chat model and runs the selected on-device image engine, so it works on 8 GB phones. Off by default.
- **New dependency:** `androidx.javascriptengine:javascriptengine:1.0.0` (for `run_javascript`). No other dependency or ABI changes.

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

| Feature | **Solus v7.0.9** | PocketPal AI | AnythingLLM Mobile | AI Edge Gallery | MLC Chat |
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

1. **Install** the [signed APK](https://github.com/ShounakPatra/Solus/releases/download/v7.0.9/app-release.apk) (**Android 11+**, **ARM64-v8a**). Verify integrity with the matching [`.sha256` checksum](https://github.com/ShounakPatra/Solus/releases/download/v7.0.9/app-release.apk.sha256) in [v7.0.9 release assets](https://github.com/ShounakPatra/Solus/releases/tag/v7.0.9).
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
📧 Contact / Collaborations: [shounakpatra68@gmail.com](mailto:shounakpatra68@gmail.com) · 🔒 [Privacy Policy](https://shounakpatra.github.io/Solus/privacy-policy.html) · 🐛 Bugs & Feature Requests: [GitHub Issues](https://github.com/ShounakPatra/Solus/issues)

Licensed under [Apache 2.0](LICENSE)

</div>

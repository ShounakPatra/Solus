# AGENTS.md — Coding Agent Guide for Solus

This file provides repository context, toolchain rules, and verification standards for AI coding agents and contributors working on **Solus** (`com.shounak.localmeshai`).

---

## 1. Repository & Stack Overview

- **Product:** Offline-first Android AI studio (local LLM chat, vision/audio multimodal, 512×512 offline image generation, hands-free Silero VAD + Whisper + TinyVoca TTS voice mode, Rust RAG Workspaces, local OpenAI-compatible HTTP server, MCP client).
- **Package / App ID:** `com.shounak.localmeshai`
- **Build & SDK Configuration (`app/build.gradle.kts`, `gradle/libs.versions.toml`):**
  - `compileSdk = 37`, `targetSdk = 37`, `minSdk = 30` (Android 11+)
  - Kotlin `2.5.0`, AGP `9.5.3`, Gradle wrapper `9.9.2`
  - Android NDK `28.2.13676358`, CMake `3.22.1`, Rust `1.90.0` (`aarch64-linux-android`)
  - Target ABI: **`arm64-v8a` only** (zero 32-bit or x86/x86_64 binaries shipped)
  - 16 KB page-size ELF alignment (`-Wl,-z,max-page-size=16384`)

### Directory Map
- `app/src/main/java/com/shounak/localmeshai/` — Kotlin / Jetpack Compose app (`ui/`, `ai/`, `services/`, `utils/`, `data/`, `features/`, `receivers/`)
- `app/src/main/cpp/` — Native C++17 JNI & inference libraries:
  - `llama.cpp/` — Vendored in-tree with Solus downstream patches (CodeQL fixes, Dependabot webui fixes, CMake build identity pins)
  - `third_party/stable-diffusion.cpp/` — Git submodule pinned via `.gitmodules`
  - `vulkan-headers/` — Git submodule pinned via `.gitmodules` (`v1.4.363`)
  - `spirv-headers/` — Small header-only set vendored in-tree
  - `CMakeLists.txt` & `sd_external/` — Isolated native targets (`solus_llama`, `solus_sd`)
- `app/src/main/rust/` — In-tree Cargo workspace (`solus_candle`, `solus-rag-rs`, `solus-ai-rs`) + `vendor/`
- `app/src/test/` — JVM unit tests (`testDebugUnitTest`) and host C++ tests (`app/src/test/cpp/`)
- `app/src/androidTest/` — Instrumentation tests (`arm64-v8a`, model-free tests run unconditionally; external-weight tests guard with `assumeTrue`)
- `tools/` — Release packaging, APK size gate (`apk_size_report.py`), native build metadata helpers, native drift audit (`check_native_deps_drift.py` + `native_deps_manifest.json`) and Python unit tests
- `.github/workflows/` — `android-ci.yml` (`verify` on `ubuntu-24.04` every push/PR + manual `workflow_dispatch` `instrumentation` on `macos-26` `arm64-v8a`), `native-deps-drift.yml` (weekly upstream pin check), `upload-apk-to-release.yml`

---

## 2. Hard Rules & Guardrails

1. **Read before editing:** Always inspect exact target files before changing code, paths, or Gradle/CMake flags.
2. **Respect vendored & submodule trees:** Never modify files inside `third_party/stable-diffusion.cpp/`, `vulkan-headers/`, `spirv-headers/`, or `app/src/main/rust/vendor/` directly, and avoid unprompted edits to vendored `llama.cpp/`. Use `.github/workflows/native-deps-drift.yml` and `tools/native_deps_manifest.json` to track upstream updates.
3. **Preserve architectural guarantees:**
   - **Zero bundled model weights** (release APK size gate is strictly `<= 80,000,000` bytes via `tools/apk_size_report.py --verify-optimized`).
   - **Zero automatic telemetry / zero account login walls**; network calls occur only on explicit user actions (model downloads, web search, update checks, opt-in LAN API server, or explicit `"Send to Repo"` crash issue submission).
   - **Lazy TinyVoca TTS initialization** (0 MB startup RAM overhead).
   - **Pre-flight RAM guards & clean unloading** via `ModelMemoryAssessment` and `ModelRuntimeCoordinator` before initializing native engines.
4. **Gradle lock safety:** Before running any Gradle task, check `./gradlew --status` (or `.\gradlew.bat --status`). Never kill an active build daemon belonging to another run.
5. **UI consistency:** Match Solus's **Aurora Glass** design system (`SolusDialog`, `GlassDispersionCard`, `LiquidGlassButton`, `HazeState` `1.7.3`) instead of introducing unstyled flat Material dialogs.
6. **Do not upgrade dependencies or alter `abiFilters`** (`arm64-v8a`) without an explicit maintainer request.
7. **Keep crash reporting accurate:** Never surface `"App Crash Detected"` prompts on normal background memory reclaims (`importance >= 300`), never show `"Send to Repo"` for LMK / OOM / expected stops / cancellations / storage limits, and never mask genuine exceptions or stack traces.

---

## 3. Verification Commands

Ensure submodules (including `stable-diffusion.cpp`'s nested `ggml` submodule) are initialized if working from a fresh clone:
```bash
git submodule update --init --depth 1
git -C app/src/main/cpp/third_party/stable-diffusion.cpp submodule update --init --depth 1 ggml
```

Standard verification suite:
```bash
# 1. Python tooling & native drift pin consistency
python3 -m unittest discover -s tools -p "test_*.py" -v
python3 tools/check_native_deps_drift.py --offline-validate

# 2. Rust & host C++ tests
cargo test --workspace --locked --jobs 4 --lib --manifest-path app/src/main/rust/Cargo.toml
cmake -S app/src/test/cpp -B build/host-native-tests
cmake --build build/host-native-tests --config Release --parallel 4
ctest --test-dir build/host-native-tests -C Release --output-on-failure

# 3. Android Gradle checks (use .\gradlew.bat on Windows)
./gradlew --status
./gradlew testDebugUnitTest lintDebug assembleDebugAndroidTest
./gradlew assembleDebug
```

When reporting verification results, state the exact commands run and the exact counts/outcomes observed—never claim untested device or CI behavior as verified.

# Solus Architecture

Solus (`com.shounak.localmeshai`) is an offline-first Android AI studio built with Kotlin, Jetpack Compose (Aurora Glass design system), C++17 JNI inference engines, and a Rust Cargo workspace (`arm64-v8a` only, 16 KB page-aligned).

## Layer Overview

```mermaid
flowchart TD
    UI["ui/ (screens, components, advisor, modals)"]
    VM["ui/viewmodels/ (MainViewModel, ChatViewModel, VisionViewModel)"]
    AI["ai/ (ChatInferenceManager, VisionInferenceManager, tools/, voice/, tts/)"]
    DATA["data/ & features/ (ChatSessionRepository, SessionCodec, WorkspaceBackup)"]
    SVC["services/ & utils/ (LocalOpenAiHttpServer, AppSettings, ModelMemoryAssessment)"]
    COORD["ModelRuntimeCoordinator (load / admit / unload / release)"]
    CPP["app/src/main/cpp/ (solus_llama, solus_sd)"]
    RUST["app/src/main/rust/ (solus_candle, solus-rag-rs, solus-ai-rs)"]

    UI --> VM
    VM --> AI
    VM --> DATA
    AI --> COORD
    AI --> SVC
    DATA --> SVC
    COORD --> CPP
    COORD --> RUST
```

## Model Runtime Lifecycle

`ModelRuntimeCoordinator` serializes ownership across native engines so heavy models are never double-resident on mobile RAM:

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> PreflightCheck: load request
    PreflightCheck --> Rejected: insufficient RAM (ModelMemoryAssessment)
    Rejected --> Idle
    PreflightCheck --> UnloadingPrevious: another runtime active
    UnloadingPrevious --> Loading
    PreflightCheck --> Loading: clear
    Loading --> Active: init succeeded
    Loading --> Idle: init failed / cancelled
    Active --> Releasing: unload / delete / LMK pressure
    Releasing --> Idle
```

## Extension Points

- **New inference backend:** Add native/JNI bindings under `app/src/main/cpp/` (or a crate in `app/src/main/rust/`), wire admission & release through `ModelRuntimeCoordinator` and `ModelMemoryAssessment`, and expose descriptors in `ModelCatalog`.
- **New `ChatTool`:** Implement `ChatTool` under `app/src/main/java/com/shounak/localmeshai/ai/tools/`, wrap external/IO work with `BoundedSkillTool`, and register it in `ToolCallingLoop`'s tool list. `ToolCallingLoop` caps execution to `MAX_ROUNDS = 3`, enforces per-result (`6,000` chars) and per-round (`16,000` chars) output budgets via `boundedSkillText`, and degrades gracefully if a small local model emits trailing `tool_calls` on the final round.
- **New setting:** Add the field and persistence key in `utils/AppSettings.kt`, route secrets through `EncryptedPrefStore` (`KeystoreTokenCipher`), and index it in `SettingsSearchIndex.kt`.
- **UI components:** Use Aurora Glass primitives (`SolusDialog`, `GlassDispersionCard`, `LiquidGlassButton`, `GlassDropdownMenu`, `Modifier.liquidGlassTap`) respecting `LocalWorkspaceVisuals.current.reduceMotion`.

## Core Invariants

1. **Zero bundled model weights:** Release APKs stay `<= 80,000,000` bytes (`tools/apk_size_report.py --verify-optimized`).
2. **Zero automatic telemetry / zero login walls:** Network activity happens only on explicit user actions (downloads, web search, update checks, opt-in LAN API server, or explicit `"Send to Repo"` crash issue submission).
3. **Lazy TinyVoca TTS initialization:** Zero startup RAM overhead until read-aloud or voice mode is requested.
4. **Target ABI & alignment:** `arm64-v8a` only, `minSdk = 30`, `compileSdk = 37`, `targetSdk = 37`, 16 KB ELF alignment (`-Wl,-z,max-page-size=16384`).
5. **Security boundaries:** Loopback-only cleartext HTTP (`res/xml/network_security_config.xml`), AES-GCM Keystore secret storage, strict `Host`/CORS/Bearer checks on `LocalOpenAiHttpServer`, and `CrashLogSanitizer` redaction before any public issue report.
6. **Accurate crash reporting:** Never surface `"App Crash Detected"` prompts for normal background LMK reclaims (`importance >= 300`).

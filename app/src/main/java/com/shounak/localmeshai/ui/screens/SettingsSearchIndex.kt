package com.shounak.localmeshai.ui.screens

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.shounak.localmeshai.BuildConfig
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Represents an indexed searchable item in the Settings hierarchy.
 *
 * @param title The primary title displayed to the user.
 * @param subtitle A descriptive explanation of what the setting toggles or configures.
 * @param keywords A rich space-separated list of synonyms, search terms, and abbreviations.
 * @param category The breadcrumb location string (e.g., "APP > Appearance").
 * @param targetSubMenu The destination [SettingsSubMenu] to navigate to when tapped.
 * @param id Unique identifier for programmatic lookup and dynamic registration.
 * @param minVersionCode The minimum application version code where this setting was introduced.
 */
data class SearchableSetting(
    val title: String,
    val subtitle: String,
    val keywords: String,
    val category: String,
    val targetSubMenu: SettingsSubMenu,
    val id: String = "",
    val minVersionCode: Int = 1
)

/**
 * Result data returned when the Settings Search Index performs automatic update synchronization.
 */
data class IndexSyncResult(
    val isNewUpdate: Boolean,
    val previousVersionCode: Int,
    val currentVersionCode: Int,
    val totalIndexedCount: Int,
    val timestamp: Long
)

/**
 * Centralized, automatically synchronized search index for all application settings.
 *
 * Automatically detects new application releases, synchronizes the index registry,
 * provides multi-token ranked search, and supports dynamic setting registrations.
 */
object SettingsSearchIndex {

    private const val TAG = "SettingsSearchIndex"
    private const val PREFS_NAME = "settings_search_index_sync"
    private const val KEY_LAST_INDEXED_VERSION_CODE = "last_indexed_version_code"
    private const val KEY_LAST_SYNC_TIMESTAMP = "last_sync_timestamp"
    private const val KEY_INDEXED_ITEM_COUNT = "last_indexed_count"
    private const val KEY_LAST_VERSION_NAME = "last_version_name"

    private val dynamicSettings = CopyOnWriteArrayList<SearchableSetting>()

    /**
     * Comprehensive built-in catalog of all settings across all 19 [SettingsSubMenu] categories.
     */
    val BUILT_IN_SETTINGS: List<SearchableSetting> = listOf(
        // ==========================================
        // 1. APPEARANCE (APP > Appearance)
        // ==========================================
        SearchableSetting(
            id = "app_dark_mode",
            title = "Dark Mode",
            subtitle = "Enable dark visual appearance throughout the app (default)",
            keywords = "appearance theme color style dark light mode oled black display visual daytime nighttime",
            category = "APP > Appearance",
            targetSubMenu = SettingsSubMenu.APPEARANCE
        ),
        SearchableSetting(
            id = "app_dynamic_themes",
            title = "Dynamic Model Accent Themes",
            subtitle = "Adapt UI accents for DeepSeek (Cyan), Gemma (Amber), Qwen (Violet), Llama (Green)",
            keywords = "accent colors dynamic theme deepseek gemma qwen llama styling tint palette branding custom model",
            category = "APP > Appearance",
            targetSubMenu = SettingsSubMenu.APPEARANCE
        ),
        SearchableSetting(
            id = "app_custom_text_color",
            title = "App Text Color",
            subtitle = "Choose any custom text color using the HSV spectrum, Hex, or RGB editor",
            keywords = "text color font colour custom edit colors hex rgb palette picker appearance readability",
            category = "APP > Appearance",
            targetSubMenu = SettingsSubMenu.APPEARANCE
        ),
        SearchableSetting(
            id = "app_pure_black_oled",
            title = "Pure Black Background (OLED)",
            subtitle = "True pitch black background for AMOLED/OLED displays to conserve battery",
            keywords = "pure black amoled oled true black high contrast display battery saver dark theme",
            category = "APP > Appearance",
            targetSubMenu = SettingsSubMenu.APPEARANCE
        ),
        SearchableSetting(
            id = "app_chat_background_mode",
            title = "Chat Background (Aurora / Image / GIF)",
            subtitle = "Choose Aurora shader, a custom static photo, or an animated GIF behind chat",
            keywords = "chat background wallpaper custom image photo animated gif aurora visual appearance",
            category = "APP > Appearance",
            targetSubMenu = SettingsSubMenu.APPEARANCE
        ),
        SearchableSetting(
            id = "app_chat_background_dim_blur",
            title = "Chat Background Dim & Blur",
            subtitle = "Adjust readability dim overlay and blur intensity for custom chat backgrounds",
            keywords = "background dim opacity overlay blur readability contrast wallpaper gif image",
            category = "APP > Appearance",
            targetSubMenu = SettingsSubMenu.APPEARANCE
        ),
        SearchableSetting(
            id = "app_chat_background_pause",
            title = "Pause Background Animation While Typing",
            subtitle = "Pause GIF and Aurora animations while typing or generating to save RAM and battery",
            keywords = "pause gif animation typing generating battery saver low ram performance",
            category = "APP > Appearance",
            targetSubMenu = SettingsSubMenu.APPEARANCE
        ),

        // ==========================================
        // 2. CHAT DEFAULTS (APP > Chat Defaults)
        // ==========================================
        SearchableSetting(
            id = "chat_temperature",
            title = "Temperature",
            subtitle = "Lower is deterministic and focused; higher produces more diverse text",
            keywords = "temperature sampling randomness creativity deterministic default chat generation slider focus variance",
            category = "APP > Chat Defaults",
            targetSubMenu = SettingsSubMenu.CHAT_DEFAULTS
        ),
        SearchableSetting(
            id = "chat_top_p",
            title = "Top P",
            subtitle = "Nucleus sampling threshold (0.05 to 1.00)",
            keywords = "top p nucleus sampling probability threshold candidate filter distribution default",
            category = "APP > Chat Defaults",
            targetSubMenu = SettingsSubMenu.CHAT_DEFAULTS
        ),
        SearchableSetting(
            id = "chat_top_k",
            title = "Top K",
            subtitle = "Limits token candidates to the K most likely tokens (1 to 100)",
            keywords = "top k sampling vocabulary limit tokens filter candidates diversity rank cut",
            category = "APP > Chat Defaults",
            targetSubMenu = SettingsSubMenu.CHAT_DEFAULTS
        ),
        SearchableSetting(
            id = "chat_max_length",
            title = "Max Output Length",
            subtitle = "Longest answer in tokens. 0 lets the model decide naturally",
            keywords = "max length tokens limit context budget longest response answer size cutoff auto",
            category = "APP > Chat Defaults",
            targetSubMenu = SettingsSubMenu.CHAT_DEFAULTS
        ),
        SearchableSetting(
            id = "chat_compact_automatically",
            title = "Compact Automatically At",
            subtitle = "Automatically summarize older turns when context fills this percentage",
            keywords = "compact automatically summarize context memory turns compression older history clean truncate prune",
            category = "APP > Chat Defaults",
            targetSubMenu = SettingsSubMenu.CHAT_DEFAULTS
        ),
        SearchableSetting(
            id = "chat_warmup_after_loading",
            title = "Warm up after loading",
            subtitle = "Prepare prefill and decode token before model is ready for user input",
            keywords = "warmup speed prefill decode loading startup prompt latency first token cold start",
            category = "APP > Chat Defaults",
            targetSubMenu = SettingsSubMenu.CHAT_DEFAULTS
        ),
        SearchableSetting(
            id = "chat_suggestion_pills",
            title = "Quick Suggestion Pills",
            subtitle = "Show empty chat prompt suggestion chips and conversation starters",
            keywords = "starter prompts suggestions pills chips chat empty ideas quick actions recommendations",
            category = "APP > Chat Defaults",
            targetSubMenu = SettingsSubMenu.CHAT_DEFAULTS
        ),
        SearchableSetting(
            id = "chat_auto_unload_timer",
            title = "Auto-Unload Timer",
            subtitle = "Unload inactive models from RAM to save memory and battery (1m, 5m, 15m, 30m, never)",
            keywords = "auto unload timer battery ram sleep timeout minutes idle background memory free power",
            category = "APP > Chat Defaults",
            targetSubMenu = SettingsSubMenu.CHAT_DEFAULTS
        ),

        // ==========================================
        // 3. VOICE & SPEECH (APP > Voice & Speech)
        // ==========================================
        SearchableSetting(
            id = "voice_stt_model",
            title = "Speech-to-Text Model (Whisper)",
            subtitle = "Choose which Whisper model recognizes your speech, set its language, or import a folder",
            keywords = "whisper speech to text stt recognition model selector language spanish multilingual turbo large base small voice intelligence engine hugging face browse import onnx",
            category = "APP > Voice & Speech",
            targetSubMenu = SettingsSubMenu.VOICE
        ),
        SearchableSetting(
            id = "voice_read_aloud_engine",
            title = "Read-Aloud Voice (TinyVoca / Piper)",
            subtitle = "Choose the voice that reads answers aloud: TinyVoca or a Piper voice such as Spanish",
            keywords = "read aloud tts voice engine selector tinyvoca piper spanish es_mx claude high browse hugging face import voice intelligence speaker narrator",
            category = "APP > Voice & Speech",
            targetSubMenu = SettingsSubMenu.VOICE
        ),
        SearchableSetting(
            id = "voice_switcher",
            title = "Voice Switcher",
            subtitle = "Toggle between F2 (female) and M2 (male) voice",
            keywords = "voice switcher female male f2 m2 audio tinyvoca sound speaker narrator gender speech tts",
            category = "APP > Voice & Speech",
            targetSubMenu = SettingsSubMenu.VOICE
        ),
        SearchableSetting(
            id = "voice_speech_speed",
            title = "Speech Speed Multiplier",
            subtitle = "1.0x / 1.25x / 1.5x speech playback speed multiplier",
            keywords = "speech speed rate multiplier voice tts 1.0x 1.25x 1.5x fast slow audio tempo pacing",
            category = "APP > Voice & Speech",
            targetSubMenu = SettingsSubMenu.VOICE
        ),
        SearchableSetting(
            id = "voice_tinyvoca_neural_tts",
            title = "TinyVoca Neural TTS",
            subtitle = "On-device 8.1 MB bundled neural text-to-speech voice model",
            keywords = "tinyvoca voca tts neural model download onnx speech voice local offline narrator synthesis",
            category = "APP > Voice & Speech",
            targetSubMenu = SettingsSubMenu.VOICE
        ),
        SearchableSetting(
            id = "voice_live_text_highlight",
            title = "Live Text Highlight (Beta)",
            subtitle = "Turn on real-time text word highlighting when voice model speaks",
            keywords = "live text highlight voice speech word karaoke reading read aloud sync tts beta follow along",
            category = "APP > Voice & Speech",
            targetSubMenu = SettingsSubMenu.VOICE
        ),
        SearchableSetting(
            id = "voice_auto_speak_responses",
            title = "Auto-Speak Responses",
            subtitle = "Automatically read aloud model responses when generation finishes",
            keywords = "auto speak aloud readout voice talk automatic audio output listen accessibility narration",
            category = "APP > Voice & Speech",
            targetSubMenu = SettingsSubMenu.VOICE
        ),

        // ==========================================
        // 4. PERSONAS & PRESETS (APP > Personas & Presets)
        // ==========================================
        SearchableSetting(
            id = "persona_active_selection",
            title = "Active Persona",
            subtitle = "Code Auditor, ELI5, Proofreader, Translator system prompt presets",
            keywords = "personas persona presets active coder eli5 proofreader translator instructions prompt system role assistant personality",
            category = "APP > Personas",
            targetSubMenu = SettingsSubMenu.PERSONAS
        ),
        SearchableSetting(
            id = "persona_custom_editor",
            title = "Custom Persona Editor",
            subtitle = "Create, edit, and configure custom assistant instructions and prompt templates",
            keywords = "custom persona editor create add edit prompt templates instructions roles guidelines authoring",
            category = "APP > Personas",
            targetSubMenu = SettingsSubMenu.PERSONAS
        ),

        // ==========================================
        // 5. PERSISTENT MEMORY (APP > Persistent Memory)
        // ==========================================
        SearchableSetting(
            id = "memory_persistent_toggle",
            title = "Persistent Long-Term Memory",
            subtitle = "Remember user identity, preferences, facts across chats",
            keywords = "persistent memory remember recall facts long term identity across chats preferences profile continuity",
            category = "APP > Memory",
            targetSubMenu = SettingsSubMenu.MEMORY
        ),
        SearchableSetting(
            id = "memory_auto_extract",
            title = "Auto-Extract Memories",
            subtitle = "Automatically detect and save facts when you say 'Remember that...'",
            keywords = "auto extract memories detect remember facts automatically save preferences conversation learning",
            category = "APP > Memory",
            targetSubMenu = SettingsSubMenu.MEMORY
        ),
        SearchableSetting(
            id = "memory_manage_saved_facts",
            title = "Manage Saved Facts",
            subtitle = "Browse, search, edit, or delete stored memories and learned facts",
            keywords = "manage saved memories facts list edit delete clear stored memory items database inspect",
            category = "APP > Memory",
            targetSubMenu = SettingsSubMenu.MEMORY
        ),
        SearchableSetting(
            id = "memory_clear_all",
            title = "Clear All Memories",
            subtitle = "Permanently wipe all stored long-term memories and facts",
            keywords = "clear wipe reset delete all memories memory database privacy reset erase",
            category = "APP > Memory",
            targetSubMenu = SettingsSubMenu.MEMORY
        ),

        // ==========================================
        // 6. ACCESSIBILITY (APP > Accessibility)
        // ==========================================
        SearchableSetting(
            id = "access_reduce_motion",
            title = "Reduce Decorative Motion",
            subtitle = "Limit movement and animated transitions for vestibular comfort",
            keywords = "reduce decorative motion animation transitions limit accessibility movement vestibular disable effects",
            category = "APP > Accessibility",
            targetSubMenu = SettingsSubMenu.ACCESSIBILITY
        ),
        SearchableSetting(
            id = "access_touch_targets",
            title = "Larger Touch Targets",
            subtitle = "Make buttons and interactive cards larger and easier to tap",
            keywords = "larger touch targets buttons tap accessibility size comfortable spacing reach padding motor",
            category = "APP > Accessibility",
            targetSubMenu = SettingsSubMenu.ACCESSIBILITY
        ),
        SearchableSetting(
            id = "access_high_contrast",
            title = "High Contrast Text & Borders",
            subtitle = "Increase readability and border emphasis on glassmorphism cards",
            keywords = "high contrast text readability borders colors visibility legibility accessibility vision",
            category = "APP > Accessibility",
            targetSubMenu = SettingsSubMenu.ACCESSIBILITY
        ),

        // ==========================================
        // 7. AGENT & TOOLS (AGENT > Agent & Tools)
        // ==========================================
        SearchableSetting(
            id = "agent_tool_calling",
            title = "Tool Calling",
            subtitle = "Calculator, local date/time, and document search tools for compatible LiteRT and GGUF models",
            keywords = "tools tool calling calculator time function calling agent capabilities skills execution functions",
            category = "AGENT > Agent & Tools",
            targetSubMenu = SettingsSubMenu.AGENT_TOOLS
        ),
        SearchableSetting(
            id = "agent_manage_skills",
            title = "Manage Tool Skills",
            subtitle = "Enable, configure, and inspect individual agent tools, plugins, and custom skills",
            keywords = "manage tool skills plugins functions extensions capabilities activate configure custom tools",
            category = "AGENT > Agent & Tools",
            targetSubMenu = SettingsSubMenu.AGENT_TOOLS
        ),
        SearchableSetting(
            id = "agent_starter_profile",
            title = "Profile",
            subtitle = "Switch on a starter set of tools, skills and MCP servers; import or export a profile .json",
            keywords = "profile starter pack preset developer maker hardware study research creative general import export json onboarding",
            category = "AGENT > Agent & Tools",
            targetSubMenu = SettingsSubMenu.AGENT_TOOLS
        ),
        SearchableSetting(
            id = "agent_ask_before_tools",
            title = "Ask Before Sensitive Tools",
            subtitle = "Show Allow/Deny buttons in the chat before MCP, JavaScript, web search or image tools run",
            keywords = "ask permission approve allow deny confirm sensitive tools mcp javascript web search image consent prompt card",
            category = "AGENT > Agent & Tools",
            targetSubMenu = SettingsSubMenu.AGENT_TOOLS
        ),
        SearchableSetting(
            id = "agent_connected_hardware",
            title = "Connected Hardware",
            subtitle = "Let the model use USB serial boards, Bluetooth LE devices and a USB drive you grant, with a permission card for every action",
            keywords = "hardware usb serial arduino esp32 bluetooth ble gatt scan usb drive storage folder otg connected devices peripherals",
            category = "AGENT > Agent & Tools",
            targetSubMenu = SettingsSubMenu.AGENT_TOOLS
        ),
        SearchableSetting(
            id = "agent_grant_usb_storage",
            title = "Grant Access to USB Drive / Folder",
            subtitle = "Pick a USB drive or folder the model may browse and read, read-only; revoke any time",
            keywords = "usb drive flash storage folder grant access saf otg revoke files browse",
            category = "AGENT > Agent & Tools",
            targetSubMenu = SettingsSubMenu.AGENT_TOOLS
        ),
        SearchableSetting(
            id = "agent_bluetooth_permissions",
            title = "Bluetooth Permissions",
            subtitle = "Allow Solus to scan for and connect to Bluetooth LE devices for the hardware tools",
            keywords = "bluetooth permission scan connect ble nearby devices location android permission",
            category = "AGENT > Agent & Tools",
            targetSubMenu = SettingsSubMenu.AGENT_TOOLS
        ),
        SearchableSetting(
            id = "agent_calculator_tool",
            title = "Calculator Tool",
            subtitle = "Perform exact arithmetic evaluations, trigonometry, and unit math",
            keywords = "calculator math evaluate arithmetic precision formulas numbers algebra calculation",
            category = "AGENT > Agent & Tools",
            targetSubMenu = SettingsSubMenu.AGENT_TOOLS
        ),
        SearchableSetting(
            id = "agent_datetime_tool",
            title = "Local Date & Time Tool",
            subtitle = "Allow models to check current system date, time, and timezone",
            keywords = "date time local clock timezone calendar current day month year hours minutes",
            category = "AGENT > Agent & Tools",
            targetSubMenu = SettingsSubMenu.AGENT_TOOLS
        ),
        SearchableSetting(
            id = "agent_mcp_client",
            title = "MCP Servers & Tool Permissions",
            subtitle = "Connect Model Context Protocol HTTP/SSE tool servers and approve individual tools",
            keywords = "mcp model context protocol json rpc 2.0 sse http tools list call permissions server endpoint external tools bearer auth",
            category = "AGENT > Agent & Tools",
            targetSubMenu = SettingsSubMenu.AGENT_TOOLS
        ),

        // ==========================================
        // 8. WORKFLOWS (AGENT > Workflows)
        // ==========================================
        SearchableSetting(
            id = "workflow_autonomous_pipelines",
            title = "Workflows & Automations",
            subtitle = "One-tap multi-step prompt pipelines saved offline on your device",
            keywords = "workflows automation pipelines multi-step agent prompt templates recipe run chat orchestrate",
            category = "AGENT > Workflows",
            targetSubMenu = SettingsSubMenu.WORKFLOWS
        ),
        SearchableSetting(
            id = "workflow_deep_research",
            title = "Deep Research & Verify Workflow",
            subtitle = "Break a topic into sub-questions, verify facts with tools, and produce a concise brief",
            keywords = "deep research verify workflow pipeline facts summary tools",
            category = "AGENT > Workflows",
            targetSubMenu = SettingsSubMenu.WORKFLOWS
        ),
        SearchableSetting(
            id = "workflow_code_review",
            title = "Code Review & Fix Plan Workflow",
            subtitle = "Audit code for bugs, security risks, and edge cases with minimal patch steps",
            keywords = "code review bug audit security fix plan workflow",
            category = "AGENT > Workflows",
            targetSubMenu = SettingsSubMenu.WORKFLOWS
        ),
        SearchableSetting(
            id = "workflow_document_digest",
            title = "Document Digest (RAG) Workflow",
            subtitle = "Extract summaries, dates, metrics, and action items from your local Knowledge Base",
            keywords = "document digest rag pdf notes summarize workflow knowledge base",
            category = "AGENT > Workflows",
            targetSubMenu = SettingsSubMenu.WORKFLOWS
        ),
        SearchableSetting(
            id = "workflow_custom_builder",
            title = "Create Custom Workflow",
            subtitle = "Build, pin, duplicate, edit, and run your own offline multi-step workflow recipes",
            keywords = "create custom workflow builder edit duplicate pin save offline",
            category = "AGENT > Workflows",
            targetSubMenu = SettingsSubMenu.WORKFLOWS
        ),

        // ==========================================
        // 9. WEB SEARCH (AGENT > Web Search)
        // ==========================================
        SearchableSetting(
            id = "web_search_enable",
            title = "Enable Web Search",
            subtitle = "Allow supported models to look up current live web data and verify facts",
            keywords = "enable web search live internet online browsing lookup google duckduckgo real-time fact check",
            category = "AGENT > Web Search",
            targetSubMenu = SettingsSubMenu.WEB_SEARCH
        ),
        SearchableSetting(
            id = "web_search_provider",
            title = "Web Search Provider",
            subtitle = "Choose DuckDuckGo, Brave Search, or Tavily search engine",
            keywords = "search provider engine duckduckgo brave tavily choose select switch api endpoint",
            category = "AGENT > Web Search",
            targetSubMenu = SettingsSubMenu.WEB_SEARCH
        ),
        SearchableSetting(
            id = "web_search_brave_key",
            title = "Brave Search API Key",
            subtitle = "Enter personal API key for high-quality Brave Search results",
            keywords = "brave api key search brave.com token secret authentication key header private",
            category = "AGENT > Web Search",
            targetSubMenu = SettingsSubMenu.WEB_SEARCH
        ),
        SearchableSetting(
            id = "web_search_tavily_key",
            title = "Tavily Search API Key",
            subtitle = "Enter personal API key for Tavily AI research and structured search",
            keywords = "tavily api key search tavily.com token ai search research structured key",
            category = "AGENT > Web Search",
            targetSubMenu = SettingsSubMenu.WEB_SEARCH
        ),
        SearchableSetting(
            id = "web_search_test_connection",
            title = "Test Search Connection",
            subtitle = "Test query with active provider to verify internet connectivity and formatting",
            keywords = "test search connection verify query check diagnose network test test search ping",
            category = "AGENT > Web Search",
            targetSubMenu = SettingsSubMenu.WEB_SEARCH
        ),

        // ==========================================
        // 10. RAG KNOWLEDGE BASE (AGENT > Knowledge Base (RAG))
        // ==========================================
        SearchableSetting(
            id = "rag_enable_kb",
            title = "RAG Knowledge Base",
            subtitle = "Semantically search indexed documents and inject relevant context into chats",
            keywords = "rag knowledge base documents pdf search semantic index context offline retrieval reference files",
            category = "AGENT > Knowledge Base (RAG)",
            targetSubMenu = SettingsSubMenu.RAG
        ),
        SearchableSetting(
            id = "rag_neural_search",
            title = "Neural Semantic Search",
            subtitle = "Choose the search model: potion-base-2M, multilingual, Hugging Face or a local folder",
            keywords = "neural semantic search potion base 2m multilingual 128m spanish model2vec embeddings vector rag meaning offline model selector choose hugging face browse import retrieval bge",
            category = "AGENT > Knowledge Base (RAG)",
            targetSubMenu = SettingsSubMenu.RAG
        ),
        SearchableSetting(
            id = "rag_manage_documents",
            title = "Manage Indexed Documents",
            subtitle = "Inspect indexed PDFs, text notes, total chunks count, or remove documents",
            keywords = "manage indexed documents pdf files notes chunks count status rebuild remove delete chunks",
            category = "AGENT > Knowledge Base (RAG)",
            targetSubMenu = SettingsSubMenu.RAG
        ),
        SearchableSetting(
            id = "rag_document_ingestion",
            title = "Document Ingestion & File Parser",
            subtitle = "Import and parse local documents into the on-device knowledge base",
            keywords = "document ingestion import parse pdf txt markdown attach knowledge base extract text",
            category = "AGENT > Knowledge Base (RAG)",
            targetSubMenu = SettingsSubMenu.RAG
        ),
        SearchableSetting(
            id = "rag_top_k_similarity",
            title = "Top-K Chunks & Min Relevance",
            subtitle = "Configure retrieved chunk count, similarity threshold, and clear knowledge base",
            keywords = "top k chunks min relevance similarity threshold percentage filter clear knowledge base hnsw bm25 rust",
            category = "AGENT > Knowledge Base (RAG)",
            targetSubMenu = SettingsSubMenu.RAG
        ),
        SearchableSetting(
            id = "rag_workspaces",
            title = "Knowledge Base Workspaces",
            subtitle = "Create, switch, and organize isolated document workspaces for multi-project RAG",
            keywords = "workspaces library projects knowledge base isolate folder switch create delete",
            category = "AGENT > Knowledge Base (RAG)",
            targetSubMenu = SettingsSubMenu.RAG
        ),

        // ==========================================
        // 11. TELEMETRY & THERMAL GUARD (AGENT > Telemetry & Thermal Guard)
        // ==========================================
        SearchableSetting(
            id = "telemetry_performance_bar",
            title = "Performance Telemetry Bar",
            subtitle = "Show tokens per second (t/s) and latency (ms) in the header pill",
            keywords = "performance telemetry bar speed tokens per second latency ms header pill stats fps benchmark timing",
            category = "AGENT > Telemetry & Thermal Guard",
            targetSubMenu = SettingsSubMenu.TELEMETRY
        ),
        SearchableSetting(
            id = "telemetry_thermal_guard",
            title = "Battery Temperature (°C)",
            subtitle = "Display live battery thermal reading in telemetry bar to monitor heat",
            keywords = "battery temperature guard thermal heat celsius fahrenheit monitor hot protection degrees celsius",
            category = "AGENT > Telemetry & Thermal Guard",
            targetSubMenu = SettingsSubMenu.TELEMETRY
        ),
        SearchableSetting(
            id = "telemetry_ram_guard",
            title = "System Memory (RAM) Guard",
            subtitle = "Display available system RAM (GB free) indicator in telemetry bar",
            keywords = "system memory ram guard free gigabytes indicator hardware status monitor memory usage",
            category = "AGENT > Telemetry & Thermal Guard",
            targetSubMenu = SettingsSubMenu.TELEMETRY
        ),
        SearchableSetting(
            id = "telemetry_solus_bench",
            title = "Solus Bench Rating Button",
            subtitle = "Show device performance benchmark rating button on model cards",
            keywords = "solus bench rating device benchmark button test score rating performance speed score",
            category = "AGENT > Telemetry & Thermal Guard",
            targetSubMenu = SettingsSubMenu.TELEMETRY
        ),

        // ==========================================
        // 12. ON-DEVICE ENGINE (MODELS > On-Device Engine)
        // ==========================================
        SearchableSetting(
            id = "engine_backend_preference",
            title = "Inference Backend (Auto / NPU / GPU / CPU)",
            subtitle = "Choose Auto, Hardware NPU (Hexagon / NeuroPilot), Vulkan / LiteRT GPU, or ARM CPU safe mode",
            keywords = "inference backend npu hexagon qnn neuropilot apu mediatek snapdragon qualcomm vulkan gpu cpu accelerator hardware safe mode litert gguf llama chip driver",
            category = "MODELS > On-Device Engine",
            targetSubMenu = SettingsSubMenu.ENGINE
        ),
        SearchableSetting(
            id = "engine_detected_hardware",
            title = "Detected Hardware Accelerator",
            subtitle = "View detected Qualcomm/MediaTek NPU name, Vulkan GPU adapter, and chip specs",
            keywords = "detected hardware accelerator gpu name npu name vulkan device adapter chip adreno mali qualcomm mediatek dimensity snapdragon",
            category = "MODELS > On-Device Engine",
            targetSubMenu = SettingsSubMenu.ENGINE
        ),
        SearchableSetting(
            id = "engine_speed_tuner",
            title = "Runtime Speed Tuner",
            subtitle = "Measure and tune CPU threads, GPU, and NPU probe speeds for optimal latency",
            keywords = "runtime speed tuner threads probe measure optimize latency benchmark cpu threads gpu npu test tuning",
            category = "MODELS > On-Device Engine",
            targetSubMenu = SettingsSubMenu.ENGINE
        ),
        SearchableSetting(
            id = "engine_context_window",
            title = "Context Window Capacity",
            subtitle = "Default token context window capacity (2048, 4096, 8192 tokens)",
            keywords = "context window capacity size tokens 2048 4096 8192 buffer limit length memory budget",
            category = "MODELS > On-Device Engine",
            targetSubMenu = SettingsSubMenu.ENGINE
        ),
        SearchableSetting(
            id = "engine_background_execution",
            title = "Run models in background",
            subtitle = "Keep loading, preparing, and generating running when you leave Solus",
            keywords = "background execution keep alive notification permission battery optimization unrestricted foreground service loading preparing generating exit app",
            category = "MODELS > On-Device Engine",
            targetSubMenu = SettingsSubMenu.ENGINE
        ),

        // ==========================================
        // 13. PROVIDERS & API (MODELS > Providers & API)
        // ==========================================
        SearchableSetting(
            id = "provider_hf_token",
            title = "Hugging Face Access Token",
            subtitle = "Enter personal access read token for gated models (Gemma, Llama)",
            keywords = "hugging face access token hf api key gated download login auth secret bearer read token permission",
            category = "MODELS > Providers & API",
            targetSubMenu = SettingsSubMenu.PROVIDERS
        ),
        SearchableSetting(
            id = "provider_hf_tutorial",
            title = "Token Creation Tutorial",
            subtitle = "Open step-by-step tutorial on creating a free Hugging Face token",
            keywords = "token creation tutorial guide instructions how to hugging face help link video walkthrough",
            category = "MODELS > Providers & API",
            targetSubMenu = SettingsSubMenu.PROVIDERS
        ),
        SearchableSetting(
            id = "provider_local_openai_api",
            title = "Local OpenAI-Compatible API Server",
            subtitle = "Local OpenAI-compatible HTTP API: serve /v1/models, /v1/chat/completions (SSE), and /v1/embeddings on localhost or LAN",
            keywords = "local openai api server http sse localhost 127.0.0.1 lan 0.0.0.0 bearer token port v1 models chat completions embeddings start stop endpoint endpoints curl",
            category = "MODELS > Providers & API",
            targetSubMenu = SettingsSubMenu.PROVIDERS
        ),
        SearchableSetting(
            id = "provider_local_api_lan",
            title = "Local API Server LAN Access (0.0.0.0)",
            subtitle = "Bind strictly to 127.0.0.1 loopback or expose authenticated API server on your local network",
            keywords = "allow lan access 0.0.0.0 127.0.0.1 loopback network host remote local api server openai",
            category = "MODELS > Providers & API",
            targetSubMenu = SettingsSubMenu.PROVIDERS
        ),
        SearchableSetting(
            id = "provider_local_api_port_auth",
            title = "Local API Port & Bearer Auth Token",
            subtitle = "Configure listening port (1024-65535), reveal, copy, or regenerate the Bearer authentication token",
            keywords = "local api port bearer auth token secret copy regenerate authentication openai server 8080 11434",
            category = "MODELS > Providers & API",
            targetSubMenu = SettingsSubMenu.PROVIDERS
        ),

        // ==========================================
        // 14. MODEL PROFILES (MODELS > Model Profiles)
        // ==========================================
        SearchableSetting(
            id = "profiles_per_model",
            title = "Per-Model Profiles",
            subtitle = "Save custom instructions, context limits, and sampling parameters per model",
            keywords = "per model profiles custom context limit temperature top p sampling instructions per-model config",
            category = "MODELS > Model Profiles",
            targetSubMenu = SettingsSubMenu.MODEL_PROFILES
        ),
        SearchableSetting(
            id = "profiles_editor",
            title = "Model Profile Configuration",
            subtitle = "Edit GGUF/LiteRT specific sampling, template, and system instructions",
            keywords = "model profile configuration editor gguf litert parameters configure save override prompt system",
            category = "MODELS > Model Profiles",
            targetSubMenu = SettingsSubMenu.MODEL_PROFILES
        ),

        // ==========================================
        // 15. STORAGE & DOWNLOADS (MODELS > Storage & Downloads)
        // ==========================================
        SearchableSetting(
            id = "storage_usage_breakdown",
            title = "Storage Usage & Breakdown",
            subtitle = "Inspect model files, attachments, and knowledge base vector storage",
            keywords = "storage usage breakdown disk space size gigabytes models attachments cache internal bytes",
            category = "MODELS > Storage & Downloads",
            targetSubMenu = SettingsSubMenu.STORAGE
        ),
        SearchableSetting(
            id = "storage_clear_cache",
            title = "Clear Unused Cache",
            subtitle = "Delete temporary attachments and cache files to recover disk space",
            keywords = "clear unused cache clean cleanup delete free disk space temporary files recover memory",
            category = "MODELS > Storage & Downloads",
            targetSubMenu = SettingsSubMenu.STORAGE
        ),
        SearchableSetting(
            id = "storage_model_file_manager",
            title = "Model File Manager",
            subtitle = "View installed weights, file paths, and delete unused GGUF/LiteRT models",
            keywords = "model file manager installed weights delete uninstall gguf litert manage files free space",
            category = "MODELS > Storage & Downloads",
            targetSubMenu = SettingsSubMenu.STORAGE
        ),

        // ==========================================
        // 16. BACKUP & IMPORT (DATA > Backup & Import)
        // ==========================================
        SearchableSetting(
            id = "backup_export",
            title = "Export Backup",
            subtitle = "Export chat history, memories, workspaces, and portable settings to a portable ZIP archive",
            keywords = "export backup save zip transfer archive portable download chats history memories workspaces attachments",
            category = "DATA > Backup & Import",
            targetSubMenu = SettingsSubMenu.BACKUP
        ),
        SearchableSetting(
            id = "backup_restore",
            title = "Restore Backup",
            subtitle = "Import saved chats, memories, workspaces, and portable settings from a ZIP backup archive",
            keywords = "restore backup import zip load migrate transfer data chats archive workspaces restore",
            category = "DATA > Backup & Import",
            targetSubMenu = SettingsSubMenu.BACKUP
        ),
        SearchableSetting(
            id = "backup_include_attachments",
            title = "Include Backup Attachments",
            subtitle = "Optionally include available photos, audio, and documents in exported backups",
            keywords = "backup include attachments photos audio documents export",
            category = "DATA > Backup & Import",
            targetSubMenu = SettingsSubMenu.BACKUP
        ),

        // ==========================================
        // 17. PRIVACY & ARCHITECTURE (DATA > Privacy & Architecture)
        // ==========================================
        SearchableSetting(
            id = "privacy_zero_cloud",
            title = "Privacy & 100% On-Device AI Architecture",
            subtitle = "Zero cloud processing, zero analytics, zero external telemetry or tracking",
            keywords = "privacy architecture 100% offline local-only security safety zero cloud telemetry tracking private safe",
            category = "DATA > Privacy & Architecture",
            targetSubMenu = SettingsSubMenu.PRIVACY
        ),
        SearchableSetting(
            id = "privacy_local_storage",
            title = "Local Data Isolation",
            subtitle = "All chats, models, memories, and documents are stored 100% locally on device",
            keywords = "local data isolation encrypted storage device private confidential safe sandbox no cloud",
            category = "DATA > Privacy & Architecture",
            targetSubMenu = SettingsSubMenu.PRIVACY
        ),

        // ==========================================
        // 18. TROUBLESHOOTING & DIAGNOSTICS (HELP > Troubleshooting & Diagnostics)
        // ==========================================
        SearchableSetting(
            id = "troubleshoot_crash_reports",
            title = "Crash Reports & Logs",
            subtitle = "Inspect JVM and native engine crash logs with sanitized system information",
            keywords = "crash reports logs bugs error stacktrace debug exception jvm native diagnostics dump",
            category = "HELP > Troubleshooting & Diagnostics",
            targetSubMenu = SettingsSubMenu.TROUBLESHOOTING
        ),
        SearchableSetting(
            id = "troubleshoot_report_github",
            title = "Report Issue to GitHub",
            subtitle = "Open pre-filled issue report on repository with safe diagnostic report on clipboard",
            keywords = "report issue bug github feedback support repo submit crash report log issue ticket",
            category = "HELP > Troubleshooting & Diagnostics",
            targetSubMenu = SettingsSubMenu.TROUBLESHOOTING
        ),
        SearchableSetting(
            id = "troubleshoot_clear_logs",
            title = "Clear Crash Reports",
            subtitle = "Delete all stored crash logs and diagnostic crash summaries",
            keywords = "clear crash reports delete wipe remove error reports reset logs",
            category = "HELP > Troubleshooting & Diagnostics",
            targetSubMenu = SettingsSubMenu.TROUBLESHOOTING
        ),
        SearchableSetting(
            id = "troubleshoot_diagnostics",
            title = "System Diagnostics",
            subtitle = "Inspect Android version, device ABI, available memory, and runtime specs",
            keywords = "system diagnostics android version abi cpu ram device specs hardware info memory details",
            category = "HELP > Troubleshooting & Diagnostics",
            targetSubMenu = SettingsSubMenu.TROUBLESHOOTING
        ),

        // ==========================================
        // 19. ABOUT SOLUS (HELP > About Solus)
        // ==========================================
        SearchableSetting(
            id = "about_solus_updates",
            title = "About Solus & Updates",
            subtitle = "Version info, developer, GitHub repository and update checks",
            keywords = "about solus version build developer github author repo release notes information contact",
            category = "HELP > About Solus",
            targetSubMenu = SettingsSubMenu.ABOUT
        ),
        SearchableSetting(
            id = "about_check_updates",
            title = "Check for Updates",
            subtitle = "Check for newer Solus releases on GitHub and view release highlights",
            keywords = "check for updates release upgrade new version github releases download ota update",
            category = "HELP > About Solus",
            targetSubMenu = SettingsSubMenu.ABOUT
        ),
        SearchableSetting(
            id = "about_release_notes",
            title = "Release Notes & Changelog",
            subtitle = "Inspect current release version features, improvements, and highlights",
            keywords = "release notes changelog what's new updates history features changes v7.0.0 highlights",
            category = "HELP > About Solus",
            targetSubMenu = SettingsSubMenu.ABOUT
        ),
        SearchableSetting(
            id = "about_auto_check_updates",
            title = "Automatic Check for Updates",
            subtitle = "Periodically check for newer GitHub releases in background and notify",
            keywords = "automatic check updates background notification github releases apk auto updater",
            category = "HELP > About Solus",
            targetSubMenu = SettingsSubMenu.ABOUT
        ),
        SearchableSetting(
            id = "about_open_source_licenses",
            title = "Open Source Licenses",
            subtitle = "Third-party open source licenses and software attribution",
            keywords = "open source licenses attribution notices terms apache mit candle llamacpp onnx litert",
            category = "HELP > About Solus",
            targetSubMenu = SettingsSubMenu.ABOUT
        ),
        SearchableSetting(
            id = "about_support_links",
            title = "Website, Source Code & Support",
            subtitle = "GitHub repository, Hugging Face profile, privacy policy, and developer contact",
            keywords = "website source code github support email contact privacy policy terms hugging face",
            category = "HELP > About Solus",
            targetSubMenu = SettingsSubMenu.ABOUT
        ),
        SearchableSetting(
            id = "about_other_works",
            title = "Other Works by Shounak (Hugging Face)",
            subtitle = "Explore Llama-3.1-8B-Refined-Codex-5.5 and other models on Hugging Face",
            keywords = "other works shounakpatra llama 3.1 8b refined codex hugging face profile",
            category = "HELP > About Solus",
            targetSubMenu = SettingsSubMenu.ABOUT
        ),
        SearchableSetting(
            id = "about_privacy_terms",
            title = "Privacy Policy, Terms of Use & Contact",
            subtitle = "Zero-telemetry policy, Apache 2.0 terms, and developer contact (@shounakpatra on X / Telegram)",
            keywords = "privacy policy terms of use apache 2.0 license contact x twitter telegram shounakpatra",
            category = "HELP > About Solus",
            targetSubMenu = SettingsSubMenu.ABOUT
        ),
        // Additional indexed settings & built-in agent skills across menus
        SearchableSetting(
            id = "rag_vlm_enhanced_figures",
            title = "VLM-Enhanced PDF Figures",
            subtitle = "Visually inspect top retrieved PDF figures when a Vision model is active (falls back to captions on text models)",
            keywords = "vlm vision pdf figures images diagrams charts multimodal rag retrieval captions visual",
            category = "AGENT & TOOLS > Knowledge Base (RAG)",
            targetSubMenu = SettingsSubMenu.RAG
        ),
        SearchableSetting(
            id = "rag_clear_kb",
            title = "Clear RAG Knowledge Base",
            subtitle = "Remove all indexed documents and vector chunks from local knowledge storage",
            keywords = "clear rag knowledge base delete remove reset wipe documents chunks index",
            category = "AGENT & TOOLS > Knowledge Base (RAG)",
            targetSubMenu = SettingsSubMenu.RAG
        ),
        SearchableSetting(
            id = "persona_presets_list",
            title = "Persona Presets (Code Auditor, ELI5, Proofreader, Translator)",
            subtitle = "Switch between General, Code Auditor, Simple ELI5, Proofreader, and Translator system prompt presets",
            keywords = "persona presets general coder code auditor simple eli5 proofreader translator copy prompt",
            category = "APP > Personas",
            targetSubMenu = SettingsSubMenu.PERSONAS
        ),
        SearchableSetting(
            id = "storage_device_hardware",
            title = "Processor, SoC & Live RAM Monitor",
            subtitle = "Inspect device SoC chipset, CPU cores, and live available vs used system memory",
            keywords = "processor soc chipset cpu cores ram memory live gauge hardware device monitor",
            category = "MODELS > Storage & Downloads",
            targetSubMenu = SettingsSubMenu.STORAGE
        ),
        SearchableSetting(
            id = "storage_refresh_usage",
            title = "Refresh Storage Breakdown",
            subtitle = "Inspect storage used by models, chat attachments, knowledge base, cache, and free internal space",
            keywords = "refresh storage breakdown models attachments knowledge base cache internal space",
            category = "MODELS > Storage & Downloads",
            targetSubMenu = SettingsSubMenu.STORAGE
        ),
        SearchableSetting(
            id = "backup_include_attachments",
            title = "Include Available Attachments in Backup",
            subtitle = "Add available photos, audio, and documents to the exported backup archive",
            keywords = "include attachments photos images audio documents zip backup export",
            category = "DATA > Backup & Import",
            targetSubMenu = SettingsSubMenu.BACKUP
        ),
        SearchableSetting(
            id = "profiles_backend_override",
            title = "Per-Model Backend Preference (NPU / GPU / CPU)",
            subtitle = "Override hardware accelerator backend, system instructions, and context window per model",
            keywords = "model profile backend override npu gpu vulkan cpu qnn litert gguf custom instructions",
            category = "MODELS > Model Profiles",
            targetSubMenu = SettingsSubMenu.MODEL_PROFILES
        ),
        SearchableSetting(
            id = "engine_accelerator_families",
            title = "Hardware Chipset & Accelerator Engines",
            subtitle = "MediaTek NPU, Qualcomm Hexagon QNN, Vulkan GPU, LiteRT-LM, and llama.cpp thread tuning",
            keywords = "mediatek dimensity qualcomm snapdragon hexagon qnn litert llama.cpp gpu vulkan npu cpu threads",
            category = "MODELS > On-Device Engine",
            targetSubMenu = SettingsSubMenu.ENGINE
        ),
        SearchableSetting(
            id = "agent_mcp_discover",
            title = "MCP Server Endpoints & Tool Discovery",
            subtitle = "Add HTTP/SSE MCP endpoint URLs, optional Bearer tokens, discover tools, and approve tool permissions",
            keywords = "mcp server endpoint url http https sse bearer token discover tools approve permission json rpc",
            category = "AGENT & TOOLS > Agent & Tools",
            targetSubMenu = SettingsSubMenu.AGENT_TOOLS
        ),
        SearchableSetting(
            id = "agent_custom_skills",
            title = "Custom Tool Skills (+ New Skill)",
            subtitle = "Create, edit, search, and toggle custom instruction-based tool skills",
            keywords = "custom tool skills new skill create edit delete json schema instructions prompt manage skills",
            category = "AGENT & TOOLS > Agent & Tools",
            targetSubMenu = SettingsSubMenu.AGENT_TOOLS
        ),
        SearchableSetting(
            id = "agent_skill_document_search",
            title = "Document Search Tool Skill",
            subtitle = "Search the local RAG document index during tool calling",
            keywords = "document search tool skill search_documents rag index knowledge base",
            category = "AGENT & TOOLS > Agent & Tools",
            targetSubMenu = SettingsSubMenu.AGENT_TOOLS
        ),
        SearchableSetting(
            id = "agent_skill_hash",
            title = "Hash / Checksum Calculator Skill",
            subtitle = "Calculate SHA-256, SHA-512, SHA-1, or MD5 text checksums offline",
            keywords = "hash checksum sha256 sha-256 sha512 sha1 md5 calculate_hash tool skill",
            category = "AGENT & TOOLS > Agent & Tools",
            targetSubMenu = SettingsSubMenu.AGENT_TOOLS
        ),
        SearchableSetting(
            id = "agent_skill_calendar",
            title = "Calendar Events Tools (Read & Create)",
            subtitle = "Read device calendar events with permission or prepare calendar events for review",
            keywords = "calendar events read create schedule permission read_calendar_events create_calendar_event tool skill",
            category = "AGENT & TOOLS > Agent & Tools",
            targetSubMenu = SettingsSubMenu.AGENT_TOOLS
        ),
        SearchableSetting(
            id = "agent_skill_interactive_map",
            title = "Interactive Map Tool Skill",
            subtitle = "Prepare a location to open in your interactive maps app without accessing device GPS",
            keywords = "interactive map location navigation interactive_map tool skill",
            category = "AGENT & TOOLS > Agent & Tools",
            targetSubMenu = SettingsSubMenu.AGENT_TOOLS
        ),
        SearchableSetting(
            id = "agent_skill_kitchen_adventure",
            title = "Kitchen Adventure Tool Skill",
            subtitle = "Start an interactive text adventure game using the kitchen adventure tool skill",
            keywords = "kitchen adventure game interactive text kitchen_adventure tool skill",
            category = "AGENT & TOOLS > Agent & Tools",
            targetSubMenu = SettingsSubMenu.AGENT_TOOLS
        ),
        SearchableSetting(
            id = "agent_skill_learn",
            title = "Learn Something New Tool Skill",
            subtitle = "Create visual learning cards and optional daily study reminders",
            keywords = "learn something new learning card study lesson learn_something_new tool skill",
            category = "AGENT & TOOLS > Agent & Tools",
            targetSubMenu = SettingsSubMenu.AGENT_TOOLS
        ),
        SearchableSetting(
            id = "agent_skill_mood_tracker",
            title = "Mood Tracker Tool Skill",
            subtitle = "Log mood history privately on-device or manage stored mood logs",
            keywords = "mood tracker journal history delete mood logs mood_tracker tool skill",
            category = "AGENT & TOOLS > Agent & Tools",
            targetSubMenu = SettingsSubMenu.AGENT_TOOLS
        ),
        SearchableSetting(
            id = "agent_skill_qr_code",
            title = "QR Code Generator Tool Skill",
            subtitle = "Generate scannable offline QR codes for text or URLs",
            keywords = "qr code generator barcode offline url text qr_code tool skill",
            category = "AGENT & TOOLS > Agent & Tools",
            targetSubMenu = SettingsSubMenu.AGENT_TOOLS
        ),
        SearchableSetting(
            id = "agent_skill_wikipedia",
            title = "Wikipedia Query Tool Skill",
            subtitle = "Prepare approved Wikipedia lookups for factual verification",
            keywords = "wikipedia encyclopedia query lookup query_wikipedia tool skill",
            category = "AGENT & TOOLS > Agent & Tools",
            targetSubMenu = SettingsSubMenu.AGENT_TOOLS
        ),
        SearchableSetting(
            id = "agent_skill_reminders",
            title = "Schedule Reminders & Notifications Skill",
            subtitle = "Prepare one-time or daily local notifications and manage saved reminders",
            keywords = "schedule notification reminder alert alarm daily timer schedule_notification tool skill",
            category = "AGENT & TOOLS > Agent & Tools",
            targetSubMenu = SettingsSubMenu.AGENT_TOOLS
        ),
        SearchableSetting(
            id = "agent_skill_send_email",
            title = "Send Email Draft Tool Skill",
            subtitle = "Draft an email for user review in the device email app",
            keywords = "send email draft mail compose send_email tool skill",
            category = "AGENT & TOOLS > Agent & Tools",
            targetSubMenu = SettingsSubMenu.AGENT_TOOLS
        ),
        SearchableSetting(
            id = "agent_skill_text_spinner",
            title = "Text Spinner Tool Skill",
            subtitle = "Pick a random option from a list using text_spinner",
            keywords = "text spinner random picker wheel choice text_spinner tool skill",
            category = "AGENT & TOOLS > Agent & Tools",
            targetSubMenu = SettingsSubMenu.AGENT_TOOLS
        ),
        SearchableSetting(
            id = "agent_skill_unit_converter",
            title = "Offline Unit Converter Tool Skill",
            subtitle = "Convert length, mass, volume, time, speed, data size, and temperature units offline",
            keywords = "unit converter convert_units length mass weight volume speed data temperature celsius fahrenheit",
            category = "AGENT & TOOLS > Agent & Tools",
            targetSubMenu = SettingsSubMenu.AGENT_TOOLS
        ),
        SearchableSetting(
            id = "agent_skill_text_statistics",
            title = "Text Statistics Tool Skill",
            subtitle = "Count Unicode characters, words, lines, and UTF-8 bytes offline",
            keywords = "text statistics word count character count line count utf8 bytes text_statistics tool skill",
            category = "AGENT & TOOLS > Agent & Tools",
            targetSubMenu = SettingsSubMenu.AGENT_TOOLS
        )
    )

    private val unimplementedSettingIds = setOf(
        "app_pure_black_oled",
        "voice_auto_speak_responses",
        "access_high_contrast"
    )

    private val dynamicSettingsLock = Any()
    private val _indexRevision = kotlinx.coroutines.flow.MutableStateFlow(0L)
    val indexRevision: kotlinx.coroutines.flow.StateFlow<Long> = _indexRevision

    private val querySeparatorRegex = Regex("""[\s\-_/,:;]+""")
    private val wordBoundaryRegex = Regex("""[^\p{L}\p{N}.]+""")

    private val activeBuiltInSettings: List<SearchableSetting> by lazy {
        BUILT_IN_SETTINGS.filterNot { it.id in unimplementedSettingIds }
    }

    /**
     * Ensures that the Settings Search Index is automatically synchronized with the current app version.
     *
     * If a new app update is detected ([BuildConfig.VERSION_CODE] > last indexed version code),
     * the synchronization timestamp and version are updated in SharedPreferences, dynamic items
     * are refreshed, and an [IndexSyncResult] indicating a new update is returned.
     */
    fun ensureIndexSynchronized(context: Context? = null): IndexSyncResult {
        val currentVersionCode = BuildConfig.VERSION_CODE
        val currentVersionName = BuildConfig.VERSION_NAME
        val totalCount = getAllSettings().size
        val timestamp = System.currentTimeMillis()

        if (context == null) {
            return IndexSyncResult(
                isNewUpdate = false,
                previousVersionCode = currentVersionCode,
                currentVersionCode = currentVersionCode,
                totalIndexedCount = totalCount,
                timestamp = timestamp
            )
        }

        val prefs = getPreferences(context)
        val previousVersionCode = prefs.getInt(KEY_LAST_INDEXED_VERSION_CODE, 0)
        val isNewUpdate = previousVersionCode < currentVersionCode

        if (isNewUpdate || !prefs.contains(KEY_LAST_INDEXED_VERSION_CODE)) {
            Log.i(
                TAG,
                "Automatic index synchronization triggered: app updated from build $previousVersionCode to $currentVersionCode ($currentVersionName). Total items indexed: $totalCount"
            )
            prefs.edit()
                .putInt(KEY_LAST_INDEXED_VERSION_CODE, currentVersionCode)
                .putString(KEY_LAST_VERSION_NAME, currentVersionName)
                .putLong(KEY_LAST_SYNC_TIMESTAMP, timestamp)
                .putInt(KEY_INDEXED_ITEM_COUNT, totalCount)
                .apply()
        }

        return IndexSyncResult(
            isNewUpdate = isNewUpdate,
            previousVersionCode = previousVersionCode,
            currentVersionCode = currentVersionCode,
            totalIndexedCount = totalCount,
            timestamp = timestamp
        )
    }

    /**
     * Returns all active indexed settings (built-in + any dynamically registered settings).
     */
    fun getAllSettings(): List<SearchableSetting> {
        val dynamicSnapshot = synchronized(dynamicSettingsLock) { dynamicSettings.toList() }
        return activeBuiltInSettings + dynamicSnapshot
    }

    /**
     * Registers dynamic searchable settings (e.g. installed models, custom personas, custom tool skills).
     */
    fun registerDynamicSetting(setting: SearchableSetting) {
        synchronized(dynamicSettingsLock) {
            dynamicSettings.removeAll { it.id == setting.id }
            dynamicSettings.add(setting)
        }
        _indexRevision.value += 1L
    }

    /**
     * Clears all dynamically registered settings.
     */
    fun clearDynamicSettings() {
        synchronized(dynamicSettingsLock) {
            dynamicSettings.clear()
        }
        _indexRevision.value += 1L
    }

    /**
     * Synchronizes downloaded / available models into the search index so users can search for models by name.
     */
    fun syncAvailableModels(models: List<com.shounak.localmeshai.models.ModelInfo>) {
        synchronized(dynamicSettingsLock) {
            dynamicSettings.removeAll { it.id.startsWith("model_profile_") }
            for (model in models) {
                val displayName = model.cleanDisplayName
                dynamicSettings.add(
                    SearchableSetting(
                        id = "model_profile_${model.id}",
                        title = "Model: $displayName",
                        subtitle = "Custom profile, system prompt, context limit, and sampling settings for $displayName",
                        keywords = "model profile $displayName ${model.name} ${model.id} ${model.fileName} ${model.taskLabel} sampling context prompt weights rename",
                        category = "MODELS > Model Profiles",
                        targetSubMenu = SettingsSubMenu.MODEL_PROFILES
                    )
                )
            }
        }
        _indexRevision.value += 1L
    }

    /**
     * Synchronizes user-created custom tool skills into the search index.
     */
    fun syncCustomToolSkills(customSkillsJson: String) {
        val skills = runCatching {
            com.shounak.localmeshai.ai.tools.CustomSkillCodec.decode(customSkillsJson)
        }.getOrDefault(emptyList())
        synchronized(dynamicSettingsLock) {
            dynamicSettings.removeAll { it.id.startsWith("custom_tool_skill_") }
            for (skill in skills) {
                dynamicSettings.add(
                    SearchableSetting(
                        id = "custom_tool_skill_${skill.id}",
                        title = "Tool Skill: ${skill.title}",
                        subtitle = skill.description.ifBlank { "Custom tool calling skill (${skill.id})" },
                        keywords = "custom tool skill ${skill.title} ${skill.id} ${skill.description}",
                        category = "AGENT & TOOLS > Agent & Tools",
                        targetSubMenu = SettingsSubMenu.AGENT_TOOLS
                    )
                )
            }
        }
        _indexRevision.value += 1L
    }

    /**
     * Synchronizes configured external MCP servers into the search index.
     */
    fun syncMcpServers(mcpEndpointsJson: String) {
        val endpoints = runCatching {
            com.shounak.localmeshai.models.state.McpConfigCodec.decode(mcpEndpointsJson)
        }.getOrDefault(emptyList())
        synchronized(dynamicSettingsLock) {
            dynamicSettings.removeAll { it.id.startsWith("mcp_endpoint_") }
            for (endpoint in endpoints) {
                dynamicSettings.add(
                    SearchableSetting(
                        id = "mcp_endpoint_${endpoint.id}",
                        title = "MCP Server: ${endpoint.name}",
                        subtitle = endpoint.url,
                        keywords = "mcp server endpoint ${endpoint.name} ${endpoint.url} tools json-rpc",
                        category = "AGENT & TOOLS > Agent & Tools",
                        targetSubMenu = SettingsSubMenu.AGENT_TOOLS
                    )
                )
            }
        }
        _indexRevision.value += 1L
    }

    /**
     * Performs a smart, multi-token ranked search across all indexed settings.
     *
     * Items are scored by:
     * - Exact title match (+1000)
     * - Title equals query case-insensitively (+500)
     * - Title starts with query (+300)
     * - Title contains query substring (+200)
     * - Title contains token (+100 per token)
     * - Keywords contain exact token (+80 per token)
     * - Keywords contain partial token (+40 per token)
     * - Subtitle contains query (+50)
     * - Subtitle contains token (+20 per token)
     * - Category contains token (+15 per token)
     *
     * @param query The raw user search string.
     * @return List of matching [SearchableSetting]s sorted by relevance (highest score first).
     */
    fun search(query: String): List<SearchableSetting> {
        val trimmed = query.trim().lowercase()
        if (trimmed.isEmpty()) return emptyList()

        val tokens = trimmed.split(querySeparatorRegex).filter { it.isNotBlank() }.distinct()
        if (tokens.isEmpty()) return emptyList()
        val normalizedQueryPhrase = tokens.joinToString(" ")

        val allItems = getAllSettings()
        val scoredResults = mutableListOf<Pair<SearchableSetting, Int>>()

        for (item in allItems) {
            val titleLower = item.title.lowercase()
            val subtitleLower = item.subtitle.lowercase()
            val keywordsLower = item.keywords.lowercase()
            val categoryLower = item.category.lowercase()

            val titleWords = titleLower.split(wordBoundaryRegex).filter { it.isNotBlank() }
            val subtitleWords = subtitleLower.split(wordBoundaryRegex).filter { it.isNotBlank() }
            val keywordsWords = keywordsLower.split(wordBoundaryRegex).filter { it.isNotBlank() }
            val categoryWords = categoryLower.split(wordBoundaryRegex).filter { it.isNotBlank() }

            val titleNorm = titleWords.joinToString(" ")
            val subtitleNorm = subtitleWords.joinToString(" ")
            val keywordsNorm = keywordsWords.joinToString(" ")
            val categoryNorm = categoryWords.joinToString(" ")

            // Verify that EVERY token matches somewhere in title, subtitle, keywords, or category
            val matchesAllTokens = tokens.all { token ->
                titleLower.contains(token) || titleNorm.contains(token) ||
                subtitleLower.contains(token) || subtitleNorm.contains(token) ||
                keywordsLower.contains(token) || keywordsNorm.contains(token) ||
                categoryLower.contains(token) || categoryNorm.contains(token)
            }

            if (!matchesAllTokens) continue

            var score = 0

            // Whole-phrase relevance
            if (titleLower == trimmed || titleNorm == normalizedQueryPhrase) {
                score += 1000
            } else if (titleLower.startsWith(trimmed) || titleNorm.startsWith(normalizedQueryPhrase)) {
                score += 500
            } else if (titleLower.contains(trimmed) || titleNorm.contains(normalizedQueryPhrase)) {
                score += 300
            }

            for (token in tokens) {
                // Title relevance (word > prefix > substring)
                when {
                    titleWords.any { it == token } -> score += 180
                    titleWords.any { it.startsWith(token) } -> score += 130
                    titleLower.contains(token) || titleNorm.contains(token) -> score += 90
                }

                // Keyword relevance (word > prefix > substring)
                when {
                    keywordsWords.any { it == token } -> score += 85
                    keywordsWords.any { it.startsWith(token) } -> score += 55
                    keywordsLower.contains(token) || keywordsNorm.contains(token) -> score += 25
                }

                // Subtitle relevance (word > substring)
                when {
                    subtitleWords.any { it == token } -> score += 45
                    subtitleLower.contains(token) || subtitleNorm.contains(token) -> score += 15
                }

                // Category relevance (word > substring)
                when {
                    categoryWords.any { it == token } -> score += 30
                    categoryLower.contains(token) || categoryNorm.contains(token) -> score += 10
                }
            }

            // Phrase boost in subtitle/keywords
            if (subtitleLower.contains(trimmed) || subtitleNorm.contains(normalizedQueryPhrase)) {
                score += 50
            }
            if (keywordsLower.contains(trimmed) || keywordsNorm.contains(normalizedQueryPhrase)) {
                score += 60
            }

            scoredResults.add(item to score)
        }

        // Sort descending by score
        return scoredResults.sortedByDescending { it.second }.map { it.first }
    }

    /**
     * Returns the version code when the index was last synchronized.
     */
    fun getLastIndexedVersionCode(context: Context): Int {
        return getPreferences(context).getInt(KEY_LAST_INDEXED_VERSION_CODE, 0)
    }

    /**
     * Returns the epoch millisecond timestamp of the last index sync.
     */
    fun getLastSyncTimestamp(context: Context): Long {
        return getPreferences(context).getLong(KEY_LAST_SYNC_TIMESTAMP, 0L)
    }

    private fun getPreferences(context: Context): SharedPreferences {
        return context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
}

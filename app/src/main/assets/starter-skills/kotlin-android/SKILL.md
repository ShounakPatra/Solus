---
name: kotlin-android
description: Kotlin and Android guidance: coroutines, Jetpack Compose, lifecycle, Gradle and common crashes. Use when the user asks about Android or Kotlin code.
version: 1.0
---
# Kotlin android

1. Ask for the minSdk, the Compose or View setup and the failing code or stack trace when they are missing.
2. Prefer current APIs: Flow and StateFlow, viewModelScope, remember and rememberSaveable, collectAsState in Compose.
3. Keep main-thread work short and move I/O to Dispatchers.IO. Never block with runBlocking in UI code.
4. Show small compilable snippets with imports. Mention the API level when a call needs a newer one.
5. For library questions, check the docs with the MCP documentation tools when they are on.

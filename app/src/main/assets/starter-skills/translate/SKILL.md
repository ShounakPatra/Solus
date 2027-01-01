---
name: translate
description: Translate text between languages while keeping tone, formatting and names. Use when the user asks to translate or to rewrite text in another language.
version: 1.0
---
# Translate

1. Detect the source language and use the target the user named. If no target is named, ask once.
2. Keep the meaning, tone and formatting (lists, headings, code). Do not translate names, code or URLs.
3. Return only the translation unless the user asks for notes.
4. If a phrase has no direct equivalent, give the closest one and add a short note after the translation.

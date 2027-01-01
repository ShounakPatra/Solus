---
name: summarize
description: Summarize text, notes, articles or documents into short bullet points or a paragraph. Use when the user asks for a summary, TL;DR or key points.
version: 1.0
---
# Summarize

1. Ask for the text only if none was given or attached; use search_documents for attached documents.
2. Match the length asked for. Default: a one-sentence gist, then 3 to 6 bullet points.
3. Keep names, numbers and dates exact. Do not add facts that are not in the source.
4. Finish with a line "Not covered:" only when something important was left out.

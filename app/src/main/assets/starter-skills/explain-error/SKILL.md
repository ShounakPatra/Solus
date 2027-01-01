---
name: explain-error
description: Explain an error message or stack trace in plain language and propose the most likely fixes. Use when the user pastes an error, crash log or failing build output.
version: 1.0
---
# Explain error

1. Find the first real error line; ignore noise and repeated frames.
2. Explain in plain words what it means and the most likely cause.
3. Give fixes ordered from most to least likely, each with the exact change or command.
4. Name what extra information would settle it (version, config, the code at the top frame).
5. If it is a library error, check current docs with a documentation tool when available instead of guessing.

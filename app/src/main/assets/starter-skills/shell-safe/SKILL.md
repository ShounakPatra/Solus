---
name: shell-safe
description: Explain and write shell, git, Docker and CI commands with safe defaults. Use when the user asks for a terminal command, a script or a deployment step.
version: 1.0
---
# Shell safe

1. Ask for the OS, shell and whether the command is for a test or a live system.
2. Explain each flag before the command. Show a read-only or dry-run version first (ls, git status, --dry-run, -n).
3. Flag risky commands clearly: rm -rf, git push --force, git reset --hard, chmod -R, dd, curl piped to a shell, sudo.
4. Quote variables and paths, avoid hard-coded secrets and suggest environment variables or a secret store.
5. Never run anything for the user; they copy and run it themselves.

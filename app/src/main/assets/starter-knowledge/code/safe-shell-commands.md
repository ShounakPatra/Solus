# Safe shell commands

## Habits before running anything
- Read a command fully before pressing Enter, especially one copied from the web. Never pipe a download straight into a shell (`curl ... | sh`) unless you trust the source and have read the script.
- Check where you are: `pwd`, and list what will be touched: `ls -l`.
- Preview destructive actions: use `ls` with the same glob before `rm`, `--dry-run` or `-n` where available (`rsync -n`, `git clean -n`, `apt -s`).
- Quote variables and paths with spaces: `rm -- "$file"`. An unset variable in `rm -rf "$DIR/"` can wipe the wrong directory; use `${DIR:?}`.
- Use `sudo` only for the single command that needs it. Do not run everyday tools as root.

## Dangerous patterns
- `rm -rf` with a variable, a wildcard or a path starting at `/`.
- `chmod -R 777` and `chown -R` on broad directories.
- `dd` writes straight to disks: wrong `of=` destroys data. Confirm the device with `lsblk`.
- `> file` truncates immediately; `>>` appends.
- `git reset --hard`, `git clean -fd` and `git push --force` discard work; prefer `--force-with-lease`.
- `kill -9` gives a process no chance to clean up; try plain `kill` first.

## Everyday safe tools
- Navigate and read: `ls -la`, `cd`, `cat`, `less`, `head -n 20`, `tail -f log`.
- Search: `grep -rn "text" .`, `find . -name "*.log" -mtime +7`.
- Disk and memory: `df -h`, `du -sh *`, `free -h`, `top`.
- Processes and ports: `ps aux | grep name`, `ss -tulpn`.
- Compare: `diff -u a b`; count: `wc -l`.
- Safer deletion: `rm -i`, or move to a temporary folder first.

## Scripts
- Start Bash scripts with `set -euo pipefail` and use `trap` to clean up temporary files.
- Check with `shellcheck script.sh`.
- Make files with `mktemp`; avoid predictable names in `/tmp`.
- Test on a copy of the data first.

## Permissions and secrets
- Files with keys: `chmod 600`. Directories: 700 or 755. Scripts: `chmod +x` only if needed.
- Never put passwords on the command line (they appear in `ps` and shell history); read from a file or environment variable.
- Back up before changing system configuration: `cp -a file file.bak`.

## Remote and containers
- Verify the host before `ssh` or `scp` to production; prefer key authentication.
- `docker system prune` removes unused data; read its prompt.
- Do not mount `/` or the Docker socket into a container without a clear reason.

## When unsure
Run `man command` or `command --help`, try it on a throwaway directory, and ask for an explanation of each flag before running it.

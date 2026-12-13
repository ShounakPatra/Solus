#!/usr/bin/env python3
"""Audit and report upstream drift for Solus's vendored C++ native dependencies."""

from __future__ import annotations

import argparse
import json
import os
import pathlib
import re
import subprocess
import sys
import urllib.error
import urllib.request
from typing import Any

DEFAULT_MANIFEST = pathlib.Path(__file__).resolve().parent / "native_deps_manifest.json"
DEFAULT_CMAKE = (
    pathlib.Path(__file__).resolve().parent.parent / "app/src/main/cpp/CMakeLists.txt"
)


def load_manifest(path: pathlib.Path = DEFAULT_MANIFEST) -> dict[str, Any]:
    with path.open("r", encoding="utf-8") as fh:
        data = json.load(fh)
    if not isinstance(data, dict) or not isinstance(data.get("dependencies"), list):
        raise ValueError(f"Invalid manifest format in {path}")
    return data


def read_cmake_pin(cmake_path: pathlib.Path, var_name: str) -> str | None:
    if not cmake_path.is_file():
        return None
    text = cmake_path.read_text(encoding="utf-8")
    pattern = rf'set\(\s*{re.escape(var_name)}\s+"([0-9a-fA-F]{{40}})"\s*\)'
    match = re.search(pattern, text)
    return match.group(1) if match else None


def validate_manifest_pins(
    manifest: dict[str, Any],
    repo_root: pathlib.Path,
    cmake_path: pathlib.Path = DEFAULT_CMAKE,
    check_local_dirs: bool = True,
) -> list[str]:
    errors: list[str] = []
    sha_re = re.compile(r"^[0-9a-f]{40}$")
    for dep in manifest["dependencies"]:
        name = dep.get("name", "<unknown>")
        sha = dep.get("pinned_sha", "")
        if not sha_re.match(sha):
            errors.append(f"{name}: invalid pinned_sha {sha!r}")
        if check_local_dirs:
            local_dir = repo_root / dep.get("local_path", "")
            if not local_dir.is_dir():
                errors.append(f"{name}: missing local_path {local_dir}")
        cmake_var = dep.get("cmake_pin_var")
        if cmake_var:
            cmake_sha = read_cmake_pin(cmake_path, cmake_var)
            if cmake_sha != sha:
                errors.append(
                    f"{name}: manifest pinned_sha {sha} disagrees with "
                    f"{cmake_var}={cmake_sha!r} in {cmake_path}"
                )
    return errors


def fetch_remote_head_sha(upstream_url: str, timeout_sec: int = 20) -> str:
    proc = subprocess.run(
        ["git", "ls-remote", upstream_url, "HEAD"],
        check=True,
        capture_output=True,
        text=True,
        timeout=timeout_sec,
    )
    for line in proc.stdout.splitlines():
        parts = line.strip().split()
        if len(parts) >= 2 and parts[1] == "HEAD":
            return parts[0]
    raise RuntimeError(f"HEAD ref not returned by git ls-remote for {upstream_url}")


def fetch_github_compare(
    upstream_repo: str,
    base_sha: str,
    head_sha: str,
    token: str | None = None,
    timeout_sec: int = 15,
) -> dict[str, Any] | None:
    if base_sha == head_sha:
        return {"behind_by": 0, "ahead_by": 0, "total_commits": 0, "html_url": None}
    url = f"https://api.github.com/repos/{upstream_repo}/compare/{base_sha}...{head_sha}"
    headers = {
        "User-Agent": "solus-native-deps-drift",
        "Accept": "application/vnd.github+json",
    }
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = urllib.request.Request(url, headers=headers)
    try:
        with urllib.request.urlopen(req, timeout=timeout_sec) as resp:
            payload = json.loads(resp.read().decode("utf-8"))
        return {
            "behind_by": payload.get("ahead_by"),
            "total_commits": payload.get("total_commits"),
            "html_url": payload.get("html_url"),
        }
    except (urllib.error.URLError, TimeoutError, json.JSONDecodeError):
        return None


def evaluate_drift(
    manifest: dict[str, Any],
    repo_root: pathlib.Path,
    cmake_path: pathlib.Path = DEFAULT_CMAKE,
    head_resolver=fetch_remote_head_sha,
    compare_resolver=fetch_github_compare,
    token: str | None = None,
    check_local_dirs: bool = True,
) -> dict[str, Any]:
    validation_errors = validate_manifest_pins(
        manifest,
        repo_root,
        cmake_path,
        check_local_dirs=check_local_dirs,
    )
    if validation_errors:
        raise ValueError("; ".join(validation_errors))

    results: list[dict[str, Any]] = []
    any_drifted = False
    for dep in manifest["dependencies"]:
        pinned = dep["pinned_sha"]
        head_sha = head_resolver(dep["upstream_url"])
        drifted = head_sha != pinned
        if drifted:
            any_drifted = True
        compare = compare_resolver(dep["upstream_repo"], pinned, head_sha, token) if compare_resolver else None
        results.append(
            {
                "name": dep["name"],
                "local_path": dep["local_path"],
                "upstream_repo": dep["upstream_repo"],
                "pinned_sha": pinned,
                "upstream_head_sha": head_sha,
                "drifted": drifted,
                "behind_by": compare.get("behind_by") if compare else (0 if not drifted else None),
                "compare_url": compare.get("html_url") if compare else None,
                "pin_confidence": dep.get("pin_confidence"),
                "pinned_ref": dep.get("pinned_ref"),
            }
        )

    return {
        "drifted": any_drifted,
        "dependencies": results,
    }


def render_markdown_report(report: dict[str, Any]) -> str:
    lines = [
        "### Vendored Native Dependency Drift Report",
        "",
        "| Vendored Path | Upstream Repo | Pinned SHA | Upstream HEAD | Drift Status |",
        "|---|---|---|---|---|",
    ]
    for dep in report["dependencies"]:
        pinned_short = f"`{dep['pinned_sha'][:12]}`"
        head_short = f"`{dep['upstream_head_sha'][:12]}`"
        if not dep["drifted"]:
            status = "Up to date"
        else:
            behind = dep.get("behind_by")
            behind_text = f" ({behind} commits behind)" if isinstance(behind, int) else ""
            compare_url = dep.get("compare_url")
            if compare_url:
                status = f"[Behind upstream HEAD{behind_text}]({compare_url})"
            else:
                status = f"Behind upstream HEAD{behind_text}"
        lines.append(
            f"| `{dep['local_path']}` | `{dep['upstream_repo']}` | {pinned_short} | {head_short} | {status} |"
        )
    lines.append("")
    return "\n".join(lines)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest", type=pathlib.Path, default=DEFAULT_MANIFEST)
    parser.add_argument("--cmake", type=pathlib.Path, default=DEFAULT_CMAKE)
    parser.add_argument("--repo-root", type=pathlib.Path, default=DEFAULT_CMAKE.parents[4])
    parser.add_argument(
        "--offline-validate",
        action="store_true",
        help="Validate manifest schema and CMake pins without network queries.",
    )
    parser.add_argument("--json-out", type=pathlib.Path)
    parser.add_argument("--markdown-out", type=pathlib.Path)
    parser.add_argument(
        "--skip-local-dir-check",
        action="store_true",
        help="Skip verifying local vendored directories (useful for sparse CI checkouts).",
    )
    parser.add_argument(
        "--fail-on-drift",
        action="store_true",
        help="Exit with code 2 when any dependency is behind upstream HEAD.",
    )
    args = parser.parse_args(argv)

    manifest = load_manifest(args.manifest)
    check_local_dirs = not args.skip_local_dir_check
    if args.offline_validate:
        errors = validate_manifest_pins(
            manifest,
            args.repo_root,
            args.cmake,
            check_local_dirs=check_local_dirs,
        )
        if errors:
            for err in errors:
                print(f"ERROR: {err}", file=sys.stderr)
            return 1
        print(f"Manifest OK ({len(manifest['dependencies'])} vendored dependencies verified).")
        return 0

    token = os.environ.get("GITHUB_TOKEN") or os.environ.get("GH_TOKEN")
    report = evaluate_drift(
        manifest=manifest,
        repo_root=args.repo_root,
        cmake_path=args.cmake,
        token=token,
        check_local_dirs=check_local_dirs,
    )
    md = render_markdown_report(report)
    print(md)

    if args.json_out:
        args.json_out.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    if args.markdown_out:
        args.markdown_out.write_text(md + "\n", encoding="utf-8")

    if args.fail_on_drift and report["drifted"]:
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())

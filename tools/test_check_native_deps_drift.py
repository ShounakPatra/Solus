"""Offline tests for tools/check_native_deps_drift.py and tools/native_deps_manifest.json."""

from pathlib import Path
import sys
import unittest

TOOLS_DIR = Path(__file__).resolve().parent
REPO_ROOT = TOOLS_DIR.parent
if str(TOOLS_DIR) not in sys.path:
    sys.path.insert(0, str(TOOLS_DIR))

import check_native_deps_drift as drift


class NativeDepsDriftTest(unittest.TestCase):
    def test_repo_manifest_matches_cmake_pin_and_local_paths(self):
        manifest = drift.load_manifest(TOOLS_DIR / "native_deps_manifest.json")
        errors = drift.validate_manifest_pins(
            manifest=manifest,
            repo_root=REPO_ROOT,
            cmake_path=REPO_ROOT / "app/src/main/cpp/CMakeLists.txt",
        )
        self.assertEqual([], errors)

    def test_cmake_pin_mismatch_fails_validation(self):
        manifest = drift.load_manifest(TOOLS_DIR / "native_deps_manifest.json")
        mutated = {
            "schema_version": manifest["schema_version"],
            "dependencies": [
                {
                    **dep,
                    "pinned_sha": "0" * 40 if dep["name"] == "llama.cpp" else dep["pinned_sha"],
                }
                for dep in manifest["dependencies"]
            ],
        }
        errors = drift.validate_manifest_pins(
            manifest=mutated,
            repo_root=REPO_ROOT,
            cmake_path=REPO_ROOT / "app/src/main/cpp/CMakeLists.txt",
        )
        self.assertTrue(any("SOLUS_LLAMA_UPSTREAM_COMMIT" in e for e in errors))

    def test_evaluate_drift_detects_up_to_date_and_behind_heads(self):
        manifest = drift.load_manifest(TOOLS_DIR / "native_deps_manifest.json")
        report = drift.evaluate_drift(
            manifest=manifest,
            repo_root=REPO_ROOT,
            cmake_path=REPO_ROOT / "app/src/main/cpp/CMakeLists.txt",
            head_resolver=lambda url: (
                "deadbeef" * 5
                if "llama.cpp" in url
                else next(d["pinned_sha"] for d in manifest["dependencies"] if d["upstream_url"] == url)
            ),
            compare_resolver=lambda repo, base, head, _tok: {
                "behind_by": 42,
                "html_url": f"https://github.com/{repo}/compare/{base}...{head}",
            }
            if base != head
            else {"behind_by": 0, "html_url": None},
        )
        self.assertTrue(report["drifted"])
        by_name = {d["name"]: d for d in report["dependencies"]}
        self.assertTrue(by_name["llama.cpp"]["drifted"])
        self.assertEqual(42, by_name["llama.cpp"]["behind_by"])
        self.assertFalse(by_name["Vulkan-Headers"]["drifted"])

        md = drift.render_markdown_report(report)
        self.assertIn("Behind upstream HEAD (42 commits behind)", md)
        self.assertIn("Up to date", md)


if __name__ == "__main__":
    unittest.main()

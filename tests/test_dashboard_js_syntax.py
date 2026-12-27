"""Syntax-check inline JavaScript in the dashboard with Node.js."""
from pathlib import Path
import re
import shutil
import subprocess


def test_dashboard_inline_javascript_parses():
    node = shutil.which("node")
    assert node, "Node.js is required for the dashboard JavaScript syntax check."
    html = Path("dashboard-code/index.html").read_text(encoding="utf-8")
    scripts = re.findall(r"<script\b[^>]*>(.*?)</script\s*>", html, flags=re.IGNORECASE | re.DOTALL)
    inline_scripts = [script for script in scripts if script.strip()]
    assert inline_scripts, "No inline dashboard JavaScript was found."
    for index, script in enumerate(inline_scripts, start=1):
        checked = subprocess.run(
            [node, "--check"],
            input=script,
            text=True,
            capture_output=True,
            check=False,
        )
        assert checked.returncode == 0, (
            f"Dashboard inline script {index} has a JavaScript syntax error:\n"
            f"{checked.stdout}\n{checked.stderr}"
        )

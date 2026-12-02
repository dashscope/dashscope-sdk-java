"""Macros module: build-time values so docs never drift from their source of truth.

- ``{{ sdk_version }}``   <- root pom.xml
- ``{{ release_notes }}`` <- published GitHub Releases (latest-release table
  linking to each release page), refreshed on every docs build.
"""
import json
import os
import posixpath
import re
import urllib.request
from html import escape
from pathlib import Path

_RELEASES_URL = (
    "https://api.github.com/repos/dashscope/dashscope-sdk-java/releases?per_page=20"
)
_RELEASES_PAGE = "https://github.com/dashscope/dashscope-sdk-java/releases"
_RELEASES_SHOWN = 5
# Fetch once per build process; the i18n plugin runs two locale passes.
_RELEASES_CACHE = None


def _fetch_releases():
    """Published releases, newest first; None when the API is unreachable.

    Drafts are excluded so an unpublished release skeleton never leaks into
    the docs. GITHUB_TOKEN (set in CI) only lifts the anonymous rate limit;
    the data is public. Offline builds fall back to a link, never fail.
    """
    global _RELEASES_CACHE
    if _RELEASES_CACHE is not None:
        return _RELEASES_CACHE or None
    headers = {
        "Accept": "application/vnd.github+json",
        "User-Agent": "dashscope-sdk-docs-build",
    }
    token = os.environ.get("GITHUB_TOKEN")
    if token:
        headers["Authorization"] = "Bearer " + token
    try:
        request = urllib.request.Request(_RELEASES_URL, headers=headers)
        with urllib.request.urlopen(request, timeout=10) as response:
            releases = json.load(response)
        releases = [r for r in releases if not r.get("draft")]
        releases.sort(key=lambda r: r.get("published_at") or "", reverse=True)
        _RELEASES_CACHE = releases
        return releases or None
    except Exception:
        _RELEASES_CACHE = []
        return None


def _render_release_notes(lang):
    releases = _fetch_releases()
    zh = lang == "zh"
    if not releases:
        return (
            "构建时未能加载 GitHub Releases，完整变更日志请参阅"
            f"[GitHub Releases]({_RELEASES_PAGE})。"
            if zh
            else "Release notes could not be loaded at build time; see "
            f"[GitHub Releases]({_RELEASES_PAGE}) for the full changelog."
        )
    parts = ["## 近期发布" if zh else "## Recent releases", ""]
    parts.append("| Tag | 说明 |" if zh else "| Tag | Notes |")
    parts.append("| --- | --- |")
    for release in releases[:_RELEASES_SHOWN]:
        tag = release.get("tag_name") or ""
        if release.get("prerelease"):
            tag += "（预发布）" if zh else " (pre-release)"
        date = (release.get("published_at") or "")[:10]
        label = "发布说明" if zh else "Release notes"
        parts.append(
            f"| {tag} | {date} · [{label}]({release.get('html_url')}) |",
        )
    return "\n".join(parts)


def define_env(env):
    text = (Path(env.project_dir) / "pom.xml").read_text(encoding="utf-8")
    m = re.search(
        r"<artifactId>dashscope-sdk-java</artifactId>\s*<version>([^<]+)</version>", text
    )
    env.variables["sdk_version"] = m.group(1) if m else "unknown"

    @env.macro
    def javadoc(label, path=""):
        """Link to generated Javadoc on the same site, including in preview."""
        page_url = env.page.url
        page_dir = page_url if page_url.endswith("/") else posixpath.dirname(page_url)
        target = f"api/com/alibaba/dashscope/{path}" if path else "api/index.html"
        href = posixpath.relpath(target, page_dir or ".")
        # HTML avoids Markdown link resolution: CI mounts Javadoc after MkDocs.
        return f'<a href="{escape(href, quote=True)}">{escape(label)}</a>'


def on_pre_page_macros(env):
    # Only release-notes.md uses {{ release_notes }}; don't hit the network
    # for other pages. i18n folder structure prefixes zh pages with "zh/".
    src = env.page.file.src_uri
    if src.endswith("release-notes.md"):
        lang = "zh" if src.startswith("zh/") else "en"
        env.variables["release_notes"] = _render_release_notes(lang)

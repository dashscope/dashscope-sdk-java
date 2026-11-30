"""Build hook: inject the SDK version from the root pom.xml into the site."""
import re
from pathlib import Path


def on_config(config, **kwargs):
    pom = Path(config.config_file_path).parent / "pom.xml"
    text = pom.read_text(encoding="utf-8")
    # The <version> right after the project artifactId is the SDK version (parent pom
    # coordinates come first, so anchor on the artifactId to skip them).
    m = re.search(
        r"<artifactId>dashscope-sdk-java</artifactId>\s*<version>([^<]+)</version>", text
    )
    config.extra["sdk_version"] = m.group(1) if m else "unknown"
    return config
#!/usr/bin/env bash
# Local docs preview: generate Javadoc into docs/api (gitignored) and serve MkDocs.
# Usage: bash docs/serve.sh   (then open http://127.0.0.1:8000)
set -euo pipefail
cd "$(dirname "$0")/.."
JDK17="${JDK17:-/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home}"
if [ -x "$JDK17/bin/java" ]; then export JAVA_HOME="$JDK17"; fi
mvn -Pdocs -DskipTests -Dgpg.skip=true generate-sources javadoc:javadoc
# Bridge the Javadoc look toward the Material indigo theme (overlay appended to default css).
cat docs/javadoc/material-bridge.css >> target/apidocs/stylesheet.css
rm -rf docs/api && mkdir -p docs/api
cp -R target/apidocs/. docs/api/
python3 -m mkdocs serve
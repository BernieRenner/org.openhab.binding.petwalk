#!/usr/bin/env bash
# Builds the petWALK binding JAR. Uses the user-local JDK 21 / Maven in ~/.local/opt if present.
set -euo pipefail
if [ -x "$HOME/.local/opt/jdk-21/bin/java" ]; then
  export JAVA_HOME="$HOME/.local/opt/jdk-21"
fi
if [ -x "$HOME/.local/opt/maven/bin/mvn" ]; then
  export PATH="$HOME/.local/opt/maven/bin:$PATH"
fi
[ -n "${JAVA_HOME:-}" ] && export PATH="$JAVA_HOME/bin:$PATH"
cd "$(dirname "$0")"
mvn -B clean package "$@"
echo
echo "Binding JAR: $(ls target/org.openhab.binding.petwalk-*.jar | grep -v -- '-sources')"

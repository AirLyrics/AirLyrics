#!/usr/bin/env bash
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

is_jdk_21() {
  [[ -n "$1" && -x "$1/bin/java" ]] || return 1
  local version
  version="$("$1/bin/java" -version 2>&1)" || return 1
  [[ "$version" == *'version "21.'* || "$version" == *'version "21"'* || "$version" == *'version "21-'* ]]
}

lint_jdk=${AIRLYRICS_LINT_JAVA_HOME:-${JAVA_HOME:-}}
if ! is_jdk_21 "$lint_jdk"; then
  printf '%s\n' 'Android lint requires JDK 21. Set AIRLYRICS_LINT_JAVA_HOME or JAVA_HOME to a JDK 21 installation.' >&2
  exit 1
fi

export JAVA_HOME="$lint_jdk"
export PATH="$JAVA_HOME/bin:$PATH"
cd "$root"
exec ./gradlew :app:lintDebug -Pairlyrics.skipRustBuild=true --stacktrace "$@"

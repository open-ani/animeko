#!/usr/bin/env bash
set -euo pipefail

mode="${1:-}"

# The packed runtime runs classes compiled for the project's JVM target (`jvm.toolchain.version` in
# gradle.properties), and the app calls the JCEF API of that JBR, so only that major version qualifies.
jbr_major=25

valid_jbr() {
  local home="$1"
  [[ -x "$home/bin/java" && -f "$home/jmods/jcef.jmod" && -f "$home/lib/libjcef.dylib" ]] || return 1
  grep -q "^JAVA_VERSION=\"$jbr_major[.\"]" "$home/release" 2>/dev/null
}

add_candidate() {
  local home="$1"
  [[ -n "$home" ]] || return 0
  [[ -d "$home" ]] || return 0
  candidates+=("$home")
}

declare -a candidates=()

add_candidate "${ANI_COMPOSE_JAVA_HOME:-}"

add_candidate "${JAVA_HOME:-}"

shopt -s nullglob
for home in \
  "$HOME"/Library/Java/JavaVirtualMachines/*/Contents/Home \
  /Library/Java/JavaVirtualMachines/*/Contents/Home \
  /Applications/Android\ Studio*.app/Contents/jbr/Contents/Home \
  /Applications/IntelliJ\ IDEA*.app/Contents/jbr/Contents/Home
do
  add_candidate "$home"
done

if [[ "$mode" == "--all" ]]; then
  for home in "${candidates[@]}"; do
    if valid_jbr "$home"; then
      printf "OK   %s\n" "$home"
    else
      printf "MISS %s\n" "$home"
    fi
  done
  exit 0
fi

for home in "${candidates[@]}"; do
  if valid_jbr "$home"; then
    echo "$home"
    exit 0
  fi
done

echo "No JBR $jbr_major home found with bin/java, jmods/jcef.jmod, and lib/libjcef.dylib." >&2
echo "Set ANI_COMPOSE_JAVA_HOME to a JBR $jbr_major SDK with JCEF." >&2
exit 1

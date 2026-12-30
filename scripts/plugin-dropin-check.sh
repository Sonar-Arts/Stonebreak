#!/usr/bin/env bash
#
# Checks the Open Mason drop-in plugin jar (openmason-plugin-stonebreak-*-dropin.jar, built by `mvn package`): what users put
# in Open Mason's plugins folder. Run after a package build. That it says the right things is tested by the plugin's own tests;
# this is about what got into the jar: the manifest, every file it names, the game's resources, and nothing that runs.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
WORK="$ROOT/openmason-plugin-stonebreak/target/dropin-check"
rm -rf "$WORK"
mkdir -p "$WORK"

fail=0
err() { echo "::error::$*"; fail=1; }

shopt -s nullglob
jars=(openmason-plugin-stonebreak/target/openmason-plugin-stonebreak-*-dropin.jar)
[[ ${#jars[@]} -eq 1 ]] || { echo "::error::expected one drop-in jar, found ${#jars[@]} (run mvn package first)"; exit 1; }
jar="${jars[0]}"
echo "drop-in: $jar ($(( $(wc -c <"$jar") / 1048576 )) MiB)"
jar tf "$jar" > "$WORK/entries.txt"

for unwanted in '\.class$' '\.(so|dll|dylib)$' '^META-INF/services/.' '^songs/' '^intro/' '^natives/'; do
  if grep -qE "$unwanted" "$WORK/entries.txt"; then
    err "the drop-in has $(grep -cE "$unwanted" "$WORK/entries.txt") entries like $(grep -m1 -E "$unwanted" "$WORK/entries.txt")"
  fi
done

# The manifest (OpenMason docs/plugins.md) and every file it names: beside it, or from the jar's top. The UI host's "fixture"
# and "font" and the assets of templates are the game's own resources, which are in the jar too.
(cd "$WORK" && jar xf "$ROOT/$jar" META-INF/openmason/plugin.json) || true
manifest="$WORK/META-INF/openmason/plugin.json"
if [[ -f "$manifest" ]]; then
  grep -oE '"[A-Za-z0-9_./-]+/[A-Za-z0-9_.-]+\.(json|lua|md|ttf|sbo)"' "$manifest" | tr -d '"' | sort -u > "$WORK/named.txt" || true
  grep -q '^forms/' "$WORK/named.txt" && grep -q '^schemas/' "$WORK/named.txt" || err "plugin.json names no forms or schemas"
  while read -r file; do
    grep -qxF -e "META-INF/openmason/$file" -e "$file" "$WORK/entries.txt" || err "the drop-in lacks $file, which its plugin.json names"
  done < "$WORK/named.txt"
  echo "plugin.json names $(wc -l < "$WORK/named.txt") files"
else
  err "no META-INF/openmason/plugin.json"
fi

for wanted in sbo/blocks/ sbo/items/ sbe/Mobs/ sbfx/ ui/content/UI/ held/held_grips.json; do
  grep -q "^$wanted" "$WORK/entries.txt" || err "the drop-in lacks the game's $wanted"
done

exit $fail

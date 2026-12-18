#!/usr/bin/env bash
#
# Which release lines does a release publish? Every line-<line> profile of the POM, except the
# preview line. A preview line is built against a pre-release of the next Camunda minor. It gets
# its snapshot like every other line, and nothing more, so a release never puts an alpha line on
# Maven Central. The line goes into a release once Camunda releases that minor and its profile no
# longer sets camunda8.line.preview. See DECISIONS.pending/preview-line-never-released.md.
#
# Which line is the preview line is asked of bin/line-preview.sh and of nothing else, so the
# release, the matrix and the pin checks cannot answer the question differently.
#
# Prints the lines to release as a JSON array, for example ["8.8","8.9","8.10"], and says on
# stderr which line it left out and why. Exit code 2 and a sentence on stderr mean it cannot
# tell. A release then stops, because a line it cannot judge may be the preview line.
#
# Usage:  bin/release-lines.sh [pom]
#
# The 'client-api-changes-selftest' job of .github/workflows/checks.yaml holds it against a POM
# with a preview line in it.
#
set -euo pipefail

if [ $# -gt 1 ]; then
  echo "Usage: $(basename "$0") [pom]" >&2
  exit 2
fi

here="$(dirname "$0")"
pom="${1:-${here}/../pom.xml}"

if [ ! -f "$pom" ]; then
  echo "There is no ${pom}, so nothing says which lines a release publishes." >&2
  exit 2
fi

lines="$(sed -n 's|.*<id>line-\([0-9][^<]*\)</id>.*|\1|p' "$pom")"
if [ -z "$lines" ]; then
  echo "${pom} has no line-* profile, so a release would publish nothing." >&2
  exit 2
fi

released=()
for line in $lines; do
  # line-preview.sh exits with 2 when it cannot tell, and 'set -e' ends this script with it
  preview="$("${here}/line-preview.sh" "$line" "$pom")"
  if [ "$preview" = "true" ]; then
    echo "Line ${line} is the preview line, so the release leaves it out. It gets only its" >&2
    echo "snapshot, like every line." >&2
    continue
  fi
  released+=("$line")
done

if [ "${#released[@]}" -eq 0 ]; then
  echo "Every line of ${pom} is a preview line, so a release would publish nothing." >&2
  exit 2
fi

printf '%s\n' "${released[@]}" | jq -R -s -c 'split("\n")[:-1]'

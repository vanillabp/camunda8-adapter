#!/usr/bin/env bash
#
# Holds bin/client-api-changes.sh against three published client bumps: two which added what
# Camunda does not call breaking, and one which added neither. It reads released artifacts, so
# the three answers never change.
#
# The versions stand here and nowhere else. The Actions cache with these clients has the hash
# of this file and of bin/client-api-changes.sh in its key, so a changed version is downloaded
# once by the next build of main and read from the cache after that. See
# .github/workflows/client-api-cache.yaml.
#
# Usage:  bin/client-api-changes-selftest.sh
#
set -euo pipefail

cd "$(dirname "$0")"
client=io.camunda:camunda-client-java

# finds <old> <new> <pattern>...: the bump added something, and the report names each pattern
finds() {
  local old="$1" new="$2" report status=0 pattern
  shift 2
  report="$(./client-api-changes.sh "$client" "$old" "$new")" || status=$?
  echo "$report"
  [ "$status" -eq 1 ] || {
    echo "The bump ${old} to ${new} has to leave exit code 1 and left ${status}." >&2
    exit 1
  }
  for pattern in "$@"; do
    grep -q "$pattern" <<< "$report" || {
      echo "The report of ${old} to ${new} does not name ${pattern}." >&2
      exit 1
    }
  done
}

finds 8.8.32 8.8.33 'ProcessDefinitionState\.DELETED' 'ProcessDefinition: .*getState()'
finds 8.8.3 8.8.4 'BatchOperationState\.FAILED'
# the other half: a check which always reports something would stop a patch automerge forever
# and teach everybody to ignore it
./client-api-changes.sh "$client" 8.9.18 8.9.19

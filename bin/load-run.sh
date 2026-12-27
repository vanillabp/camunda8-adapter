#!/usr/bin/env bash
#
# Runs the weekly load run of this adapter: the fixed work of the platform's load run,
# against a real Camunda 8 cluster, once with the adapter of this commit and once with the
# newest release of the same line. It appends one row to the record and redraws the graph.
#
#   bin/load-run.sh --record-dir <dir> [options]
#
# Options:
#   --record-dir <dir>    where spring-boot.csv lives, usually a clone of the wiki (required)
#   --baseline <version>  the released adapter to compare with, e.g. 2.0.1-8.10. Empty: the
#                         newest release of the line this commit builds by default
#   --work-dir <dir>      where builds, Maven repositories and rounds go (default: target/load-run)
#   --rounds <n>          rounds per side, at least five (default: 5)
#   --workflows <n>       the first size of the live set; the timed work is ten times as much
#                         (default: 100)
#   --counting-workflows <n>  the small work which warms up and counts statements (default: 20)
#   --maven-args "<args>" passed to every Maven call, e.g. "-s .github/maven/settings.xml"
#   --seed-repository <dir>  a Maven repository both private repositories start as a copy
#                         of, so third-party artifacts are not downloaded twice. Leave the
#                         snapshots of VanillaBP out of it, or the two sides may mix
#
# Needs a JDK 21 or newer, Docker, curl and git.
#
# The candidate is this commit, installed into a Maven repository of its own. The baseline is
# the release from Maven Central. The application in load-test is the same for both: it is
# built twice from this commit and differs only in the adapter it gets, and with the adapter
# in the platform and the client which come with it. Every round is a fresh JVM on a fresh
# cluster and a fresh database. The rounds alternate between baseline and candidate, so a
# slow minute of the runner hits both.
#
# Exit codes: 0 green or a note, 2 red (the row is written all the same), 1 the run broke and
# wrote nothing. load-test/README.md says what to look at when it turns red.

set -euo pipefail
# with CDPATH set, '$(cd dir && pwd)' prints two lines and the work dir gets a wrong name
unset CDPATH

baseline=""
record_dir=""
work_dir="target/load-run"
rounds=5
workflows=100
counting_workflows=20
maven_args=""
seed_repository=""

while [ $# -gt 0 ]; do
  case "$1" in
    --baseline) baseline="$2"; shift 2 ;;
    --record-dir) record_dir="$2"; shift 2 ;;
    --work-dir) work_dir="$2"; shift 2 ;;
    --rounds) rounds="$2"; shift 2 ;;
    --workflows) workflows="$2"; shift 2 ;;
    --counting-workflows) counting_workflows="$2"; shift 2 ;;
    --maven-args) maven_args="$2"; shift 2 ;;
    --seed-repository) seed_repository="$2"; shift 2 ;;
    *) echo "unknown option: $1" >&2; exit 1 ;;
  esac
done
if [ -z "$record_dir" ]; then
  echo "usage: bin/load-run.sh --record-dir <dir> [options]" >&2
  exit 1
fi
if [ "$rounds" -lt 5 ]; then
  echo "five rounds per side are the least the medians need, got $rounds" >&2
  exit 1
fi

root="$(git rev-parse --show-toplevel)"
cd "$root"
mkdir -p "$work_dir" "$record_dir"
work_dir="$(cd "$work_dir" && pwd)"
record_dir="$(cd "$record_dir" && pwd)"
platform=spring-boot
# the number of service tasks in load-test/src/main/resources/load/processes/LoadProcess.bpmn
service_tasks=3
candidate_commit="$(git rev-parse --short=12 HEAD)"
runner="$(lscpu 2>/dev/null | sed -n 's/^Model name: *//p' | head -1)"
runner="${runner:-unknown}"
cores="$(nproc)"
date_of_run="$(date -u +%F)"

# shellcheck disable=SC2086 # the Maven arguments are meant to split
mvn_quiet() {
  "${MVN:-mvn}" --batch-mode --no-transfer-progress $maven_args "$@"
}

# shellcheck disable=SC2086 # the Maven arguments are meant to split
evaluate() {
  local pom="$1" expression="$2"
  "${MVN:-mvn}" --batch-mode --quiet $maven_args -f "$pom" help:evaluate \
    -Dmaven.repo.local="$work_dir/m2-candidate" -Dexpression="$expression" -DforceStdout
}

if [ -n "$seed_repository" ] && [ -d "$seed_repository" ]; then
  for side in candidate baseline; do
    if [ ! -d "$work_dir/m2-$side" ]; then
      cp -R "$seed_repository" "$work_dir/m2-$side"
    fi
  done
fi

# What this commit builds by default: the version, the release line and the cluster its
# integration tests run against. The run measures that line and nothing else.
revision="$(evaluate "$root/pom.xml" revision)"
line="$(evaluate "$root/pom.xml" camunda8.line)"
image="$(evaluate "$root/pom.xml" camunda8.cluster.image)"
secondary_storage="$(evaluate "$root/pom.xml" camunda8.cluster.secondary-storage)"
spring_boot="$(evaluate "$root/pom.xml" spring-boot.version)"
harness="$(evaluate "$root/load-test/pom.xml" load-harness.version)"
if [ "$secondary_storage" != "rdbms" ]; then
  # one container per round is what this script starts. A line whose cluster needs an
  # Elasticsearch beside it is a bugfix line, and the run measures the default line only
  echo "the default line $line keeps its secondary storage in '$secondary_storage', and this script only starts a cluster with 'rdbms'" >&2
  exit 1
fi

if [ -z "$baseline" ]; then
  baseline="$(curl -fsSL https://repo1.maven.org/maven2/io/vanillabp/camunda8-adapter-spring-boot/maven-metadata.xml \
    | sed -n 's|.*<version>\(.*\)</version>.*|\1|p' | grep -E "^[0-9]+\.[0-9]+\.[0-9]+-${line//./\\.}\$" \
    | sort -V | tail -1 || true)"
  if [ -z "$baseline" ]; then
    echo "line $line has no release on Maven Central yet, so there is nothing to compare with. Give --baseline" >&2
    exit 1
  fi
fi

echo "=== candidate $candidate_commit ($revision), baseline $baseline, line $line, cluster $image"

# the candidate: this commit, installed into a repository of its own
mvn_quiet -Dmaven.repo.local="$work_dir/m2-candidate" -pl spring-boot -am \
  -DskipTests -DskipITs -Dmaven.javadoc.skip=true install

# Builds the load application of THIS commit against the given adapter and copies it to the
# given file. The Spring Boot version is the one of this commit for both sides.
build_app() {
  local repository="$1" adapter="$2" target="$3"
  mvn_quiet -f "$root/load-test/pom.xml" -Dmaven.repo.local="$repository" \
    -Dload.adapter.version="$adapter" -Dspring-boot.version="$spring_boot" package
  mkdir -p "$(dirname "$target")"
  cp "$root/load-test/target/camunda8-load-test.jar" "$target"
}
build_app "$work_dir/m2-candidate" "$revision" "$work_dir/apps/candidate.jar"
build_app "$work_dir/m2-baseline" "$baseline" "$work_dir/apps/baseline.jar"

# the Camunda client which each side really got, read from the application itself
client_of() {
  unzip -l "$1" | sed -n 's|.*BOOT-INF/lib/camunda-client-java-\(.*\)\.jar$|\1|p' | head -1
}
client_candidate="$(client_of "$work_dir/apps/candidate.jar")"
client_baseline="$(client_of "$work_dir/apps/baseline.jar")"

# the graph is drawn by the script of the platform, from the tag of the harness this
# application uses, so the graph and the record always come from the same release
graph_script="$work_dir/render-load-graph"
curl -fsSL "https://raw.githubusercontent.com/vanillabp/adapter-platform-integration/$harness/bin/render-load-graph" \
  -o "$graph_script"

# one PostgreSQL for the whole run, a fresh database for every round. The image is the one
# the platform's load run uses
postgres_image="${POSTGRESQL_IMAGE:-postgres:16-alpine}"
postgres="vanillabp-c8-load-postgres-$$"
cluster="vanillabp-c8-load-cluster-$$"
cleanup() {
  docker rm -f "$postgres" "$cluster" >/dev/null 2>&1 || true
}
trap cleanup EXIT
docker run -d --rm --name "$postgres" -e POSTGRES_PASSWORD=load -p 127.0.0.1::5432 "$postgres_image" >/dev/null
# Ask over TCP, not over the socket. On its first start the image runs a temporary server
# which listens only on the socket, stops it, and then starts the real one.
timeout 60 bash -c "until docker exec $postgres pg_isready -h 127.0.0.1 -U postgres >/dev/null 2>&1; do sleep 1; done"
postgres_port="$(docker port "$postgres" 5432/tcp | head -1 | sed 's/.*://')"

# A fresh cluster for every round. The two sides deploy the same file through two adapter
# versions, and a cluster which kept the other side's process version and its instances
# would hand that side's jobs to this one. The environment is that of the clusters of the
# integration tests: the secondary storage in an H2 inside the cluster, request flow
# control off, and the REST API without authentication.
start_cluster() {
  docker run -d --rm --name "$cluster" \
    -e CAMUNDA_DATA_SECONDARYSTORAGE_TYPE=rdbms \
    -e CAMUNDA_DATA_SECONDARYSTORAGE_RDBMS_URL="jdbc:h2:mem:camunda;DB_CLOSE_DELAY=-1" \
    -e CAMUNDA_DATA_SECONDARYSTORAGE_RDBMS_USERNAME=sa \
    -e CAMUNDA_DATA_SECONDARYSTORAGE_RDBMS_PASSWORD= \
    -e ZEEBE_BROKER_FLOWCONTROL_REQUEST_ENABLED=false \
    -e CAMUNDA_SECURITY_AUTHENTICATION_UNPROTECTEDAPI=true \
    -p 127.0.0.1::8080 -p 127.0.0.1::26500 -p 127.0.0.1::9600 "$image" >/dev/null
  local management
  management="$(docker port "$cluster" 9600/tcp | head -1 | sed 's/.*://')"
  if ! timeout 300 bash -c "until curl -fs http://127.0.0.1:$management/actuator/health/readiness >/dev/null; do sleep 2; done"; then
    docker logs --tail 50 "$cluster" >&2 || true
    echo "the cluster $image was not ready within five minutes" >&2
    return 1
  fi
  rest_port="$(docker port "$cluster" 8080/tcp | head -1 | sed 's/.*://')"
  grpc_port="$(docker port "$cluster" 26500/tcp | head -1 | sed 's/.*://')"
}

run_round() {
  local side="$1" round="$2"
  local database="${side}_${round}"
  local directory="$work_dir/rounds/$platform/$side"
  mkdir -p "$directory"
  docker exec "$postgres" createdb -U postgres "$database"
  start_cluster
  echo "--- $side, round $round"
  # the same heap for every round and both sides, so a difference is not the JVM's choice
  local status=0
  LOAD_JDBC_URL="jdbc:counting:postgresql://127.0.0.1:$postgres_port/$database" \
    LOAD_JDBC_USER=postgres LOAD_JDBC_PASSWORD=load \
    LOAD_CAMUNDA_REST_ADDRESS="http://127.0.0.1:$rest_port" \
    LOAD_CAMUNDA_GRPC_ADDRESS="http://127.0.0.1:$grpc_port" \
    java -Xms1g -Xmx1g -jar "$work_dir/apps/$side.jar" \
    --load.output="$directory/round-$round.properties" --load.workflows="$workflows" \
    --load.counting-workflows="$counting_workflows" --load.service-tasks="$service_tasks" \
    > "$directory/round-$round.log" 2>&1 || status=$?
  docker rm -f "$cluster" >/dev/null 2>&1 || true
  docker exec "$postgres" dropdb -U postgres "$database"
  if [ "$status" -ne 0 ]; then
    echo "round failed, see $directory/round-$round.log" >&2
    return 1
  fi
}

rm -rf "$work_dir/rounds"
for round in $(seq 1 "$rounds"); do
  # odd rounds start with the baseline, even rounds with the candidate
  if [ $((round % 2)) -eq 1 ]; then sides="baseline candidate"; else sides="candidate baseline"; fi
  for side in $sides; do
    run_round "$side" "$round"
  done
done

result=0
java -jar "$work_dir/apps/candidate.jar" record \
  --record "$record_dir/$platform.csv" --platform "$platform" \
  --baseline-rounds "$work_dir/rounds/$platform/baseline" \
  --candidate-rounds "$work_dir/rounds/$platform/candidate" \
  --date "$date_of_run" --candidate-commit "$candidate_commit" --baseline-ref "$baseline" \
  --runner "$runner" --cores "$cores" --workflows "$workflows" --service-tasks "$service_tasks" \
  --bpms-line "$line" --bpms-image "$image" \
  --bpms-client-baseline "$client_baseline" --bpms-client-candidate "$client_candidate" \
  --verdict "$work_dir/verdict-$platform.md" || result=$?
if [ -f "$record_dir/$platform.csv" ]; then
  java --source 21 "$graph_script" "$record_dir/$platform.csv" "$record_dir/$platform.svg" || result=1
fi
exit "$result"

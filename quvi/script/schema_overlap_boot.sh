#!/usr/bin/env bash
# Does the previous quring-agent still run on the schema the new one leaves behind? (data_layer DL-I22)
#
#   script/schema_overlap_boot.sh <previous image> <new image>
#
# On a throwaway PostgreSQL, in the order a deploy goes: the previous image starts; the new one starts on the same database
# and migrates it at boot; then the previous image starts once more, as a rollback or a restart in the middle of a deploy
# would. Every start must answer /health/ready: the agent checks its tables and columns against the schema before it does.
# It touches no database but its own, so it may run anywhere with docker, before the new version is started for real.
#
# What it does not see: an INSERT or a query that only fails when used. script/check_schema_overlap.py reads the changesets
# for those.
#
# The new version started for real must not be killed while it migrates: it would leave the changelog's lock (DL-I24).
#
# SCHEMA_OVERLAP_MODE           enforce (default) · warn (say it and pass) · off
# SCHEMA_OVERLAP_POSTGRES       the database image, postgres:16-alpine
# SCHEMA_OVERLAP_WAIT_SECONDS   how long one start may take, 120
# Exit: 0 fine · 1 the previous version does not run on the new schema · 2 could not tell.
set -euo pipefail

[ $# -eq 2 ] || { echo "usage: $0 <previous image> <new image>" >&2; exit 2; }
PREVIOUS=$1 NEW=$2
MODE=${SCHEMA_OVERLAP_MODE:-enforce}
POSTGRES=${SCHEMA_OVERLAP_POSTGRES:-postgres:16-alpine}
WAIT=${SCHEMA_OVERLAP_WAIT_SECONDS:-120}
case "$MODE" in
  enforce|warn) ;;
  off) echo "SCHEMA_OVERLAP_MODE=off: not checked"; exit 0 ;;
  *) echo "SCHEMA_OVERLAP_MODE is enforce, warn or off: $MODE" >&2; exit 2 ;;
esac

ROOT=$(cd "$(dirname "$0")/.." && pwd)
WORK=$(mktemp -d)
CONTAINERS=()
cleanup() {
  [ ${#CONTAINERS[@]} -eq 0 ] || docker rm -f -v "${CONTAINERS[@]}" >/dev/null 2>&1 || true
  rm -rf "$WORK"
}
trap cleanup EXIT

give_up() { echo "::error::schema overlap: $1"; exit 2; }
address() { docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$1"; }

docker image inspect "$PREVIOUS" >/dev/null 2>&1 || docker pull -q "$PREVIOUS" >/dev/null || give_up "cannot pull $PREVIOUS"
docker image inspect "$NEW" >/dev/null 2>&1 || docker pull -q "$NEW" >/dev/null || give_up "cannot pull $NEW"
echo "previous: $PREVIOUS $(docker image inspect -f '{{join .RepoDigests " "}}' "$PREVIOUS")"
echo "new:      $NEW"

DB=$(docker run -d -e POSTGRES_PASSWORD=overlap -e POSTGRES_DB=agent "$POSTGRES") || give_up "cannot start $POSTGRES"
CONTAINERS+=("$DB")
DB_IP=$(address "$DB")
# TCP, not the socket: the image's init server listens on the socket only, then restarts before it serves.
for _ in $(seq 1 60); do
  if docker exec "$DB" pg_isready -h "$DB_IP" -U postgres -d agent >/dev/null 2>&1; then break; fi
  sleep 1
done

# The agent stands only in a database that already holds quvi-data's tables: the tests' copy of them goes in first, on the boot
# class path, and that changelog ends with the image's own.
mkdir "$WORK/fixture"
cp -r "$ROOT/quvi-agent/src/test/resources/db" "$WORK/fixture/db"
chmod -R a+rX "$WORK"
AT_REST_KEY=$(head -c 32 /dev/urandom | base64)
ADMIN_PASSWORD=$(head -c 18 /dev/urandom | base64)

ready() { curl -fsS --max-time 2 "http://$(address "$1"):8020/health/ready" >/dev/null 2>&1; }

# Starts $1 and waits until it is ready; its container id is left in STARTED.
start() {
  STARTED=$(docker create -e SPRING_DATASOURCE_URL="jdbc:postgresql://$DB_IP:5432/agent" \
    -e SPRING_DATASOURCE_USERNAME=postgres -e SPRING_DATASOURCE_PASSWORD=overlap -e QUVI_AT_REST_KEY="$AT_REST_KEY" \
    -e JAVA_TOOL_OPTIONS=-Xbootclasspath/a:/fixture -e SPRING_LIQUIBASE_CHANGE_LOG=classpath:db/changelog-with-quvi.xml \
    -e QUVI_AGENT_ISSUER_URL=http://quring.invalid -e QUVI_AGENT_BOOTSTRAP_ADMIN_USER_ID=overlap \
    -e QUVI_AGENT_BOOTSTRAP_ADMIN_PASSWORD="$ADMIN_PASSWORD" "$1")
  CONTAINERS+=("$STARTED")
  # Copied, not mounted: this machine's paths need not exist where the docker daemon runs.
  docker cp "$WORK/fixture" "$STARTED:/fixture" >/dev/null
  docker start "$STARTED" >/dev/null
  for _ in $(seq 1 "$WAIT"); do
    if ready "$STARTED"; then return 0; fi
    if [ "$(docker inspect -f '{{.State.Running}}' "$STARTED")" != true ]; then break; fi
    sleep 1
  done
  docker logs "$STARTED" 2>&1 | grep -E 'Caused by|Schema-validation|ERROR' | tail -15 || true
  docker logs "$STARTED" 2>&1 | tail -15
  return 1
}

start "$PREVIOUS" || give_up "the previous version does not start on its own schema, so nothing was compared"
RUNNING=$STARTED
echo "1/3 the previous version is ready on its own schema"
start "$NEW" || give_up "the new version does not start on the previous version's database"
echo "2/3 the new version is ready and has migrated the same database"

FAILED=""
ready "$RUNNING" || FAILED="the previous version stopped being ready once the new one had migrated the database"
if [ -z "$FAILED" ] && ! start "$PREVIOUS"; then
  FAILED="the previous version does not start on the new version's schema: a rollback, or its restart during a deploy, would fail"
fi
if [ -z "$FAILED" ]; then
  echo "3/3 the previous version starts on the new version's schema"
  exit 0
fi
if [ "$MODE" = warn ]; then echo "::warning::schema overlap: $FAILED"; exit 0; fi
echo "::error::schema overlap: $FAILED"
exit 1

#!/usr/bin/env bash
# Does this quring-agent image start and answer /health/ready?
#
#   script/agent_image_starts.sh <image>          run from the repository root
#
# The agent runs its Liquibase chain at boot and stands only in a database that already holds quvi-data's tables, so a
# throwaway PostgreSQL container sits beside it and the tests' copy of those tables goes in first: the fixtures are put on
# the boot class path and their changelog, which ends with the image's own chain, is the one applied.
# /health/ready, not /health/live: live answers before the startup runners, and one that fails stops the app.
# No published port: the container's address is read from its networks and curled from here.
#
# AGENT_START_WAIT_SECONDS   how long the start may take, 120
set -euo pipefail

[ $# -eq 1 ] || { echo "usage: $0 <image>" >&2; exit 2; }
IMG=$1
WAIT=${AGENT_START_WAIT_SECONDS:-120}
CID="" FIXTURE=$(mktemp -d)
DBID=$(docker run -d -e POSTGRES_PASSWORD=smoke -e POSTGRES_DB=agent postgres:16-alpine)
trap 'if [ -n "$CID" ]; then docker logs "$CID" 2>&1 | tail -50; fi; docker rm -f $CID "$DBID" >/dev/null 2>&1 || true; rm -rf "$FIXTURE"' EXIT
DBIP=$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$DBID")
# TCP, not the socket: the image's init server listens on the socket only, then restarts before it serves.
for _ in $(seq 1 30); do
  if docker exec "$DBID" pg_isready -h "$DBIP" -U postgres -d agent >/dev/null 2>&1; then break; fi
  sleep 1
done
# quring refuses to start without an at-rest key, so a throwaway one is drawn for this run.
AT_REST_KEY=$(head -c 32 /dev/urandom | base64)
# A new deployment must also name its public address and its first Access Admin.
CID=$(docker create -e SPRING_DATASOURCE_URL="jdbc:postgresql://$DBIP:5432/agent" -e SPRING_DATASOURCE_USERNAME=postgres -e SPRING_DATASOURCE_PASSWORD=smoke -e QUVI_AT_REST_KEY="$AT_REST_KEY" \
  -e JAVA_TOOL_OPTIONS=-Xbootclasspath/a:/fixture -e SPRING_LIQUIBASE_CHANGE_LOG=classpath:db/changelog-with-quvi.xml \
  -e QUVI_AGENT_ISSUER_URL=http://quring.invalid -e QUVI_AGENT_BOOTSTRAP_ADMIN_USER_ID=smoke -e QUVI_AGENT_BOOTSTRAP_ADMIN_PASSWORD="$(head -c 18 /dev/urandom | base64)" "$IMG")
# Copied, not mounted: the caller's paths need not exist where the docker daemon runs.
cp -r quvi-agent/src/test/resources/db "$FIXTURE/db"
chmod -R a+rX "$FIXTURE"
docker cp "$FIXTURE" "$CID:/fixture"
docker start "$CID" >/dev/null
IP=$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$CID")
for _ in $(seq 1 "$WAIT"); do
  if curl -fsS --max-time 2 "http://$IP:8020/health/ready"; then echo; exit 0; fi
  if [ "$(docker inspect -f '{{.State.Running}}' "$CID")" != true ]; then echo "::error::quring-agent stopped while starting"; exit 1; fi
  sleep 1
done
echo "::error::quring-agent did not answer /health/ready within ${WAIT}s"
exit 1

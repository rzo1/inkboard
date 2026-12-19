#!/usr/bin/env bash
#
# End-to-end check of the Docker image with the repository's docker-compose.yml (Inkboard + PostgreSQL):
#
#   scripts/docker-check.sh [IMAGE]            default IMAGE: inkboard:latest (scripts/build-image.sh builds it)
#
# Runs the compose stack under an own, unique project name (containers, network and volumes carry it) in a temporary
# directory with a generated database password (owner 568:568, mode 400, as the README asks), on a free host port,
# and checks:
#   1. the stack becomes healthy (Docker healthcheck of both services),
#   2. scripts/smoke.sh against it: health, login, forced password change, target, Kindle PNG with the token,
#      kindle-dash package, backup; the access log does not contain the token,
#   3. the container: runs as 568:568, root file system read-only, the JVM is PID 1, no shutdown port, the
#      healthcheck answers "unhealthy" for a non-200 URL, a malformed request line does not log its token,
#   4. "docker compose stop" (SIGTERM): exit status 143 within the grace period, clean shutdown log lines,
#   5. no fontconfig error in the log after rendering; the README restore command puts secret.key back into the
#      data volume with owner 568:568 and mode 600,
#   6. a restart keeps the data (login with the changed password, same secret.key),
# and removes everything it created at the end (also on failure). Exit code 0 if all checks pass.
set -uo pipefail
cd "$(dirname "$0")/.."
REPO="$(pwd)"
IMAGE="${1:-inkboard:latest}"
PROJECT="inkboard-check-$$-$(date +%s)"
WORK="$(mktemp -d "${TMPDIR:-/tmp}/inkboard-docker-check.XXXXXX")"
BOOTSTRAP="check-bootstrap-$RANDOM$RANDOM"
NEWPW="check-new-password-$RANDOM$RANDOM"
FAILS=0

pass() { echo "PASS  $*"; }
fail() { echo "FAIL  $*"; FAILS=$((FAILS + 1)); }
section() { echo; echo "### $*"; }

free_port() {
  python3 -I -c 'import socket; s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1]); s.close()'
}
PORT="$(free_port)"
BASE="http://127.0.0.1:$PORT"

compose() {
  INKBOARD_IMAGE="$IMAGE" INKBOARD_HTTP_PORT="127.0.0.1:$PORT" INKBOARD_ADMIN_BOOTSTRAP_PASSWORD="$BOOTSTRAP" \
    docker compose -p "$PROJECT" -f "$WORK/docker-compose.yml" "$@"
}

cleanup() {
  compose down -v --remove-orphans >/dev/null 2>&1
  # the secret belongs to 568 with mode 400: remove it with a helper container (works without sudo)
  docker run --rm -v "$WORK/secrets":/s --entrypoint sh postgres:18-alpine -c 'rm -f /s/*' >/dev/null 2>&1
  rm -rf "$WORK"
}
trap cleanup EXIT

cp docker-compose.yml "$WORK/docker-compose.yml"
mkdir -p "$WORK/secrets"
# a random password (never printed); then owner 568:568 and mode 400 as in the README
head -c 24 /dev/urandom | base64 | tr -d '\n/+=' > "$WORK/secrets/db_password.txt"
docker run --rm -v "$WORK/secrets":/s --entrypoint sh postgres:18-alpine \
  -c 'chown 568:568 /s/db_password.txt && chmod 400 /s/db_password.txt' >/dev/null || fail "chown of the secret"

section "image $IMAGE"
docker image inspect "$IMAGE" --format 'size {{.Size}} bytes, {{.Os}}/{{.Architecture}}, user {{.Config.User}}, entrypoint {{.Config.Entrypoint}}' \
  || { echo "image $IMAGE not found (scripts/build-image.sh)"; exit 1; }

section "docker compose up (project $PROJECT, port $PORT)"
T0=$(date +%s)
compose up -d 2>&1 | tail -5
INK="$(compose ps -q inkboard)"
wait_healthy() {
  local status=""
  for _ in $(seq 1 90); do
    status="$(docker inspect -f '{{.State.Health.Status}}' "$INK" 2>/dev/null)"
    [ "$status" = healthy ] && return 0
    [ "$(docker inspect -f '{{.State.Running}}' "$INK" 2>/dev/null)" = true ] || break
    sleep 2
  done
  echo "health: $status"
  return 1
}
if wait_healthy; then
  pass "inkboard healthy after $(( $(date +%s) - T0 )) s"
else
  fail "inkboard did not become healthy"; compose logs --tail 80 inkboard; exit 1
fi
docker inspect -f '{{range .State.Health.Log}}[exit={{.ExitCode}} {{.Output}}]{{end}}' "$INK" | tr -d '\n' | cut -c1-300; echo

section "smoke"
compose logs --no-color inkboard > "$WORK/server.log" 2>&1
# the smoke script reads the server log after its Kindle fetches: refresh it in the background meanwhile
( for _ in $(seq 1 120); do compose logs --no-color inkboard > "$WORK/server.log.tmp" 2>&1 \
    && mv "$WORK/server.log.tmp" "$WORK/server.log"; sleep 1; done ) &
LOGGER=$!
if SMOKE_SERVER_LOG="$WORK/server.log" INKBOARD_ADMIN_BOOTSTRAP_PASSWORD="$BOOTSTRAP" SMOKE_NEW_PASSWORD="$NEWPW" \
    scripts/smoke.sh "$BASE"; then
  pass "smoke.sh against the container"
else
  fail "smoke.sh against the container"
fi
kill "$LOGGER" 2>/dev/null; wait "$LOGGER" 2>/dev/null

section "container properties"
user="$(docker exec "$INK" id -u):$(docker exec "$INK" id -g)"
[ "$user" = "568:568" ] && pass "runs as $user" || fail "runs as $user (expected 568:568)"
if docker exec "$INK" sh -c 'touch /usr/local/tomee/conf/x 2>/dev/null || touch /x 2>/dev/null || touch /usr/local/tomee/webapps/ROOT/x 2>/dev/null'; then
  fail "root file system is writable"
else
  pass "root file system is read-only (conf/, /, webapps/ROOT not writable)"
fi
[ "$(docker inspect -f '{{.HostConfig.ReadonlyRootfs}}' "$INK")" = true ] && pass "ReadonlyRootfs=true" || fail "ReadonlyRootfs is not set"
docker exec "$INK" sh -c 'touch /data/.w && rm /data/.w && touch /usr/local/tomee/temp/.w && rm /usr/local/tomee/temp/.w' \
  && pass "/data and temp/ are writable" || fail "/data or temp/ not writable"
pid1="$(docker exec "$INK" cat /proc/1/cmdline | tr '\0' ' ')"
case "$pid1" in
  *java*org.apache.catalina.startup.Bootstrap*start*) pass "PID 1 is the JVM (gets SIGTERM directly)" ;;
  *) fail "PID 1 is not the JVM: ${pid1:0:200}" ;;
esac
grep -q 'Server port="-1"' <(docker exec "$INK" cat /usr/local/tomee/conf/server.xml) \
  && pass "no shutdown port (server.xml port=-1)" || fail "shutdown port configured"
docker exec "$INK" ls /data | tr '\n' ' ' | sed 's/^/\/data: /'; echo
docker exec "$INK" /usr/local/bin/inkboard-healthcheck >/dev/null && pass "healthcheck: /health/ready -> 0" \
  || fail "healthcheck on /health/ready failed"
if docker exec "$INK" /usr/local/bin/inkboard-healthcheck http://127.0.0.1:8080/no-such-path; then
  fail "healthcheck accepts a 404"
else
  pass "healthcheck reports a 404 as unhealthy"
fi
code="$(curl -s -m 10 -o /dev/null -w '%{http_code}' "$BASE/tomee/ejb")"
[ "$code" = 404 ] && pass "/tomee/ejb -> 404" || fail "/tomee/ejb -> $code"
secret_before="$(docker exec "$INK" sha256sum /data/secret.key 2>/dev/null | cut -d' ' -f1)"
# a malformed request line (an invalid character in the target): Tomcat's parse error must not log the token
MARKER="malformed-token-$RANDOM$RANDOM"
python3 -I - "$PORT" "$MARKER" <<'PY' || true
import socket, sys
s = socket.create_connection(("127.0.0.1", int(sys.argv[1])), timeout=10)
s.sendall(("GET /api/targets/x/image.png?token=" + sys.argv[2] + "&battery=5|{} HTTP/1.1\r\nHost: x\r\n\r\n").encode())
try:
    print("malformed request line ->", s.recv(64).split(b"\r\n")[0].decode(errors="replace"))
except OSError as e:
    print("malformed request line ->", e)
s.close()
PY
sleep 1
compose logs --no-color inkboard 2>&1 | grep -F -q "$MARKER" \
  && fail "the token of a malformed request line appears in the log" \
  || pass "malformed request line: token not in the log"

section "docker compose stop (SIGTERM, grace 30 s)"
T0=$(date +%s)
compose stop inkboard >/dev/null 2>&1
elapsed=$(( $(date +%s) - T0 ))
code="$(docker inspect -f '{{.State.ExitCode}}' "$INK")"
echo "stopped after ${elapsed} s, exit code $code"
# 143 = 128 + SIGTERM: the JVM ran its shutdown hooks and ended on the signal (not killed: 137)
{ [ "$code" = 143 ] || [ "$code" = 0 ]; } && [ "$elapsed" -lt 30 ] \
  && pass "clean stop by SIGTERM in ${elapsed} s (exit $code)" || fail "stop: exit $code after ${elapsed} s"
compose logs --no-color inkboard > "$WORK/server.log" 2>&1
grep -E "Pausing ProtocolHandler|Stopping service|Inkboard (stopping|stopped)|Destroying ProtocolHandler|Closing|closed|Stopping ProtocolHandler" "$WORK/server.log" | tail -12
grep -q 'Destroying ProtocolHandler' "$WORK/server.log" && pass "Tomcat shut down completely" \
  || fail "no complete shutdown in the log"
if grep -E "SEVERE|ERROR" "$WORK/server.log" | grep -v "bootstrap" | grep -q .; then
  echo "ERROR lines in the log:"; grep -E "SEVERE|ERROR" "$WORK/server.log" | head -10
fi

# the smoke run rendered PNGs: fontconfig must have found its cache directory (XDG_CACHE_HOME in setenv.sh)
if grep -qi "fontconfig" "$WORK/server.log"; then
  fail "fontconfig message in the log: $(grep -i fontconfig "$WORK/server.log" | head -1)"
else
  pass "no fontconfig error in the log after rendering"
fi

section "README restore of secret.key into the data volume"
mkdir -p "$WORK/restore"
docker cp "$INK":/data/secret.key "$WORK/restore/secret.key" >/dev/null 2>&1 || fail "docker cp of secret.key"
docker run --rm -v "${PROJECT}_data":/data alpine rm /data/secret.key || fail "removing secret.key from the volume"
# the command from README.md "Backup and restore", with this project's volume name
( cd "$WORK/restore" && docker run --rm -v "${PROJECT}_data":/data -v "$PWD":/in:ro alpine \
  sh -c 'cp /in/secret.key /data/secret.key && chown 568:568 /data/secret.key && chmod 600 /data/secret.key' ) \
  && pass "README restore command ran" || fail "README restore command"
restored="$(docker run --rm -v "${PROJECT}_data":/data alpine stat -c '%u:%g %a' /data/secret.key)"
[ "$restored" = "568:568 600" ] && pass "restored secret.key: owner 568:568, mode 600" \
  || fail "restored secret.key: $restored"

section "restart keeps the data"
T0=$(date +%s)
compose start inkboard >/dev/null 2>&1
if wait_healthy; then pass "healthy again after $(( $(date +%s) - T0 )) s"; else fail "not healthy after restart"; fi
code="$(curl -s -m 10 -o /dev/null -w '%{http_code}' -H 'Content-Type: application/json' -H 'X-CSRF-Token: check' \
  --data-binary "{\"password\":\"$NEWPW\"}" "$BASE/api/admin/login")"
[ "$code" = 200 ] && pass "login with the changed password after restart -> 200" || fail "login after restart -> $code"
secret_after="$(docker exec "$INK" sha256sum /data/secret.key 2>/dev/null | cut -d' ' -f1)"
[ -n "$secret_before" ] && [ "$secret_before" = "$secret_after" ] && pass "secret.key unchanged" \
  || fail "secret.key changed or missing"
compose logs --no-color inkboard 2>&1 | grep -F -e "$NEWPW" -e "$BOOTSTRAP" -q \
  && fail "a password appears in the log" || pass "no password in the log"

echo
if [ "$FAILS" -eq 0 ]; then echo "docker-check: OK"; exit 0; fi
echo "docker-check: $FAILS failure(s)"; exit 1

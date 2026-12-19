#!/usr/bin/env bash
#
# Builds what the WAR needs and runs it on TomEE (MicroProfile flavor) at http://localhost:8080.
# Data directory: inkboard-app/target/inkboard-data (override: -Dinkboard.data.dir=/some/dir).
#
#   scripts/run-local.sh [extra maven arguments]
#   scripts/run-local.sh -DskipTests
#   scripts/run-local.sh -Dinkboard.http.port=8081 -Dtomee-plugin.shutdown=8006
#
# Database: if INKBOARD_DB_URL is set, that PostgreSQL is used (with INKBOARD_DB_USER and
# INKBOARD_DB_PASSWORD or INKBOARD_DB_PASSWORD_FILE). Otherwise the script starts a PostgreSQL container
# (Docker) of its own:
#   - image          ${INKBOARD_LOCAL_PG_IMAGE:-postgres:18-alpine}
#   - container      inkboard-run-local-pg-<pid> (unique), published on 127.0.0.1 only, on a free port chosen
#                    once per run (or INKBOARD_LOCAL_PG_PORT) and published explicitly, so docker stop/start keeps it;
#                    removed again when this script ends (Ctrl-C, "quit", error)
#   - data           Docker volume ${INKBOARD_LOCAL_PG_VOLUME:-inkboard-run-local-pgdata}: kept between runs, so
#                    a restart finds its data again. Remove it with "docker volume rm <name>" for a fresh start.
#                    Only one run-local.sh at a time per volume (two PostgreSQL servers must not share it).
#
# Stop with "quit" on the console, Ctrl-C, or the shutdown port (e.g. "printf SHUTDOWN | nc 127.0.0.1 8005"). The
# tomee-maven-plugin 11.0.0-M2 does not notice when the server it forked stops through the shutdown port and would
# wait forever; this script watches the server JVM and ends Maven when it is gone. In every case the PostgreSQL
# container is removed and the script ends with Maven's status (0 after a regular stop).

set -eu
cd "$(dirname "$0")/.."

# free_port: a TCP port of 127.0.0.1 that nothing listens on right now
free_port() {
  if command -v python3 >/dev/null 2>&1; then
    python3 -I -c 'import socket; s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1]); s.close()'
    return
  fi
  local candidate
  for _ in $(seq 1 50); do
    candidate=$(( 20000 + RANDOM % 30000 ))
    if ! (exec 3<>"/dev/tcp/127.0.0.1/${candidate}") 2>/dev/null; then
      echo "$candidate"
      return
    fi
  done
  echo "run-local: no free port found" >&2
  exit 1
}

container=""
cleanup() {
  if [ -n "$container" ]; then
    docker rm -f "$container" >/dev/null 2>&1 || true
    echo "run-local: removed PostgreSQL container $container"
  fi
}

if [ -z "${INKBOARD_DB_URL:-}" ]; then
  if ! command -v docker >/dev/null 2>&1; then
    echo "run-local: set INKBOARD_DB_URL (and INKBOARD_DB_USER/INKBOARD_DB_PASSWORD) or install Docker" >&2
    exit 1
  fi
  image="${INKBOARD_LOCAL_PG_IMAGE:-postgres:18-alpine}"
  volume="${INKBOARD_LOCAL_PG_VOLUME:-inkboard-run-local-pgdata}"
  container="inkboard-run-local-pg-$$"
  trap cleanup EXIT
  trap 'exit 130' INT TERM
  # local development only: the password protects nothing beyond 127.0.0.1
  password="inkboard-local"
  # the host port is chosen once and published explicitly (not "-p 127.0.0.1::5432"): a "docker stop/start" of the
  # container keeps it, so the running server's JDBC URL stays valid
  port="${INKBOARD_LOCAL_PG_PORT:-$(free_port)}"
  docker run -d --name "$container" \
    -e POSTGRES_DB=inkboard -e POSTGRES_USER=inkboard -e POSTGRES_PASSWORD="$password" \
    -v "$volume":/var/lib/postgresql \
    -p "127.0.0.1:${port}:5432" "$image" >/dev/null
  echo "run-local: PostgreSQL container $container on 127.0.0.1:$port (volume $volume)"
  for _ in $(seq 1 60); do
    if docker exec "$container" pg_isready -q -U inkboard -d inkboard 2>/dev/null; then
      break
    fi
    sleep 1
  done
  docker exec "$container" pg_isready -q -U inkboard -d inkboard \
    || { echo "run-local: PostgreSQL did not become ready" >&2; exit 1; }
  export INKBOARD_DB_URL="jdbc:postgresql://127.0.0.1:${port}/inkboard"
  export INKBOARD_DB_USER=inkboard
  export INKBOARD_DB_PASSWORD="$password"
fi

# server_running PID: whether the TomEE JVM forked by the Maven JVM PID (tomee:run, org.apache.catalina.startup.Bootstrap)
# is running
server_running() {
  ps -A -o ppid= -o args= 2>/dev/null \
    | awk -v parent="$1" '$1 == parent && /org\.apache\.catalina\.startup\.Bootstrap/ { found = 1 } END { exit !found }'
}

# Maven runs in the background (not "exec": the EXIT trap removes the PostgreSQL container), with this script's
# standard input, so "quit" still reaches the plugin.
exec 3<&0
mvn -pl inkboard-app -am -Prun package "$@" <&3 3<&- &
mvn_pid=$!
exec 3<&-
stop_maven() {
  if kill -0 "$mvn_pid" 2>/dev/null; then
    kill -TERM "$mvn_pid" 2>/dev/null || true
  fi
}
# Ctrl-C reaches Maven directly (same process group); TERM to this script is passed on
trap 'stop_maven; wait "$mvn_pid" 2>/dev/null; exit 130' INT
trap 'stop_maven; wait "$mvn_pid" 2>/dev/null; exit 143' TERM

server_seen=no
server_stopped=no
while kill -0 "$mvn_pid" 2>/dev/null; do
  if server_running "$mvn_pid"; then
    server_seen=yes
  elif [ "$server_seen" = yes ]; then
    # the server stopped (shutdown port, "quit", crash) but Maven keeps waiting: end it
    sleep 2
    if kill -0 "$mvn_pid" 2>/dev/null && ! server_running "$mvn_pid"; then
      echo "run-local: TomEE has stopped; ending Maven (pid $mvn_pid)"
      server_stopped=yes
      stop_maven
    fi
    break
  fi
  sleep 1
done
status=0
wait "$mvn_pid" || status=$?
if [ "$server_stopped" = yes ]; then
  # Maven ended by this script after a regular stop of the server
  status=0
fi
echo "run-local: done (status $status)"
exit "$status"

#!/usr/bin/env bash
#
# Smoke check against a running Inkboard instance (e.g. started with scripts/run-local.sh).
#
#   scripts/smoke.sh [BASE_URL]        default BASE_URL: http://localhost:8080
#
# Environment:
#   SMOKE_WAIT_SECONDS    how long to wait for the server to become ready (default 120)
#   SMOKE_ADMIN_PASSWORD  current admin password; default: $INKBOARD_ADMIN_BOOTSTRAP_PASSWORD.
#                         Without one, the admin and Kindle checks are skipped (reported as SKIP).
#   SMOKE_SERVER_LOG      optional: a file with the server's console output (e.g. `docker compose logs
#                         inkboard > file`, or the tee'd output of scripts/run-local.sh), read after the
#                         Kindle fetches; then the smoke check also verifies that the access log lines
#                         (prefix "access ") never contain the Kindle token.
#   SMOKE_NEW_PASSWORD    only needed on a fresh installation, where the bootstrap password must be
#                         changed first: the smoke check changes it to this value.
#
# The admin part logs in, creates a throw-away target with a default page, fetches its Kindle PNG
# (checks 1072x1448, 8-bit grayscale; with python3 also at most 16 gray levels), checks that a wrong
# token gives 401, deletes the target again and downloads a database backup (checks that it is a
# complete gzip'ed backup script). Tokens and passwords are never printed.
#
# Works against any instance: scripts/run-local.sh (with its own PostgreSQL container) or the
# docker compose stack (README).
#
# Exit code 0 if all checks pass, 1 otherwise.

set -u

BASE_URL="${1:-http://localhost:8080}"
BASE_URL="${BASE_URL%/}"
WAIT_SECONDS="${SMOKE_WAIT_SECONDS:-120}"
failures=0

if ! command -v curl >/dev/null 2>&1; then
  echo "smoke: curl is required" >&2
  exit 1
fi

# http_get PATH -> prints "<status code> <body>"; status 000 if the connection failed
http_get() {
  local out
  out="$(curl -s --max-time 10 -w '\n%{http_code}' "${BASE_URL}$1" 2>/dev/null)" || true
  local code="${out##*$'\n'}"
  local body="${out%$'\n'*}"
  [ -n "$code" ] || code="000"
  printf '%s %s' "$code" "$body"
}

pass() { echo "PASS  $1"; }
fail() { echo "FAIL  $1"; failures=$((failures + 1)); }

# check_health PATH CHECK_NAME: HTTP 200, overall status UP, named check present and UP
check_health() {
  local path="$1" check="$2" result code body compact
  result="$(http_get "$path")"
  code="${result%% *}"
  body="${result#* }"
  compact="$(printf '%s' "$body" | tr -d ' \n\r\t')"

  if [ "$code" != "200" ]; then
    fail "GET $path -> HTTP $code (expected 200): $body"
    return
  fi
  case "$compact" in
    '{"status":"UP"'*|*',"status":"UP"}') ;;
    *) fail "GET $path -> overall status is not UP: $body"; return ;;
  esac
  case "$compact" in
    *'"name":"'"$check"'"'*) ;;
    *) fail "GET $path -> check '$check' is missing: $body"; return ;;
  esac
  case "$compact" in
    *'"status":"DOWN"'*) fail "GET $path -> a check is DOWN: $body"; return ;;
  esac
  pass "GET $path -> 200 UP (check '$check'): $body"
}

echo "smoke: target ${BASE_URL}, waiting up to ${WAIT_SECONDS}s for /health/ready"
deadline=$(( $(date +%s) + WAIT_SECONDS ))
while :; do
  result="$(http_get /health/ready)"
  [ "${result%% *}" = "200" ] && break
  if [ "$(date +%s)" -ge "$deadline" ]; then
    echo "FAIL  server not ready after ${WAIT_SECONDS}s (last answer: ${result})"
    exit 1
  fi
  sleep 2
done

check_health /health/live inkboard
check_health /health/ready database
check_health /health inkboard

# web app manifest with its Content-Type (web.xml mime-mapping; Tomcat's defaults have none for .webmanifest)
manifest_type="$(curl -s --max-time 10 -o /dev/null -w '%{content_type}' "${BASE_URL}/manifest.webmanifest" 2>/dev/null)" || true
case "$manifest_type" in
  application/manifest+json*) pass "GET /manifest.webmanifest -> Content-Type ${manifest_type}" ;;
  *) fail "GET /manifest.webmanifest -> Content-Type '${manifest_type}' (expected application/manifest+json)" ;;
esac

# the admin UI at / (index.html starts ui/app.js), its modules and messages; the old /ui/ address only redirects;
# the files of the old admin app are gone
check_static() {
  local path="$1" needle="$2" result code body
  result="$(http_get "$path")"
  code="${result%% *}"
  body="${result#* }"
  if [ "$code" != "200" ]; then
    fail "GET $path -> HTTP $code (expected 200)"
  elif [ -n "$needle" ] && [[ "$body" != *"$needle"* ]]; then
    fail "GET $path -> 200 but without '$needle'"
  else
    pass "GET $path -> 200${needle:+ (contains '$needle')}"
  fi
}
# the modules are content-versioned (import map + versioned entry script, ModuleVersions.java)
check_static / '<script type="module" src="/ui/app.js?v='
check_static / '<script type="importmap">'
check_static /ui/app.js 'createRouter'
check_static /ui/sections/index.js ''
check_static /ui/messages/common.de.json '"auth.login.title": "Anmelden"'
check_static /ui/messages/common.en.json '"auth.login.title": "Sign in"'
check_static /ui/ 'redirect.js'
check_static /editor/ 'editor.js'
check_static /sw.js 'service-worker.js'
for gone in /js/app.js /css/app.css /i18n/de.json /pwa/manifest.webmanifest; do
  result="$(http_get "$gone")"
  if [ "${result%% *}" = "404" ]; then pass "GET $gone -> 404 (old admin app removed)"; else fail "GET $gone -> HTTP ${result%% *} (expected 404)"; fi
done

# ---------------------------------------------------------------- admin API and Kindle endpoint

ADMIN_PASSWORD="${SMOKE_ADMIN_PASSWORD:-${INKBOARD_ADMIN_BOOTSTRAP_PASSWORD:-}}"
WORK="$(mktemp -d "${TMPDIR:-/tmp}/inkboard-smoke.XXXXXX")"
trap 'rm -rf "$WORK"' EXIT
JAR="$WORK/cookies"
CSRF="smoke"

# json_string KEY JSON -> first string value of "KEY":"..."
json_string() {
  printf '%s' "$2" | tr -d '\n' | sed -n 's/.*"'"$1"'":"\([^"]*\)".*/\1/p' | head -n 1
}

# json_escape TEXT -> TEXT as a JSON string literal
json_escape() {
  printf '"%s"' "$(printf '%s' "$1" | sed -e 's/\\/\\\\/g' -e 's/"/\\"/g')"
}

# api METHOD PATH [JSON BODY] -> prints "<status code> <body>"
api() {
  local out
  if [ $# -ge 3 ]; then
    out="$(curl -s --max-time 30 -b "$JAR" -c "$JAR" -X "$1" -H "X-CSRF-Token: $CSRF" \
      -H 'Content-Type: application/json' --data-binary @- -w '\n%{http_code}' "${BASE_URL}$2" <<<"$3")" || true
  else
    out="$(curl -s --max-time 30 -b "$JAR" -c "$JAR" -X "$1" -H "X-CSRF-Token: $CSRF" \
      -w '\n%{http_code}' "${BASE_URL}$2")" || true
  fi
  printf '%s %s' "${out##*$'\n'}" "${out%$'\n'*}"
}

check_png() {
  local file="$1" header
  header="$(od -An -tu1 -j16 -N10 "$file" | tr -s ' \n' ' ' | sed 's/^ //;s/ $//')"
  # width 1072 = 0 0 4 48, height 1448 = 0 0 5 168, bit depth 8, color type 0 (grayscale)
  if [ "$header" != "0 0 4 48 0 0 5 168 8 0" ]; then
    fail "Kindle PNG header is not 1072x1448 8-bit grayscale: [$header]"
    return
  fi
  pass "Kindle PNG is 1072x1448, 8-bit grayscale ($(wc -c <"$file" | tr -d ' ') bytes)"
  if command -v python3 >/dev/null 2>&1; then
    local levels
    levels="$(python3 -I - "$file" <<'PY' 2>&1
import struct, sys, zlib
data = open(sys.argv[1], 'rb').read()
pos, idat, width, height = 8, b'', 0, 0
while pos < len(data):
    length, kind = struct.unpack('>I4s', data[pos:pos + 8])
    chunk = data[pos + 8:pos + 8 + length]
    if kind == b'IHDR':
        width, height = struct.unpack('>II', chunk[:8])
    elif kind == b'IDAT':
        idat += chunk
    pos += 12 + length
raw = zlib.decompress(idat)
seen, prev, stride = set(), bytearray(width), width + 1
for y in range(height):
    ftype, line = raw[y * stride], bytearray(raw[y * stride + 1:(y + 1) * stride])
    for x in range(width):
        a = line[x - 1] if x else 0
        b, c = prev[x], (prev[x - 1] if x else 0)
        if ftype == 1: line[x] = (line[x] + a) & 255
        elif ftype == 2: line[x] = (line[x] + b) & 255
        elif ftype == 3: line[x] = (line[x] + (a + b) // 2) & 255
        elif ftype == 4:
            p = a + b - c; pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
            line[x] = (line[x] + (a if pa <= pb and pa <= pc else b if pb <= pc else c)) & 255
    seen.update(line)
    prev = line
print(len(seen))
PY
)"
    case "$levels" in
      ''|*[!0-9]*) fail "Kindle PNG: cannot count gray levels: $levels" ;;
      *) if [ "$levels" -ge 2 ] && [ "$levels" -le 16 ]; then pass "Kindle PNG has $levels gray levels (<= 16)";
         else fail "Kindle PNG has $levels gray levels (expected 2..16)"; fi ;;
    esac
  fi
}

if [ -z "$ADMIN_PASSWORD" ]; then
  echo "SKIP  admin API and Kindle image: set SMOKE_ADMIN_PASSWORD (or INKBOARD_ADMIN_BOOTSTRAP_PASSWORD)"
else
  result="$(api POST /api/admin/login "{\"password\":$(json_escape "$ADMIN_PASSWORD")}")"
  code="${result%% *}"; body="${result#* }"
  if [ "$code" != "200" ]; then
    fail "POST /api/admin/login -> HTTP $code: $body"
  else
    CSRF="$(json_string csrfToken "$body")"
    pass "POST /api/admin/login -> 200"
    # like a browser, curl does not keep a Secure cookie that came over plain HTTP
    if grep -q 'inkboard_session' "$JAR" 2>/dev/null; then
      pass "session cookie stored (usable over ${BASE_URL%%:*})"
    else
      fail "session cookie was not stored (Secure over plain HTTP?)"
    fi
    ready=1
    case "$(printf '%s' "$body" | tr -d ' ')" in
      *'"passwordChangeRequired":true'*)
        if [ -z "${SMOKE_NEW_PASSWORD:-}" ]; then
          fail "the bootstrap password must be changed first: set SMOKE_NEW_PASSWORD"
          ready=0
        else
          result="$(api POST /api/admin/password "{\"currentPassword\":$(json_escape "$ADMIN_PASSWORD"),\"newPassword\":$(json_escape "$SMOKE_NEW_PASSWORD")}")"
          if [ "${result%% *}" = "200" ]; then
            CSRF="$(json_string csrfToken "${result#* }")"
            pass "POST /api/admin/password -> 200 (forced change done)"
          else
            fail "POST /api/admin/password -> ${result%% *}: ${result#* }"
            ready=0
          fi
        fi ;;
    esac

    if [ "$ready" = 1 ]; then
      result="$(api POST /api/admin/targets '{"name":"Smoke test","withDefaultPage":true}')"
      code="${result%% *}"; body="${result#* }"
      target_id="$(json_string id "$body")"
      token="$(json_string accessToken "$body")"
      if [ "$code" != "201" ] || [ -z "$target_id" ] || [ -z "$token" ]; then
        fail "POST /api/admin/targets -> HTTP $code"
      else
        pass "POST /api/admin/targets -> 201 (target with default page)"
        png="$WORK/kindle.png"
        headers="$WORK/headers"
        code="$(curl -s --max-time 60 -D "$headers" -o "$png" -w '%{http_code}' \
          "${BASE_URL}/api/targets/${target_id}/image.png?token=${token}&battery=88&charging=0&script=1")"
        if [ "$code" = "200" ]; then
          pass "GET Kindle image -> 200"
          check_png "$png"
          if grep -qi '^cache-control:.*no-store' "$headers"; then pass "Kindle image has Cache-Control: no-store";
          else fail "Kindle image lacks Cache-Control: no-store"; fi
          for header in X-Inkboard-Schedule X-Inkboard-Timezone X-Inkboard-Tz-Posix X-Inkboard-Refresh; do
            if grep -qi "^${header}: ." "$headers"; then pass "Kindle image has ${header}";
            else fail "Kindle image lacks ${header}"; fi
          done
        else
          fail "GET Kindle image -> HTTP $code"
        fi
        code="$(curl -s --max-time 30 -o /dev/null -w '%{http_code}' \
          "${BASE_URL}/api/admin/targets?_wadl")"
        if [ "$code" = "404" ]; then pass "GET ?_wadl -> 404"; else fail "GET ?_wadl -> HTTP $code (expected 404)"; fi
        result="$(curl -s --max-time 30 -w '\n%{http_code}' "${BASE_URL}/api/admin/targets?%5Fwadl")"
        code="${result##*$'\n'}"
        case "$code:${result%$'\n'*}" in
          401:*'<resource'*|404:*'<resource'*|401:*'"resource"'*|404:*'"resource"'*) fail "GET ?%5Fwadl describes the API" ;;
          401:*|404:*) pass "GET ?%5Fwadl -> $code without a description" ;;
          *) fail "GET ?%5Fwadl -> HTTP $code (expected 401/404)" ;;
        esac
        result="$(curl -s --max-time 30 -w '\n%{http_code}' -H 'Content-Type: text/plain; charset=x-nope' \
          "${BASE_URL}/api/admin/session")"
        code="${result##*$'\n'}"
        case "$code:${result%$'\n'*}" in
          400:*org.apache*|400:*Exception*) fail "unknown charset -> 400, but with a stack trace" ;;
          400:*) pass "unknown charset -> 400" ;;
          *) fail "unknown charset -> HTTP $code (expected 400)" ;;
        esac
        code="$(curl -s --max-time 30 -o /dev/null -w '%{http_code}' -X POST -H 'Content-Type: application/json' \
          -H 'X-CSRF-Token: x' -H 'Content-Length: 67108864' --data-binary '{}' \
          "${BASE_URL}/api/admin/login")"
        if [ "$code" = "413" ]; then pass "oversized login body -> 413";
        else fail "oversized login body -> HTTP $code (expected 413)"; fi
        code="$(curl -s --max-time 60 -o /dev/null -w '%{http_code}' -H "X-Inkboard-Token: ${token}" \
          "${BASE_URL}/api/targets/${target_id}/image.png?token=wrong-token")"
        if [ "$code" = "200" ]; then pass "GET Kindle image with the token in X-Inkboard-Token (wins) -> 200";
        else fail "GET Kindle image with the token in X-Inkboard-Token -> HTTP $code (expected 200)"; fi
        code="$(curl -s --max-time 60 -o /dev/null -w '%{http_code}' -H 'X-Inkboard-Token;' \
          "${BASE_URL}/api/targets/${target_id}/image.png?token=${token}")"
        if [ "$code" = "200" ]; then pass "an empty X-Inkboard-Token does not override the query token";
        else fail "an empty X-Inkboard-Token with the query token -> HTTP $code (expected 200)"; fi
        if [ -n "${SMOKE_SERVER_LOG:-}" ]; then
          sleep 1
          if grep -E '(^|[|] )access ' "$SMOKE_SERVER_LOG" 2>/dev/null | grep -qF -e "$token" -e 'token='; then
            fail "the access log contains the Kindle token"
          elif grep -qE '(^|[|] )access .*/image\.png' "$SMOKE_SERVER_LOG" 2>/dev/null; then
            pass "the access log does not contain the Kindle token"
          else
            fail "no access log lines in SMOKE_SERVER_LOG"
          fi
        fi
        code="$(curl -s --max-time 30 -o /dev/null -w '%{http_code}' \
          "${BASE_URL}/api/targets/${target_id}/image.png?token=wrong-token")"
        if [ "$code" = "401" ]; then pass "GET Kindle image with a wrong token -> 401";
        else fail "GET Kindle image with a wrong token -> HTTP $code (expected 401)"; fi
        result="$(api GET "/api/admin/targets/${target_id}")"
        case "$(printf '%s' "${result#* }" | tr -d ' ')" in
          *'"state":"ONLINE"'*'"battery":88'*|*'"battery":88'*'"state":"ONLINE"'*) pass "target status ONLINE with battery 88" ;;
          *) fail "target status after the fetch: ${result#* }" ;;
        esac
        # kindle-dash package (M8): a zip with the per-target fetch script that carries the server URL and token
        kzip="$WORK/inkboard-kindle.zip"
        code="$(curl -s --max-time 30 -b "$JAR" -o "$kzip" -w '%{http_code}' \
          "${BASE_URL}/api/admin/targets/${target_id}/kindle-dash/inkboard-kindle.zip?server=http://inkboard.example:8080")"
        if [ "$code" != "200" ]; then
          fail "GET kindle-dash zip -> HTTP $code"
        elif ! command -v unzip >/dev/null 2>&1; then
          pass "GET kindle-dash zip -> 200 (unzip not installed, contents not checked)"
        elif unzip -p "$kzip" inkboard-kindle/local/fetch-dashboard.sh 2>/dev/null \
            | grep -qF "http://inkboard.example:8080" \
            && unzip -p "$kzip" inkboard-kindle/local/fetch-dashboard.sh | grep -qF -- "$token" \
            && unzip -l "$kzip" | grep -q 'inkboard-kindle/install.sh'; then
          pass "GET kindle-dash zip -> 200 (fetch script with server URL and token, installer)"
        else
          fail "GET kindle-dash zip: unexpected contents"
        fi
        code="$(curl -s --max-time 30 -o /dev/null -w '%{http_code}' \
          "${BASE_URL}/api/admin/targets/${target_id}/kindle-dash/inkboard-kindle.zip")"
        if [ "$code" = "401" ]; then pass "kindle-dash zip without a session -> 401";
        else fail "kindle-dash zip without a session -> HTTP $code (expected 401)"; fi
        result="$(api DELETE "/api/admin/targets/${target_id}")"
        if [ "${result%% *}" = "204" ]; then pass "DELETE target -> 204"; else fail "DELETE target -> ${result%% *}"; fi
      fi
      # backup download (M6c): a complete gzip'ed psql script
      backup="$WORK/backup.sql.gz"
      code="$(curl -s --max-time 300 -b "$JAR" -D "$WORK/backup-headers" -o "$backup" -w '%{http_code}' \
        "${BASE_URL}/api/admin/backup")"
      if [ "$code" != "200" ]; then
        fail "GET /api/admin/backup -> HTTP $code"
      elif ! gzip -t "$backup" 2>/dev/null; then
        fail "GET /api/admin/backup: not a complete gzip file"
      elif [ "$(gzip -dc "$backup" | head -c 18)" != "-- Inkboard backup" ] \
          || [ "$(gzip -dc "$backup" | tail -n 1)" != "COMMIT;" ]; then
        fail "GET /api/admin/backup: not an Inkboard backup script"
      elif ! grep -qi '^content-disposition: attachment; filename="inkboard-backup-' "$WORK/backup-headers"; then
        fail "GET /api/admin/backup: no download file name"
      else
        pass "GET /api/admin/backup -> 200, complete backup script ($(wc -c <"$backup" | tr -d ' ') bytes gzip)"
      fi
    fi
    api POST /api/admin/logout >/dev/null
  fi
fi

if [ "$failures" -eq 0 ]; then
  echo "smoke: OK"
  exit 0
fi
echo "smoke: ${failures} check(s) failed"
exit 1

# Configuration

Part of the [Inkboard documentation](../README.md#documentation).

## Environment variables

All functional configuration is stored in the database and edited in the web application. The server reads only
bootstrap values from the environment (MicroProfile Config):

| Variable | Default | Meaning |
|---|---|---|
| `INKBOARD_DATA_DIR` | `/data` | Data directory: `secret.key` (encryption key of stored secrets), weather cache |
| `INKBOARD_DB_URL` | `jdbc:postgresql://localhost:5432/inkboard` | PostgreSQL JDBC URL |
| `INKBOARD_DB_USER` | `inkboard` | Database user; owns the database, since Flyway creates the tables |
| `INKBOARD_DB_PASSWORD` / `INKBOARD_DB_PASSWORD_FILE` | – | Password, or a file containing it (Docker secret); not both |
| `INKBOARD_ADMIN_BOOTSTRAP_PASSWORD` | generated, logged once at WARN | First admin password; must be changed at the first login |
| `INKBOARD_DB_STARTUP_TIMEOUT` | `120` | Seconds to wait for an unreachable database at startup before exiting with status 1 |
| `INKBOARD_TRUSTED_PROXIES` | – | Comma-separated IP addresses of reverse proxies whose `X-Forwarded-Proto` and `X-Forwarded-For` are trusted |
| `INKBOARD_WEATHER_WARNINGS_WFS_URL` | DWD GeoServer | Alternative WFS endpoint for weather warnings (tests, or if DWD moves the service) |
| `TZ` | `Europe/Berlin` in the compose file | Time zone of the logs; images use each target's own time zone |

Compose variables (in `.env`): `INKBOARD_IMAGE` (default `inkboard:latest`), `INKBOARD_HTTP_PORT` (default `8080`;
`127.0.0.1:8080` publishes on loopback only), `INKBOARD_ADMIN_BOOTSTRAP_PASSWORD`.

## Database connection

Inkboard adds deadlines to the configured JDBC URL; parameters already present in the URL take precedence. The
request pool (web app and Kindle endpoint, at most 8 connections) uses `lock_timeout=5s`, `statement_timeout=8s` and
driver timeouts of 5 s (connect, login) and 10 s (socket). A frozen database therefore ends in HTTP 503 after about
10 s, or about 20 s when requests queue for a connection; both are below the 25 s timeout of the Kindle script. The
maintenance pool (Flyway, backup download) uses `lock_timeout=60s`, no statement timeout and a 900 s socket timeout.

If the database is unreachable at startup, Inkboard retries with backoff and answers 503 on `/health/ready` and the
API. After `INKBOARD_DB_STARTUP_TIMEOUT` it exits with status 1, and the container restart policy starts it again.
Other startup failures (unreadable password file, unusable data directory, failed migration) also end the JVM with
status 1.

## Docker image

```sh
scripts/build-image.sh                        # mvn package (no tests) + docker buildx build --load -t inkboard:latest .
scripts/build-image.sh -t inkboard:1.0.0      # another tag
scripts/build-image.sh --platform linux/amd64,linux/arm64 -t registry.example/inkboard:1.0.0 --push
                                              # multi-arch; requires a docker-container builder (docker buildx create --use)
scripts/docker-check.sh inkboard:latest       # compose stack, smoke test, stop/restart checks; removes everything afterwards
```

The [`Dockerfile`](../Dockerfile) installs the official Apache TomEE 11.0.0-M2 MicroProfile distribution (SHA-256
pinned) on `eclipse-temurin:25-jre-alpine`, replaces TomEE's `slf4j-jdk14` by Log4j2, adds the PostgreSQL driver,
and unpacks the WAR as `webapps/ROOT`. The image is about 320 MB.

- The process runs as UID/GID 568, never as root. The root file system can be read-only; only `/data` and the tmpfs
  mounts of the compose file are writable.
- Port 8080, plain HTTP. No shutdown port, no auto-deployment.
- The healthcheck succeeds only on HTTP 200 from `/health/ready` (database reachable, migrations applied).
- The JVM runs as PID 1, so `docker stop` (SIGTERM) shuts Inkboard down in about one second.
- The JVM heap is half of the container memory limit (`mem_limit: 1g` in the compose file; at least 768 MB).

Without Docker Swarm, compose bind-mounts a file secret with the owner and mode of the host file; the `uid`, `gid`
and `mode` options are ignored. The password file therefore needs owner `568:568` and mode `400`. The `postgres`
service reads it as root before switching users. If Inkboard cannot read the file, it logs the path, its own UID and
the file's owner and mode, and exits.

Installation on TrueNAS SCALE: [truenas.md](truenas.md).

## HTTPS

Inkboard serves plain HTTP because the Kindle cannot use current TLS versions; Kindles always fetch
`http://<server>:8080/...` directly. Do not expose port 8080 to the internet. For the web application, a reverse
proxy (Caddy, Traefik, nginx) can terminate HTTPS:

- Set `INKBOARD_TRUSTED_PROXIES=<proxy IP>`. Inkboard then trusts `X-Forwarded-Proto` and `X-Forwarded-For` from that
  address, marks the session cookie `Secure` and applies login rate limiting to the real client address.
- The proxy must send `X-Forwarded-Proto: https` and `X-Forwarded-For` (Caddy and Traefik do by default). Example
  (Caddy): `inkboard.example.lan { reverse_proxy <server>:8080 }`.
- In a secure context the web application also registers a service worker (offline shell, installable app). Over
  plain HTTP it works without one; "Add to Home Screen" works on iOS and Android in both cases.


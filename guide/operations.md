# Operations

Part of the [Inkboard documentation](../README.md#documentation).

## Updating

1. Download a backup and keep `secret.key` (see [Backup and restore](#backup-and-restore)).
2. Build or pull the new image and run `docker compose up -d` (TrueNAS SCALE: [Updating](truenas.md#updating)).
3. Flyway migrates the database at startup; `/health/ready` reports healthy afterwards. Downgrading requires a
   backup taken with the older version.

The web application's files are served with `Cache-Control: no-cache` and a content-hash ETag, so browsers load the
new version on the next request. In addition, every JavaScript module is loaded under a URL that contains a hash of
its content (an import map in the HTML pages), because Safari can keep a module in memory despite `no-cache`. A page
that was opened before the update and loads a section afterwards says that a new version is available and offers a
reload button. Browsers that cached the web application before 2026-12-19 need one hard reload.

The interface with tab bar and sidebar keeps the address `http://<server>:8080/`, so bookmarks and home-screen web
clips need no change. The former `/ui/` address and links to former sections (e.g. `#/targets`, `#/status`) are
redirected to their new places.

The Kindle needs no change unless its device page reports *Skript veraltet* (script outdated); in that case download
the package again and re-run `install.sh`.

## PostgreSQL major upgrade

PostgreSQL cannot open the data directory of an older major version. Dump, start the new major on a new volume and
restore:

```sh
docker compose exec -T postgres pg_dump -U inkboard -d inkboard -Fc > inkboard-pg18.pgdump
docker compose down                                  # keeps the volumes
# docker-compose.yml: image postgres:19-alpine and a new volume for /var/lib/postgresql (e.g. pgdata19)
docker compose up -d postgres
docker compose exec -T postgres pg_restore -U inkboard -d inkboard --no-owner < inkboard-pg18.pgdump
docker compose up -d
```

Minor updates (e.g. 18.1 to 18.2) require only a new image.

## Backup and restore

An installation consists of two parts, and both must be backed up:

1. The database.
2. **`secret.key` in the data directory.** Stored secrets (CalDAV passwords, API keys, device tokens) are encrypted
   with it. Without the key, Inkboard starts with a new one, every Kindle is refused with 401 until its token is
   regenerated, and calendar subscriptions and transit API keys must be entered again.

*Mehr* → *Einstellungen* → *Sicherung* → *Sicherung herunterladen* (More → Settings → Backup → Download backup;
`GET /api/admin/backup`) produces `inkboard-backup-<time>.sql.gz`, a consistent data-only dump in `psql` format. It
contains no schema; the restore target must have been created by the same Inkboard version, which the script checks
before changing anything. The script runs in one transaction.

```sh
docker compose stop inkboard
# for a new, empty database only: let the same Inkboard version create the tables once
#   docker compose up -d inkboard && (wait for /health/ready) && docker compose stop inkboard
gunzip -c inkboard-backup-20261206-120000Z.sql.gz \
  | docker compose exec -T postgres psql -v ON_ERROR_STOP=1 -U inkboard -d inkboard
# restore secret.key into the data volume (owner 568, mode 600); the volume is "<project>_data", see docker volume ls
docker run --rm -v inkboard_data:/data -v "$PWD":/in:ro alpine \
  sh -c 'cp /in/secret.key /data/secret.key && chown 568:568 /data/secret.key && chmod 600 /data/secret.key'
docker compose start inkboard
```

With a host path instead of a named volume, copy `secret.key` as root and apply the same owner and mode. The
`postgres` commands use the container's Unix socket, which the compose file sets to `trust`; a volume initialized
before that setting needs `-e PGPASSWORD="$(cat secrets/db_password.txt)"` after `exec -T`.

Volume backups are an alternative: back up `data` (`/data`) and `pgdata` (`/var/lib/postgresql`). A file-level copy
of `pgdata` is consistent only while PostgreSQL is stopped or as an atomic snapshot (e.g. ZFS); otherwise use the
download above or `pg_dump -Fc` and `pg_restore --clean --if-exists`.


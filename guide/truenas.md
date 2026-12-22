# TrueNAS SCALE

Part of the [Inkboard documentation](../README.md#documentation).

Inkboard runs on TrueNAS SCALE as a Custom App built from [`docker-compose.yml`](../docker-compose.yml). The
Inkboard container runs as UID/GID 568, which is the TrueNAS "apps" user, so datasets owned by `apps` are writable
for it without further changes. The general container settings are described in
[Configuration](configuration.md).

## Datasets

Create three datasets, for example below `apps/inkboard` on the pool `tank`:

| Dataset | Mount point in the container | Owner |
|---|---|---|
| `apps/inkboard/data` | `/data` | `568:568` (Inkboard) |
| `apps/inkboard/postgres` | `/var/lib/postgresql` | set by the `postgres` image itself |
| `apps/inkboard/secrets` | – (file secret) | – |

```sh
chown 568:568 /mnt/tank/apps/inkboard/data
cd /mnt/tank/apps/inkboard/secrets
openssl rand -base64 32 | tr -d '\n' > db_password.txt
chown 568:568 db_password.txt && chmod 400 db_password.txt
```

Compose bind-mounts the file secret with the owner and mode of the host file, so owner `568:568` and mode `400` are
required (see [Docker image](configuration.md#docker-image)). As an alternative to the file, set
`POSTGRES_PASSWORD` and `INKBOARD_DB_PASSWORD` as environment variables instead of the `*_FILE` variables; both
services need the same value.

## Image

TrueNAS pulls the image from a registry. Build it for amd64 and push it:

```sh
scripts/build-image.sh --platform linux/amd64 -t <registry>/inkboard:<version> --push
```

Without a registry, transfer the image over SSH: `docker save inkboard:latest | ssh <nas> docker load`.

## Installation as a Custom App

1. Apps → Discover Apps → Custom App → Install via YAML.
2. Paste `docker-compose.yml` and set `image:` of the `inkboard` service to the pushed image.
3. Replace the named volumes by host paths:
   `/mnt/tank/apps/inkboard/data:/data` and `/mnt/tank/apps/inkboard/postgres:/var/lib/postgresql`.
4. Set the secret `file:` to the absolute path of the password file
   (`/mnt/tank/apps/inkboard/secrets/db_password.txt`).
5. Install. The app is healthy when `/health/ready` answers 200, usually after about 15 s. Continue with step 3 of
   the [Quick start](../README.md#quick-start).

## Updating

1. Download a backup and keep `secret.key` ([Backup and restore](operations.md#backup-and-restore)).
2. Push the new image and change the image tag of the Custom App. Flyway migrates the database at startup.

PostgreSQL major upgrades need a dump and restore ([PostgreSQL major upgrade](operations.md#postgresql-major-upgrade));
on TrueNAS, the new major version gets a new dataset for `/var/lib/postgresql`.

## Backup

Back up both datasets. `data` holds `secret.key`, without which stored secrets (CalDAV passwords, API keys, device
tokens) cannot be decrypted; the database holds everything else. A recursive ZFS snapshot of `apps/inkboard` is atomic
and therefore consistent; a file-level copy of `postgres` is consistent only while PostgreSQL is stopped. The logical
backup in the web application is described in [Backup and restore](operations.md#backup-and-restore). With host paths
instead of named volumes, restore `secret.key` as root with owner `568:568` and mode `600`.

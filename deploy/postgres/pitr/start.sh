#!/bin/sh
set -eu
chown postgres:postgres /archive /base
chmod 700 /archive /base
exec docker-entrypoint.sh postgres -c wal_level=replica -c archive_mode=on \
  -c archive_timeout=60s -c 'archive_command=sh /lab/archive.sh "%p" "%f"'

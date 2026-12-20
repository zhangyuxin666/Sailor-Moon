#!/bin/sh
set -eu
# 独立空卷，绝不清空或复用已有实例。
test -n "$TARGET_UTC"
test -z "$(ls -A "$PGDATA")"
pg_verifybackup /base/snapshot
cp -a /base/snapshot/. "$PGDATA/"
chown postgres:postgres "$PGDATA"
chmod 700 "$PGDATA"
gosu postgres touch "$PGDATA/recovery.signal"
exec gosu postgres postgres -D "$PGDATA" -c archive_mode=off \
  -c 'restore_command=cp "/archive/%f" "%p"' \
  -c "recovery_target_time=$TARGET_UTC" -c recovery_target_action=promote -c recovery_target_timeline=current

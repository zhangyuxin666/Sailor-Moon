#!/bin/sh
set -eu
chown postgres:postgres /archive /base
chmod 700 /archive /base  # 【WAL归档】开启归档后，PostgreSQL 调用 archive.sh 保存已完成的日志段。（演练建表后：物理基础备份）
exec docker-entrypoint.sh postgres -c wal_level=replica -c archive_mode=on \
  -c archive_timeout=60s -c 'archive_command=sh /lab/archive.sh "%p" "%f"'

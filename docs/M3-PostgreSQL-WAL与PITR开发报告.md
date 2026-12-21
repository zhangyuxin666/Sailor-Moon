# M3 · PostgreSQL WAL 归档与时间点恢复

## 安全运行与教学入口

在仓库根执行 pwsh -File scripts/pitr.ps1 -Rounds 2（1–5 轮）。需要本机 pgvector/pgvector:pg16 与 Docker Compose v2。一次运行包括建库、备份、自动选取删除前的 UTC 目标、恢复、核对和清理。用 pwsh -File scripts/test-backup-contract.ps1 检查原逻辑备份合同。保留 scripts/backup.ps1、restore.ps1、compose.replication.yml 原样。pg_dump 逻辑快照仍用于日常备份，物理恢复仅适用本实验集群。

1. 读 compose.pitr.yml。每轮新建 pitr 加 12 位随机十六进制的项目、内部网络、source、base、archive、recovered 四卷。无宿主端口、无生产挂载。恢复端只读基础备份和归档。scripts/pitr.ps1 的 Remove-Lab 限定项目名，在 finally 用 down -v 清理本轮。不要给脚本传现有数据库地址。
2. deploy/postgres/pitr/start.sh 用 wal_level=replica、archive_mode=on、archive_timeout=60s，archive_command 调用 archive.sh。目录属 postgres、模式 700，文件 600。同名先 cmp，临时文件落盘后以硬链接原子发布，异内容冲突时报错。pg_switch_wal 主动封段，脚本等待目标文件名且 failed_count 为零，超时失败。重启源容器后再次检查文件。
3. Save-LabBase 用 pg_basebackup -D /base/snapshot -X stream -c fast -l 项目名。流式接收备份期间所需日志，快速检查点适用于小型实验。pg_verifybackup 先后在源端、恢复端验证清单。备份时刻由库时钟输出。
4. Test-LabRestore → deploy/postgres/pitr/restore.sh 只复制到空的 PGDATA。写 recovery.signal，restore_command 从只读卷按 %f 取回到 %p，recovery_target_time 取服务器 clock_timestamp 转 UTC 微秒和 +00，timeline=current，action=promote。脚本等待 pg_is_in_recovery() 为假后才读取数据。独立恢复配置可用 TARGET_UTC 指定同一备份链覆盖的历史时点，需新空恢复卷，自动演练固定选在 B 提交后与删除前。

## DB-01～12 运行记录

PostgreSQL 16.15，Linux amd64，Docker Desktop。以下时间来自测试数据库时钟。

| 轮次 | 项目 | 目标 UTC | 基础备份含校验 | 恢复至可查询 | 归档成功/失败 |
|---|---|---|---|---|---|
| 1 | pitrb9f49e2ba3d8 | 2026-12-20 03:54:34.904546+00 | 8.12 s | 2.91 s | 4/0 |
| 2 | pitr7b92e1c94e20 | 2026-12-20 03:54:54.038715+00 | 1.75 s | 2.85 s | 5/0 |

- DB-01～03 通过。不同项目，pg_stat_archiver.last_archived_wal 为 000000010000000000000004，重启仍存在，16777216 字节。
- DB-04～05 通过。每份 39M，backup successfully verified。
- DB-06～10 通过。基础备份只有 A。独立 psql 提交 B，再取目标时刻，另一次事务删除，两次 after delete=0。两轮 restored=A,B 且源端再次计数为 0。第一轮 recovery stopping before commit of transaction 733，删除提交时间 03:54:36.16406+00；redo done at 0/40001E0，archive recovery complete。第二轮停止于 03:54:54.498784+00 的提交前。B 不在基础副本中，说明已重放归档。
- DB-11～12 通过。原有 23 个纯脚本检查通过，未对真实业务做逻辑恢复。两轮独立项目完成并清理。

首次调试因 Windows 行尾导致 archive_command 解析失败，已转换 LF 并在 .gitattributes 固定。启动期间探测可能记录 starting up，最终以提升和内容断言为准。未模拟磁盘满、归档损坏或长期保留，不能据此推算生产恢复时间。演示时重点对照三个不同事务的顺序，解释为什么仅恢复基础副本得不到 B。

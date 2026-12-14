# Elasticsearch 全文、语义与深分页

## 已实现能力

- Elasticsearch 8.15 单节点搜索服务，索引别名默认 `activity-search-v1`
- 活动标题、原始需求、生成方案和知识库分片统一进入搜索索引
- `search_as_you_type` 联想建议，输入停顿约 280 ms 后展示候选
- BM25 全文检索、`fuzziness=AUTO` 模糊匹配和 term 纠错提示
- 1536 维 `dense_vector` + kNN 余弦相似度语义检索
- 服务端先转义原文，再插入 `<mark>`，避免把业务文本中的 HTML 直接返回给浏览器
- 千万级模拟索引 `activity-search-deep-v1`，使用 `search_after` 读取任意游标后的数据
- 业务写入后的应用级双写，以及 PostgreSQL 事务 outbox 的 CDC 补偿链路

## 两条同步链路

### 双写

`SEARCH_SYNC_MODE=dual-write` 时，活动或知识资料提交成功后，`SearchDualWriter`
在数据库事务提交后立即读取最新业务记录并写入 Elasticsearch。即使 Elasticsearch
暂时故障，V20 迁移创建的 outbox 事件仍会保留，由后台同步器重试。

### CDC/outbox

`SEARCH_SYNC_MODE=canal` 时关闭应用级即时写入，只由 `SearchSyncRelay` 消费
PostgreSQL 中已经提交的变更事件。触发器覆盖：

- `activities` 的 INSERT、UPDATE、DELETE
- `rag_documents` 的 INSERT、UPDATE、DELETE

这里使用 outbox 是因为本项目业务库是 PostgreSQL。Apache Canal 的官方主链路依赖
MySQL binlog，不能直接监听 PostgreSQL。若课程验收强制使用 Canal 本体，需要将业务
库切换为 MySQL，或使用 Debezium PostgreSQL connector；当前实现保留了相同的
“业务库提交后异步同步到 ES”的 CDC 角色，并可通过 `SEARCH_SYNC_MODE` 切换。

## API

| 方法 | 路径 | 用途 |
| --- | --- | --- |
| GET | `/api/search?q=关键词&mode=fulltext` | 全文、模糊纠错与高亮 |
| GET | `/api/search?q=问题&mode=semantic` | ES kNN 语义搜索 |
| GET | `/api/search/suggest?q=迎` | 搜索联想 |
| POST | `/api/search/reindex` | 从 PostgreSQL 全量重建搜索索引 |
| GET | `/api/search/health` | ES、索引和同步模式状态 |
| POST | `/api/search/deep/seed?count=10000000` | 后台生成千万级演示数据 |
| GET | `/api/search/deep/status` | 查看生成进度 |
| GET | `/api/search/deep?after=4100000&size=10` | 读取 410 万条后的 10 条 |

页面入口为 `/search`，位于管理者侧边栏“全局搜索”。

## 深分页

`from + size` 在 Elasticsearch 默认受 `index.max_result_window=10000` 限制，
而且 `from=4100000` 会让协调节点跳过前面全部记录。本项目为模拟数据写入唯一、
递增的 `rank` 字段，查询：

```json
{
  "size": 10,
  "sort": [{ "rank": "asc" }],
  "search_after": [4100000]
}
```

因此返回 `rank` 为 `4100001` 到 `4100010` 的十条记录，并给出下一次查询游标。
接口响应中的 `uses_from_size_offset=false` 可用于验收说明。

千万级数据会占用较多磁盘与时间，只在页面明确确认后启动；生成进度可在同一页面查看。

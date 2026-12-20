# 搜索实验台归档

`docs/SearchLabArchive.tsx` 是原来的搜索实验台页面源码，包含：

- 全文与纠错模式切换
- 语义搜索模式
- 同步业务库到 ES 索引
- 千万级深分页实验（`search_after`）

当前版本不在应用菜单、前端路由和后端页面入口中暴露该页面，避免普通搜索页面被实验功能干扰。

后端仍保留以下能力，后续需要恢复实验台时可以直接重新接入：

- `SearchService` 的全文、纠错、语义 kNN 查询
- `SearchController` 的 `/api/search/reindex`、`/api/search/deep/**` 接口
- `SearchDeepService` 的千万级深分页演示逻辑
- Elasticsearch 索引 `activity-search-deep-v1`

恢复时把 `docs/SearchLabArchive.tsx` 放回 `web/src/features/search/`，再添加 `/search/lab` 页面路由和管理员菜单即可。

// 展示当前账号收藏的活动。

import { Link } from 'react-router-dom';
import DataState from '../../components/DataState';
import { api, useApi } from '../../lib/api';
import { useAuth } from '../../lib/auth';

export default function Favorites() {
  const { account } = useAuth();
  const { data, loading, error, reload } = useApi<{
    favorites: { id: string; title: string }[];
  }>(() => api('/me/favorites'), [account?.id]);

  return <div className="workspace-page">
    <header className="ws-header workspace-heading"><h1>我的收藏</h1></header>
    <section className="ws-panel" aria-label="收藏的活动">
      <DataState loading={loading} error={error} onRetry={reload}
        empty={!loading && !error && !data?.favorites.length} emptyText="暂无收藏活动" />
      <div className="ws-list">{data?.favorites.map((item) =>
        <Link className="ws-list-item workspace-row" key={item.id}
          to={`/participation?activity=${encodeURIComponent(item.id)}`}>
          <span><strong>{item.title}</strong></span><b aria-hidden="true">›</b>
        </Link>
      )}</div>
    </section>
  </div>;
}

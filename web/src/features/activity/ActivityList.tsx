// 展示当前用户可见的活动列表与筛选。

import { activityStatusLabel } from '../../lib/activity-view';
import { Link, useSearchParams } from 'react-router-dom';
import { api, useApi } from '../../lib/api';
import DataState from '../../components/DataState';
import { formatDate } from '../../lib/utils';
import type { ActivityListResponse, DraftListResponse } from '../../types';

export default function ActivityList() {
  const [params, setParams] = useSearchParams();
  const status = params.get('status') ?? '';
  const query = params.get('q') ?? '';
  const { data, loading, error, reload } = useApi(async () => {
    const [published, editing] = await Promise.all([
      api<ActivityListResponse>('/portal/activities'),
      api<DraftListResponse>('/agent/drafts/activities'),
    ]);
    return { published, editing };
  });

  const rows = [
    ...(data?.editing.drafts ?? []).map((item) => ({
      href: '/activity/new?draft=' + encodeURIComponent(item.id),
      title: item.title,
      status: '编辑中',
      color: 'amber',
      date: item.updated_at,
      className: item.class_name,
    })),
    ...(data?.published.activities ?? []).map((item) => ({
      href: '/activity/' + encodeURIComponent(item.id),
      title: item.title,
      status: activityStatusLabel(item),
      color: ['ready', 'finished'].includes(item.status) ? 'green' : '',
      date: item.created_at,
      className: '',
    })),
  ].sort((first, second) => (second.date ?? '').localeCompare(first.date ?? ''));
  const labels = new Set(rows.map(item => item.status));
  if (status) labels.add(status);
  function filter(key: string, value: string) {
    const next = new URLSearchParams(params);
    if (value) next.set(key, value); else next.delete(key);
    setParams(next, { replace: true });
  }
  const results = rows.filter((item) => (!status || item.status === status) && item.title.toLocaleLowerCase().includes(query.trim().toLocaleLowerCase()));

  return (
    <div className="workspace-page">
      <header className="ws-header workspace-heading">
        <h1>活动管理</h1>
        <Link className="ws-button" to="/activity/new">发布活动</Link>
      </header>
      <section className="ws-panel" aria-label="活动列表">
        <div className="workspace-search ws-actions">
          <input className="ws-input" type="search" aria-label="搜索活动标题" placeholder="搜索活动标题" value={query}
            onChange={(event) => filter('q', event.target.value)} />
          <select className="ws-select" style={{width: 'min(100%, 200px)'}} aria-label="筛选活动状态"
            value={status} onChange={e => filter('status', e.target.value)}>
            <option value="">全部状态</option>
            {[...labels].map(label => <option key={label}>{label}</option>)}
          </select>
        </div>
        <DataState loading={loading} error={error} onRetry={reload} loadingText="正在读取活动…"
          empty={!loading && !error && results.length === 0}
          emptyText={query.trim() || status ? '没有找到匹配的活动' : '暂无活动'} />
        {results.length > 0 && <div className="ws-list">
          {results.map((item) => <Link key={item.href} className="ws-list-item workspace-row" to={item.href}>
            <span>
              <strong>{item.title}</strong>
              {(item.className || item.date) && <small>{[item.className, item.date && formatDate(item.date)].filter(Boolean).join(' · ')}</small>}
            </span>
            <span className={'ws-tag ' + item.color}>{item.status}</span>
            <b aria-hidden="true">›</b>
          </Link>)}
        </div>}
      </section>
      <details className="journal-tools">
        <summary>更多创建工具</summary>
        <div className="ws-actions">
          <Link to="/agent">智能助手</Link>
          <Link to="/templates">常用模板</Link>
          <Link to="/knowledge">参考资料</Link>
        </div>
      </details>
    </div>
  );
}

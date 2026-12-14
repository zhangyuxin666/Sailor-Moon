// 展示当前用户可见的活动列表与筛选。

import { Link, useSearchParams } from 'react-router-dom';
import { api, useApi } from '../../lib/api';
import DataState from '../../components/DataState';
import { formatDate } from '../../lib/utils';
import type { ActivityListResponse, DraftListResponse } from '../../types';

const statusLabels: Record<string, string> = {
  queued: '待发布', running: '发布中', ready: '已发布', failed: '发布失败',
  finished: '已结束', waiting_input: '待补充', cancelled: '已取消',
};

export default function ActivityList() {
  const [params, setParams] = useSearchParams();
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
      status: statusLabels[item.status] ?? item.status,
      color: ['ready', 'finished'].includes(item.status) ? 'green' : '',
      date: item.created_at,
      className: '',
    })),
  ].sort((first, second) => (second.date ?? '').localeCompare(first.date ?? ''));
  const results = rows.filter((item) => item.title.toLocaleLowerCase().includes(query.trim().toLocaleLowerCase()));

  return (
    <div className="workspace-page">
      <header className="ws-header workspace-heading">
        <h1>任务管理</h1>
        <Link className="ws-button" to="/activity/new">＋ 新建活动</Link>
      </header>
      <section className="ws-panel" aria-label="任务列表">
        <div className="workspace-search ws-form">
          <input type="search" aria-label="搜索任务标题" placeholder="搜索任务标题" value={query}
            onChange={(event) => setParams(event.target.value ? { q: event.target.value } : {}, { replace: true })} />
        </div>
        <DataState loading={loading} error={error} onRetry={reload} loadingText="正在读取任务…"
          empty={!loading && !error && results.length === 0}
          emptyText={query.trim() ? '没有找到匹配的任务' : '暂无任务'} />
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
    </div>
  );
}

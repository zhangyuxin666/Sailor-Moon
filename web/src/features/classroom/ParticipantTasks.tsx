import { useState } from 'react';
import DataState from '../../components/DataState';
import { api, useApi } from '../../lib/api';
import { formatDate } from '../../lib/utils';
import type { ActivityTask, DashboardData } from '../../types';

type Filter = 'all' | 'pending' | 'done';

/** Own-task controls never expose the manager-only activity detail route. */
export default function ParticipantTasks() {
  const { data, loading, error: loadError, reload } = useApi(() => api<DashboardData>('/portal/dashboard'));
<<<<<<< Updated upstream
  const [filter, setFilter] = useState<Filter>('all');
  const [saving, setSaving] = useState<string | null>(null);
  const [error, setError] = useState<{ id: string; message: string } | null>(null);
  const visible = (data?.activity_tasks ?? []).filter((task) => filter === 'all' || task.status === filter);
=======
  const [params, setParams] = useSearchParams();
  const selectedId = params.get('activity') ?? '';
  const taskId = params.get('task');
  const assignedActivities = [...new Map((data?.activity_tasks ?? []).filter(t => t.activity_id)
    .map(t => [t.activity_id!, t.activity_title || '活动任务'])).entries()];
  const [filter, setFilter] = useState<Filter>('all');
  const [saving, setSaving] = useState<string | null>(null);
  const [error, setError] = useState<{ id: string; message: string } | null>(null);
  const visible = (data?.activity_tasks ?? []).filter((task) =>
    (!selectedId || task.activity_id === selectedId) && (filter === 'all' || task.status === filter))
    .sort((a, b) => Number(b.id === taskId) - Number(a.id === taskId));
>>>>>>> Stashed changes

  async function toggle(task: ActivityTask) {
    if (saving) return;
    setSaving(task.id);
    setError(null);
    try {
      await api('/tasks/' + encodeURIComponent(task.id), {
        method: 'PATCH',
        body: JSON.stringify({ status: task.status === 'done' ? 'pending' : 'done' }),
      });
      reload();
    } catch (cause) {
      setError({ id: task.id, message: cause instanceof Error ? cause.message : '更新失败，请重试' });
    } finally {
      setSaving(null);
    }
  }

  return (
    <div className="workspace-page">
      <header className="ws-header workspace-heading"><h1>我的活动任务</h1></header>
      <section className="ws-panel">
<<<<<<< Updated upstream
        <div className="ws-panel-title">
          <p>查看分配给你的任务并更新完成状态。</p>
          <select className="ws-select" aria-label="筛选活动任务状态"
=======
        <div className="ws-panel-title" style={{ flexWrap: 'wrap' }}>
          <p>查看分配给你的活动分工并更新完成状态。</p>
          <select className="ws-select" aria-label="筛选所属活动" value={selectedId} style={{ maxWidth: '100%' }}
            onChange={e => { const next = new URLSearchParams(params); next.delete('task'); if (e.target.value) next.set('activity', e.target.value); else next.delete('activity'); setParams(next); }}>
            <option value="">全部所属活动</option>
            {selectedId && !assignedActivities.some(([id]) => id === selectedId) &&
              <option value={selectedId}>{loading ? '正在加载活动…' : '该活动暂无任务'}</option>}
            {assignedActivities.map(([id, title]) => <option key={id} value={id}>{title}</option>)}
          </select>
          <select className="ws-select" aria-label="筛选活动分工状态"
>>>>>>> Stashed changes
            value={filter} onChange={(event) => setFilter(event.target.value as Filter)}>
            <option value="all">全部</option>
            <option value="pending">未完成</option>
            <option value="done">已完成</option>
          </select>
        </div>
        <DataState loading={loading} error={loadError} onRetry={reload} loadingText="正在加载活动任务…"
          empty={!loading && !loadError && !visible.length} emptyText="暂无符合条件的活动任务" />
        <div className="ws-list">
          {visible.map((task) => (
            <div className="ws-list-item" aria-current={task.id === taskId ? 'true' : undefined} key={task.id}>
              <span className={'ws-tag ' + (task.status === 'done' ? 'green' : 'amber')}>
                {task.status === 'done' ? '已完成' : '待完成'}
              </span>
              <span style={{ flex: 1 }}>
                <strong>{task.title}</strong>
                <small>{task.activity_title || '活动任务'}{task.activity_status === 'cancelled' ? ' · 活动已取消' : ''}</small>
                {task.description && <small>{task.description}</small>}
                <small>优先级：{({ low: '低', normal: '普通', high: '高', urgent: '紧急' } as Record<string, string>)[task.priority ?? 'normal']} · {task.deadline ? formatDate(task.deadline) : '无截止时间'}</small>
                {error?.id === task.id && <small role="alert">{error.message}</small>}
              </span>
              <button type="button" className="ws-button light" disabled={saving !== null || task.activity_status === 'cancelled'}
                aria-label={(task.status === 'done' ? '标记未完成：' : '标记完成：') + task.title}
                onClick={() => toggle(task)}>
                {saving === task.id ? '正在保存…' : task.status === 'done' ? '标记未完成' : '标记完成'}
              </button>
            </div>
          ))}
        </div>
      </section>
    </div>
  );
}

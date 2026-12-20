import { activityStatusLabel } from '../../lib/activity-view';
import { useEffect, useRef, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { api, useApi } from '../../lib/api';
import { useAuth } from '../../lib/auth';
import { useActivityBehavior } from '../../lib/activity-behavior';
import { formatDate } from '../../lib/utils';
import DataState from '../../components/DataState';
import ActivityReactions from './ActivityReactions';
import ActivityEnrollment from './ActivityEnrollment';
import '../../styles/discover.css';

interface DiscoveryActivity {
  id: string; title: string; status: string; status_label?: string; category: string;
  description?: string | null; event_time?: string | null; location?: string | null;
}
const categories: Record<string, string> = { technology: '技术', sports: '运动', culture: '文艺', general: '综合' };

function ActivityPreview({ id, onClose }: { id: string; onClose: () => void }) {
  const dialog = useRef<HTMLDialogElement>(null);
  const { data, loading, error, reload } = useApi(() => api<DiscoveryActivity>(`/discovery/activities/${encodeURIComponent(id)}`), [id]);
  // 只有成功打开授权详情才采集兴趣行为，任务和签到操作不进入此采集链路。
  useActivityBehavior(data?.id);
  useEffect(() => { if (!dialog.current?.open) dialog.current?.showModal(); }, []);
  return <dialog ref={dialog} className="account-dialog scroll-dialog discovery-dialog" aria-labelledby="discovery-dialog-title" onClose={onClose}>
    <header className="dialog-header"><strong id="discovery-dialog-title">活动介绍</strong><button type="button" className="dialog-close" aria-label="关闭活动介绍" onClick={() => dialog.current?.close()}>×</button></header>
    <div className="dialog-body">
      <DataState loading={loading} error={error} onRetry={reload} />
      {data && <><div className="discover-tags"><span className="ws-tag green">{categories[data.category] ?? data.category}</span><span className="ws-tag">{activityStatusLabel(data)}</span></div>
        <h2>{data.title}</h2><p>时间：{data.event_time ? formatDate(data.event_time) : '待负责人确认'}</p>
        {data.location && <p>地点：{data.location}</p>}
        <p className="discover-description">{data.description?.trim() || '负责人尚未补充活动介绍。'}</p>
        {!data.location && <p>地点及参与安排请查看活动说明或联系负责人确认。</p>}
        <ActivityReactions key={data.id} activityId={data.id} interest />
      </>}
    </div>
  </dialog>;
}

function ActivityJoin({ id, onClose }: { id: string; onClose: () => void }) {
  const dialog = useRef<HTMLDialogElement>(null);
  const { data, loading, error, reload } = useApi(() => api<DiscoveryActivity>(`/discovery/activities/${encodeURIComponent(id)}`), [id]);
  useEffect(() => { if (!dialog.current?.open) dialog.current?.showModal(); }, []);
  return <dialog ref={dialog} className="account-dialog scroll-dialog discovery-dialog" aria-labelledby="enrollment-dialog-title" onClose={onClose}>
    <header className="dialog-header"><strong id="enrollment-dialog-title">参与活动</strong><button type="button" className="dialog-close" aria-label="关闭活动报名" onClick={() => dialog.current?.close()}>×</button></header>
    <div className="dialog-body">
      <DataState loading={loading} error={error} onRetry={reload} />
      {data && <><h2>{data.title}</h2>
        <p>时间：{data.event_time ? formatDate(data.event_time) : '待负责人确认'}</p>
        {data.location && <p>地点：{data.location}</p>}
        <ActivityEnrollment key={data.id} activityId={data.id} activityStatus={data.status} startEditing />
      </>}
    </div>
  </dialog>;
}

export default function Discover() {
  const { account } = useAuth();
  const activities = useApi(() => api<{ activities: DiscoveryActivity[] }>('/discovery/activities'), [account?.id]);
  const recommendations = useApi(() => api<{
    recommendations: { id: string; title: string }[]; recommendation_preview: boolean;
    features: { category: string; score: number }[];
  }>('/behavior/overview'), [account?.id]);
  const [params, setParams] = useSearchParams();
  const selectedId = params.get('activity');
  const [query, setQuery] = useState('');
  const [category, setCategory] = useState('');
  const [status, setStatus] = useState('ready');
  // 单一名称时让筛选项与卡片一致。跨组织名称不同时使用默认中文，仍按原始状态码筛选。
  function filterLabel(code: string) {
    const names = new Set((activities.data?.activities ?? []).filter(a => a.status === code).map(activityStatusLabel));
    return names.size === 1 ? [...names][0] : activityStatusLabel({ status: code });
  }
  const visible = (activities.data?.activities ?? []).filter(a => (!category || a.category === category)
    && (!status || a.status === status) && `${a.title} ${a.description ?? ''}`.toLocaleLowerCase().includes(query.trim().toLocaleLowerCase()));
  const hasInterests = recommendations.data?.features.some(f => f.score > 0);
  const preview = recommendations.data?.recommendation_preview || !hasInterests;
  function open(id: string, join = false) { const next = new URLSearchParams(params); next.set('activity', id); if (join) next.set('action', 'join'); else next.delete('action'); setParams(next); }
  function close() { const next = new URLSearchParams(params); next.delete('activity'); next.delete('action'); setParams(next, { replace: true }); }

  return <div className="workspace-page discover-page">
    <header className="ws-header"><div><p className="ws-kicker">EXPLORE</p><h1>发现活动</h1><p>发现值得参与的活动，收藏喜欢的内容，找到自己的兴趣。</p></div></header>
    <section className="ws-panel" aria-label="活动推荐">
      <div className="ws-panel-title"><div><h2>为你推荐</h2><p>{preview ? '先看看近期可参与活动，浏览和标记兴趣后会逐步形成偏好。' : '根据你的兴趣挑选的今日活动。'}</p></div>
        <button type="button" className="ws-button light" disabled={recommendations.loading} onClick={recommendations.reload}>刷新推荐</button></div>
      <DataState loading={recommendations.loading} error={recommendations.error} onRetry={recommendations.reload}
        empty={!recommendations.loading && !recommendations.error && !recommendations.data?.recommendations.length} emptyText="暂时没有可推荐的活动，可以先浏览下方活动。" />
      <div className="discover-recommendations">{recommendations.data?.recommendations.map(item => <article className="discover-card" key={item.id}>
        <span className="ws-tag green">{preview ? '近期活动' : '今日推荐'}</span><strong>{item.title}</strong>
        <div className="ws-actions"><button type="button" className="ws-button" aria-label={`参与活动：${item.title}`} onClick={() => open(item.id, true)}>参与活动</button>
          <button type="button" className="ws-button light" aria-label={`查看推荐活动：${item.title}`} onClick={() => open(item.id)}>查看详情</button></div>
      </article>)}</div>
    </section>
    <section className="ws-panel" aria-label="可浏览活动">
      <div className="ws-panel-title"><div><h2>可参与活动</h2><p>这里只展示你有权限查看的活动。</p></div>
        <button type="button" className="ws-button light" disabled={activities.loading} onClick={activities.reload}>刷新活动</button></div>
      <div className="discover-filters"><label>搜索活动<input type="search" value={query} onChange={e => setQuery(e.target.value)} placeholder="输入活动名称或关键词" /></label>
        <label>活动类别<select className="ws-select" value={category} onChange={e => setCategory(e.target.value)}><option value="">全部类别</option>{Object.entries(categories).map(([value, label]) => <option key={value} value={value}>{label}</option>)}</select></label>
        <label>活动状态<select className="ws-select" value={status} onChange={e => setStatus(e.target.value)}><option value="ready">{filterLabel('ready')}</option><option value="">全部</option><option value="finished">{filterLabel('finished')}</option></select></label></div>
      <DataState loading={activities.loading} error={activities.error} onRetry={activities.reload}
        empty={!activities.loading && !activities.error && !visible.length} emptyText="暂无符合条件的活动，试试其他筛选条件。" />
      <div className="discover-activities">{visible.map(a => <article className="discover-card" key={a.id}>
        <div className="discover-tags"><span className="ws-tag green">{categories[a.category] ?? a.category}</span><span className="ws-tag">{activityStatusLabel(a)}</span></div>
        <h3>{a.title}</h3><p>{a.event_time ? formatDate(a.event_time) : '时间待确认'}</p><p className="discover-excerpt">{a.description || '点击查看活动介绍。'}</p>
        <div className="ws-actions">{a.status === 'ready' && <button type="button" className="ws-button" aria-label={`参与活动：${a.title}`} onClick={() => open(a.id, true)}>参与活动</button>}
          <button type="button" className="ws-button light" aria-label={`查看活动：${a.title}`} onClick={() => open(a.id)}>查看详情</button></div>
      </article>)}</div>
    </section>
    {selectedId && (params.get('action') === 'join'
      ? <ActivityJoin key={`join-${selectedId}`} id={selectedId} onClose={close} />
      : <ActivityPreview key={`detail-${selectedId}`} id={selectedId} onClose={close} />)}
  </div>;
}

import { useCallback, useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { api } from '../../lib/api';
import { useAuth } from '../../lib/auth';
import { formatDate } from '../../lib/utils';
import DataState from '../../components/DataState';
import type { DashboardData } from '../../types';
import type { ParticipationActivity } from '../../types/participation';
import '../../styles/analytics.css';
import '../../styles/participant-dashboard.css';


// 后台刷新保留快照；失败单独提示，避免把请求失败误显示成零数据。
function usePersonalFeed<T>(path: string, accountId?: string) {
  const [data, setData] = useState<T | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [updated, setUpdated] = useState<Date | null>(null);
  const controller = useRef<AbortController | null>(null);
  const reload = useCallback(async () => {
    controller.current?.abort();
    const request = new AbortController(); controller.current = request;
    setLoading(true);
    try {
      const next = await api<T>(path, { signal: request.signal });
      if (!request.signal.aborted) { setData(next); setError(null); setUpdated(new Date()); }
    } catch (e) { if (!request.signal.aborted) setError(e instanceof Error ? e.message : '刷新失败'); }
    finally { if (!request.signal.aborted) setLoading(false); }
  }, [path, accountId]);
  useEffect(() => {
    setData(null); setUpdated(null); setError(null); void reload();
    const refreshVisible = () => { if (document.visibilityState === 'visible') void reload(); };
    const timer = window.setInterval(refreshVisible, 30_000);
    document.addEventListener('visibilitychange', refreshVisible);
    return () => { controller.current?.abort(); window.clearInterval(timer); document.removeEventListener('visibilitychange', refreshVisible); };
  }, [reload]);
  return { data, loading, error, updated, reload };
}

function Bar({ label, value, max }: { label: string; value: number; max: number }) {
  return <div className="personal-bar"><div><span>{label}</span><strong>{value}</strong></div>
    <div className="personal-track"><i style={{ width: `${Math.max(0, value) / Math.max(1, max) * 100}%` }} /></div></div>;
}

export default function PersonalDashboard() {
  const { account } = useAuth();
  const dashboard = usePersonalFeed<DashboardData>('/portal/dashboard', account?.id);
  const participation = usePersonalFeed<{ activities: ParticipationActivity[] }>('/participation/activities', account?.id);
  const todos = dashboard.data?.todos ?? [];
  const tasks = (dashboard.data?.activity_tasks ?? []).filter(t => t.activity_status !== 'cancelled' && String(t.status) !== 'cancelled');
  const work = [
    ...todos.map(t => ({ id: `todo-${t.id}`, title: t.title, deadline: t.deadline, done: t.my_status === 'done', to: '/my-tasks?tab=assignments', kind: '作业' })),
    ...tasks.map(t => ({ id: `task-${t.id}`, title: t.title, deadline: t.deadline, done: t.status === 'done', to: '/my-tasks?tab=activities', kind: '活动分工' })),
  ];
  const done = work.filter(t => t.done).length;
  const pending = work.filter(t => !t.done);
  const now = Date.now();
  const overdue = pending.filter(t => t.deadline && new Date(t.deadline).getTime() < now).length;
  const rate = work.length ? Math.round(done / work.length * 100) : 0;
  const deadlines = pending.filter(t => t.deadline && Number.isFinite(new Date(t.deadline).getTime()))
    .sort((a, b) => new Date(a.deadline!).getTime() - new Date(b.deadline!).getTime());
  const noDeadline = pending.filter(t => !t.deadline || !Number.isFinite(new Date(t.deadline).getTime()));
  const days = Array.from({ length: 7 }, (_, i) => {
    const date = new Date(); date.setHours(0, 0, 0, 0); date.setDate(date.getDate() + i);
    return { label: i === 0 ? '今天' : `${date.getMonth() + 1}/${date.getDate()}`, value: pending.filter(t => t.deadline && new Date(t.deadline).toDateString() === date.toDateString()).length };
  });
  const activities = (participation.data?.activities ?? []).filter(a => a.status !== 'cancelled');
  const checked = activities.filter(a => a.checked_in).length;
  const feedback = activities.filter(a => a.feedback_submitted).length;
  const actionable = activities.filter(a => (a.attendance_open && !a.checked_in) || (a.feedback_open && a.checked_in && !a.feedback_submitted));
  const refreshing = dashboard.loading || participation.loading;
  const refresh = () => { void dashboard.reload(); void participation.reload(); };

  return <div className="analytics-page personal-dashboard">
    <header className="ws-header analytics-header"><div><p className="ws-kicker">MY JOURNAL · DATA CENTER</p><h1>我的数据大屏</h1>
      <p>{account?.display_name}，看看自己的任务进度与活动收获。</p></div>
      <div className="personal-actions"><span>每 30 秒自动刷新</span><button className="ws-button light" disabled={refreshing} onClick={refresh}>{refreshing ? '刷新中…' : '刷新数据'}</button></div></header>
    <DataState loading={dashboard.loading && !dashboard.data} error={dashboard.error} onRetry={dashboard.reload} />
    {dashboard.data && <>
      <section className="analytics-metrics" aria-label="个人任务指标">{[
        ['我的任务', work.length, '作业与有效活动分工'], ['已完成', done, '已提交作业与完成任务'], ['待完成', pending.length, '包含已逾期事项'],
        ['完成率', `${rate}%`, work.length ? `${done} / ${work.length} 项` : '暂无任务'], ['已逾期', overdue, '尚未完成且已过截止时间'],
      ].map(([label, value, hint], i) => <article className={`metric-${i + 1}`} key={label}><span>{label}</span><strong>{value}</strong><small>{hint}</small></article>)}</section>
      <div className="personal-grid">
        <section className="analytics-panel"><div className="personal-title"><h2>完成进度</h2><Link to="/my-tasks?tab=assignments">查看作业 ›</Link></div>
          <div className="personal-completion"><div className="personal-ring" role="img" aria-label={`任务完成率 ${rate}%`} style={{ background: `conic-gradient(#6d9950 ${rate}%, #e6dabc 0)` }}><div><strong>{rate}%</strong><span>{work.length ? '总完成率' : '暂无任务'}</span></div></div>
            <div className="personal-bars"><Bar label="作业已完成" value={todos.filter(t => t.my_status === 'done').length} max={todos.length} /><Bar label="活动分工已完成" value={tasks.filter(t => t.status === 'done').length} max={tasks.length} /><p>作业 {todos.length} 项 · 活动分工 {tasks.length} 项</p></div></div>
        </section>
        <section className="analytics-panel"><div className="personal-title"><h2>未来七天截止分布</h2><span>仅统计待完成事项</span></div>
          <div className="personal-week" aria-label="未来七天待办数量">{days.map(day => <div key={day.label}><strong>{day.value}</strong><div className="personal-column"><i style={{ height: `${day.value / Math.max(1, ...days.map(d => d.value)) * 100}%` }} /></div><span>{day.label}</span></div>)}</div>
          <p>按截止日期统计；已逾期的往日事项见下方清单。</p>
        </section>
        <section className="analytics-panel"><div className="personal-title"><h2>接下来要完成</h2><Link to="/my-tasks?tab=activities">活动分工 ›</Link></div>
          {!pending.length ? <p className="personal-empty">暂无待完成事项，继续保持。</p> : <>
            {[...deadlines, ...noDeadline].slice(0, 5).map(item => <Link className="personal-item" key={item.id} to={item.to}><span><strong>{item.title}</strong><small>{item.kind} · {item.deadline && Number.isFinite(new Date(item.deadline).getTime()) ? formatDate(item.deadline) : '未设置截止时间'}</small></span><span className={`ws-tag ${item.deadline && new Date(item.deadline).getTime() < now ? 'amber' : 'green'}`}>{item.deadline && new Date(item.deadline).getTime() < now ? '已逾期' : '待完成'}</span></Link>)}
          </>}
        </section>
        <section className="analytics-panel"><div className="personal-title"><h2>我的参与</h2><Link to="/participation">签到与反馈 ›</Link></div>
          <DataState loading={participation.loading && !participation.data} error={participation.error} onRetry={participation.reload} />
          {participation.data && <><div className="personal-participation"><div><strong>{activities.length}</strong><span>可参与活动</span></div><div><strong>{checked}</strong><span>已签到</span></div><div><strong>{feedback}</strong><span>已反馈</span></div></div>
            {actionable.length ? actionable.slice(0, 3).map(a => <Link className="personal-item" key={a.id} to={`/participation?activity=${encodeURIComponent(a.id)}`}><strong>{a.title}</strong><span className="ws-tag amber">{a.attendance_open && !a.checked_in ? '待签到' : '待反馈'}</span></Link>) : <p className="personal-empty">目前没有待签到或待反馈的活动。</p>}
          </>}
        </section>
      </div>
    </>}
    {dashboard.updated && <p className="analytics-updated">仅展示本人任务与可参与活动 · 任务最近刷新 {dashboard.updated.toLocaleTimeString('zh-CN')}</p>}
  </div>;
}

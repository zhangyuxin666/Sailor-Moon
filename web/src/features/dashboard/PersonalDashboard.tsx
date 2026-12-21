import { useVisibleFeed } from '../../lib/useVisibleFeed';
import Notifications from './Notifications';
import { Link, useLocation } from 'react-router-dom';
import { useAuth } from '../../lib/auth';
import { formatDate } from '../../lib/utils';
import JoinClass from '../classroom/JoinClass';
import DataState from '../../components/DataState';
import type { DashboardData } from '../../types';
import type { ParticipationActivity } from '../../types/participation';
import '../../styles/analytics.css';
import '../../styles/participant-dashboard.css';


function Bar({ label, value, max }: { label: string; value: number; max: number }) {
  return <div className="personal-bar"><div><span>{label}</span><strong>{value}</strong></div>
    <div className="personal-track"><i style={{ width: `${Math.max(0, value) / Math.max(1, max) * 100}%` }} /></div></div>;
}

export default function PersonalDashboard() {
  const { hash } = useLocation();
  const { account } = useAuth();
  const dashboard = useVisibleFeed<DashboardData>('/portal/dashboard', account?.id);
  const participation = useVisibleFeed<{ activities: ParticipationActivity[] }>('/participation/activities', account?.id);
  const todos = dashboard.data?.todos ?? [];
  const tasks = (dashboard.data?.activity_tasks ?? []).filter(t => t.activity_status !== 'cancelled' && String(t.status) !== 'cancelled');
  const work = [
    ...todos.map(t => ({ id: `todo-${t.id}`, title: t.title, deadline: t.deadline, done: t.my_status === 'done', to: '/my-tasks?tab=assignments&todo=' + encodeURIComponent(t.id), kind: '作业' })),
    ...tasks.map(t => ({ id: `task-${t.id}`, title: t.title, deadline: t.deadline, done: t.status === 'done', to: '/my-tasks?tab=activities' + (t.activity_id ? '&activity=' + encodeURIComponent(t.activity_id) : '') + '&task=' + encodeURIComponent(t.id), kind: '活动分工' })),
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
  const actionable = activities.filter(a => (a.status === 'ready' && a.attendance_open && !a.checked_in)
    || (['ready', 'finished'].includes(a.status) && a.feedback_open && a.checked_in && !a.feedback_submitted));
  const refreshing = dashboard.loading || participation.loading;
  const refresh = () => { void dashboard.reload(); void participation.reload(); };

  const classes = dashboard.data?.classes ?? [];
  const joining = !classes.length || hash.startsWith('#join=');
  const join = dashboard.data && <JoinClass key={hash} classes={classes} refresh={refresh} />;
  return <div className="journal-home personal-dashboard">
    <header className="journal-card journal-head">
      <div><h1>你好，{account?.display_name}</h1>
        {dashboard.data && <p>待完成 {pending.length} 项 · 已逾期 {overdue} 项</p>}
      </div>
      <button className="ws-button light" disabled={refreshing} onClick={refresh}>{refreshing ? '刷新中…' : '刷新'}</button>
    </header>
    <DataState loading={dashboard.loading && !dashboard.data} error={dashboard.error} onRetry={dashboard.reload} />
    {joining && join}
    <div className="journal-columns">
      <section className="journal-card">
        <div className="personal-title"><h2>我的待办</h2><Link to="/my-tasks">全部任务 ›</Link></div>
        {dashboard.data && !pending.length && <p>暂无待完成的任务。</p>}
        {[...deadlines, ...noDeadline].slice(0, 5).map(item => {
          const late = item.deadline && new Date(item.deadline).getTime() < now;
          return <Link className="personal-item" key={item.id} to={item.to}>
            <span><strong>{item.title}</strong><small>{item.kind} · {late && '已逾期 · '}
              {item.deadline && Number.isFinite(new Date(item.deadline).getTime()) ? formatDate(item.deadline) + ' 截止' : '无截止时间'}</small></span>
            <span className={'ws-tag ' + (late ? 'amber' : 'green')}>{item.kind === '作业' ? '去提交' : '查看任务'} ›</span>
          </Link>;
        })}
      </section>
      <section className="journal-card">
        <div className="personal-title"><h2>签到与反馈</h2><Link to="/participation">全部 ›</Link></div>
        <DataState loading={participation.loading && !participation.data} error={participation.error} onRetry={participation.reload} />
        {participation.data && !actionable.length && <p>暂无待签到或待反馈的活动。</p>}
        {actionable.slice(0, 3).map(a => <Link className="personal-item" key={a.id} to={'/participation?activity=' + encodeURIComponent(a.id)}>
          <strong>{a.title}</strong><span className="ws-tag amber">{a.checked_in ? '去反馈' : '去签到'} ›</span>
        </Link>)}
        <Link className="journal-discover" to="/discover">发现活动 ›</Link>
      </section>
      <Notifications preview />
      {!joining && join}
    </div>
    {dashboard.data && <details className="journal-card">
      <summary>任务与活动统计 · 已完成 {done} / {work.length} 项</summary>
      {participation.data && <p>可参与活动 {activities.length} 项 · 已签到 {checked} 项 · 已反馈 {feedback} 项</p>}
      <div className="personal-grid">
        <section className="analytics-panel"><div className="personal-title"><h2>完成进度</h2><Link to="/my-tasks?tab=assignments">查看作业 ›</Link></div>
          <div className="personal-completion"><div className="personal-ring" role="img" aria-label={`任务完成率 ${rate}%`} style={{ background: `conic-gradient(#6d9950 ${rate}%, #e6dabc 0)` }}><div><strong>{rate}%</strong><span>{work.length ? '总完成率' : '暂无任务'}</span></div></div>
            <div className="personal-bars"><Bar label="作业已完成" value={todos.filter(t => t.my_status === 'done').length} max={todos.length} /><Bar label="活动分工已完成" value={tasks.filter(t => t.status === 'done').length} max={tasks.length} /><p>作业 {todos.length} 项 · 活动分工 {tasks.length} 项</p></div></div>
        </section>
        <section className="analytics-panel"><div className="personal-title"><h2>未来七天截止分布</h2><span>仅统计待完成事项</span></div>
          <div className="personal-week" aria-label="未来七天待办数量">{days.map(day => <div key={day.label}><strong>{day.value}</strong><div className="personal-column"><i style={{ height: `${day.value / Math.max(1, ...days.map(d => d.value)) * 100}%` }} /></div><span>{day.label}</span></div>)}</div>
          <p>按截止日期统计，已逾期事项见我的待办。</p>
        </section>
      </div>
    </details>}
  </div>;
}

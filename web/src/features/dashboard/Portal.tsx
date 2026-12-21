<<<<<<< Updated upstream
import { api, useApi } from '../../lib/api';
import { useAuth } from '../../lib/auth';
import DataState from '../../components/DataState';
import type { DashboardData } from '../../types';

export default function Portal() {
  const { account } = useAuth();
  const { data: interests, loading: interestsLoading, error: interestsError, reload: reloadInterests } = useApi<{
    features: { category: string; score: number }[];
    recommendations: { id: string; title: string; score: number }[];
    recommendation_preview: boolean;
    feature_source?: 'flink_7d' | 'application';
  }>(() => api('/behavior/overview'), [account?.id]);
  const { data: dashboard, loading, error, reload } = useApi<DashboardData>(
    () => api<DashboardData>('/portal/dashboard'), []);
  const todos = dashboard?.todos ?? [];
  const activityTasks = dashboard?.activity_tasks ?? [];
  const total = todos.length + activityTasks.length;
  const done = todos.filter((todo) => todo.my_status === 'done').length + activityTasks.filter((task) => task.status === 'done').length;
  const overdue = todos.filter((todo) => new Date(todo.deadline).getTime() < Date.now()
    && todo.my_status !== 'done').length;
  const metrics = [
    { label: '我的任务数', value: total }, { label: '活动任务数', value: activityTasks.length },
    { label: '完成进度', value: `${done}/${total}` }, { label: '逾期作业数', value: overdue },
  ];

  return (
    <div className="portal-screen">
      <header className="ws-header"><div>
        <p className="ws-kicker">DASHBOARD</p><h1>总览</h1>
        <p>班级作业、待办和活动进度一目了然。</p>
      </div></header>
      <DataState loading={loading} error={error} onRetry={reload} loadingText="总览加载中…" />
      {!loading && !error && dashboard && <>
        <section className="ws-metrics">
          {metrics.map((metric) => <article key={metric.label} className="ws-metric">
            <span>{metric.label}</span><strong>{metric.value}</strong>
          </article>)}
        </section>
      </>}
      <section className="ws-panel">
        <div className="ws-panel-title">
          <h2>活动兴趣与推荐</h2>
          <button className="ws-button light" type="button" disabled={interestsLoading} onClick={reloadInterests}>刷新</button>
        </div>
        <DataState loading={interestsLoading} error={interestsError} onRetry={reloadInterests} />
        {interests?.feature_source === 'flink_7d' && <p>兴趣分统计近 7 天已结算窗口。</p>}
        {interests && <p>{interests.features.map(({ category, score }) =>
          `${({ technology: '技术', sports: '运动', culture: '文艺', general: '综合' } as Record<string, string>)[category] ?? category} ${score} 分`
        ).join(' · ') || '浏览、点赞或收藏活动后，这里会显示兴趣分。'}</p>}
        {interests?.recommendations.length ? <><h3>{interests.recommendation_preview ? '活动推荐预览' : '今日推荐'}</h3><ul>{interests.recommendations.map(item =>
          <li key={item.id}>{item.title}</li>
        )}</ul></> : interests && <p>当前没有你可查看的已就绪活动。</p>}
      </section>
    </div>
  );
=======
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { useAuth } from '../../lib/auth';
import { useVisibleFeed } from '../../lib/useVisibleFeed';
import { formatDate } from '../../lib/utils';
import type { DashboardData, DraftListResponse, ActivityListResponse } from '../../types';
import DataState from '../../components/DataState';
import PersonalDashboard from './PersonalDashboard';
import Notifications from './Notifications';
import './journal.css';

export default function Portal() {
  const { account } = useAuth();
  return account?.role === 'manager' ? <ManagerHome /> : <PersonalDashboard />;
}

function ManagerHome() {
  const { account, logout } = useAuth();
  const { hash } = useLocation();
  const navigate = useNavigate();
  const dashboard = useVisibleFeed<DashboardData>('/portal/dashboard', account?.id);
  const drafts = useVisibleFeed<DraftListResponse>('/agent/drafts/activities', account?.id);
  const recent = useVisibleFeed<ActivityListResponse>('/portal/activities', account?.id);
  const pending = (dashboard.data?.todos ?? []).filter(t => (t.total_count ?? 0) > (t.done_count ?? 0));
  const empty = dashboard.data?.classes?.length === 0;
  return <div className="journal-home">
    <header className="journal-card journal-head">
      <h1>管理首页</h1>
      <div className="journal-actions">
        <Link className="ws-button" to="/activity/new">发布活动</Link>
        <Link className="ws-button" to="/assignments?new=1">布置作业</Link>
        <Link className="ws-button light" to="/members?new=1">创建班级</Link>
      </div>
    </header>
    {/^#join=[a-f0-9]{12}$/i.test(hash) && <section className="journal-card">
      <h2>班级邀请</h2>
      <p>当前登录的是管理者账号，请切换到参与者账号加入班级。</p>
      <button className="ws-button" onClick={async () => {
        await logout();
        navigate('/login?role=participant' + hash, { replace: true });
      }}>退出并切换账号</button>
    </section>}
    {empty && <div className="journal-card">先<Link to="/members?new=1">创建班级</Link>，再邀请学生加入，就可以布置作业和发布活动了。</div>}
    <div className="journal-columns">
      <section className="journal-card">
        <div className="personal-title"><h2>待交作业</h2><Link to="/assignments">全部作业 ›</Link></div>
        <DataState loading={!dashboard.data && dashboard.loading} error={dashboard.error} onRetry={dashboard.reload} />
        {dashboard.data && !pending.length && <p>目前没有待交作业。</p>}
        {pending.slice(0, 5).map(t => <Link key={t.id} className="personal-item" to={'/assignments?todo=' + encodeURIComponent(t.id)}>
          <span><strong>{t.title}</strong><small>{t.class_name} · {formatDate(t.deadline)} 截止</small></span>
          <span className="ws-tag amber">{(t.total_count ?? 0) - (t.done_count ?? 0)} 人未交</span>
        </Link>)}
      </section>
      <section className="journal-card">
        <div className="personal-title"><h2>活动草稿</h2><Link to="/activity?status=编辑中">全部草稿 ›</Link></div>
        <DataState loading={!drafts.data && drafts.loading} error={drafts.error} onRetry={drafts.reload} />
        {drafts.data && !drafts.data.drafts.length && <p>暂无草稿。</p>}
        {drafts.data?.drafts.slice(0, 3).map(d => <Link key={d.id} className="personal-item" to={'/activity/new?draft=' + encodeURIComponent(d.id)}>
          <strong>{d.title}</strong><span className="ws-tag">继续编辑 ›</span>
        </Link>)}
      </section>
      <section className="journal-card">
        <div className="personal-title"><h2>最近活动</h2><Link to="/activity">活动管理 ›</Link></div>
        <DataState loading={!recent.data && recent.loading} error={recent.error} onRetry={recent.reload} />
        {recent.data && !recent.data.activities.length && <p>暂无活动。</p>}
        {recent.data?.activities.slice(0, 4).map(a => <Link key={a.id} className="personal-item" to={'/activity/' + encodeURIComponent(a.id)}>
          <strong>{a.title}</strong><small>{formatDate(a.created_at)}</small>
        </Link>)}
      </section>
      <Notifications preview />
    </div>
    <Link className="ws-button light" to="/analytics">查看数据统计 ›</Link>
  </div>;
>>>>>>> Stashed changes
}

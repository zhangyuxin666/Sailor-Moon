import Notifications from './Notifications';
import { Link } from 'react-router-dom';
import { api, useApi } from '../../lib/api';
import { useAuth } from '../../lib/auth';
import DataState from '../../components/DataState';
import ParticipantTasks from '../classroom/ParticipantTasks';
import { formatDate } from '../../lib/utils';
import type { DashboardData } from '../../types';

export default function Portal() {
  const { account } = useAuth();
  const { data: saved, loading: favoritesLoading, error: favoritesError, reload: reloadFavorites } = useApi<{
    favorites: { id: string; title: string }[];
  }>(() => api('/me/favorites'), [account?.id]);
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
      <div className="portal-columns">
        <div className="portal-primary">
          {!loading && !error && dashboard && <>
          <section className="ws-panel">
            <div className="ws-panel-title"><div><h2>最近作业与待办</h2><p>班级作业和提交情况</p></div>
              <Link className="ws-button light" to="/assignments">查看全部</Link></div>
            <div className="ws-list">
              {todos.length === 0 && <div className="ws-empty">暂无作业与待办</div>}
              {todos.slice(0, 6).map((todo) => {
                const finished = todo.my_status === 'done';
                return <Link key={todo.id} to="/assignments" className="ws-list-item">
                  <span className={'ws-tag ' + (finished ? 'green' : 'amber')}>
                    {finished ? '完成' : '待办'}
                  </span><span><strong>{todo.title}</strong><small>{todo.class_name} · {formatDate(todo.deadline)}</small></span><b>›</b>
                </Link>;
              })}
            </div>
          </section>
          <section className="ws-panel">
            <div className="ws-panel-title"><div><h2>我的活动任务</h2><p>只展示分配给你的任务，可直接更新完成状态</p></div>
              <Link className="ws-button light" to="/assignments">查看全部任务</Link></div>
            <ParticipantTasks tasks={activityTasks} onChanged={reload} limit={6} />
          </section>
          </>}
        </div>
        <aside className="portal-secondary" aria-label="通知、收藏与活动推荐">
          <Notifications />
          <section className="ws-panel">
            <div className="ws-panel-title"><h2>我的收藏</h2></div>
            <DataState loading={favoritesLoading} error={favoritesError} onRetry={reloadFavorites}
              empty={!favoritesLoading && !favoritesError && !saved?.favorites.length} emptyText="暂无收藏活动" />
            <div className="ws-list">{saved?.favorites.map(item =>
              <Link className="ws-list-item" key={item.id} to={`/participation?activity=${encodeURIComponent(item.id)}`}>
                <strong>{item.title}</strong>
              </Link>
            )}</div>
          </section>
          <section className="ws-panel">
            <div className="ws-panel-title">
              <h2>活动兴趣与推荐</h2>
              <button className="ws-button light" type="button" disabled={interestsLoading} onClick={reloadInterests}>刷新</button>
            </div>
            <DataState loading={interestsLoading} error={interestsError} onRetry={reloadInterests} />
            {interests?.feature_source === 'flink_7d' && <p>兴趣分统计近 7 天已结算窗口。</p>}
            <p>{interests?.features.map(({ category, score }) =>
              `${({ technology: '技术', sports: '运动', culture: '文艺', general: '综合' } as Record<string, string>)[category] ?? category} ${score} 分`
            ).join(' · ') || '浏览、点赞或收藏活动后，这里会显示兴趣分。'}</p>
            {interests?.recommendations.length ? <><h3>{interests.recommendation_preview ? '活动推荐预览' : '今日推荐'}</h3><ul>{interests.recommendations.map(item =>
              <li key={item.id}>{item.title}</li>
            )}</ul></> : interests && <p>当前没有你可查看的已就绪活动。</p>}
          </section>
        </aside>
      </div>
    </div>
  );
}

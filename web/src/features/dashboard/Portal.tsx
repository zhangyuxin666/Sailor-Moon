// 展示个人工作台、班级待办及相关概况。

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
}

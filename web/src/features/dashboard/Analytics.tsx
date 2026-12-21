// 管理者首页的班级统计。周期只改变趋势图，其他指标按班级累计。

import { activityStatusLabel } from '../../lib/activity-view';
import { useCallback, useEffect, useRef, useState } from 'react';
import DataState from '../../components/DataState';
import { api } from '../../lib/api';
import type { AnalyticsOverview, StatusPoint, TrendPoint } from '../../types/analytics';
import '../../styles/analytics.css';
import '../../styles/analytics-live.css';

const statusNames: Record<string, string> = {
  pending: '待完成', done: '已完成', unassigned: '未分配',
};

function JunimoSticker({ color = 'green', mood = 'happy' }: {
  color?: 'green' | 'blue' | 'yellow' | 'pink' | 'purple';
  mood?: 'happy' | 'calm';
}) {
  return <span className={`junimo-sticker ${color}`} aria-hidden="true">
    <i className="junimo-leaf" /><i className="junimo-body">
      <b className="junimo-eye left" /><b className="junimo-eye right" />
      <b className={`junimo-mouth ${mood}`} />
    </i><i className="junimo-arm left" /><i className="junimo-arm right" />
  </span>;
}

function TrendChart({ points }: { points: TrendPoint[] }) {
  const width = 760; const height = 230; const padding = 30;
  const max = Math.max(1, ...points.flatMap((point) => [point.activities, point.registrations]));
  const line = (key: 'activities' | 'registrations') => points.map((point, index) => {
    const x = padding + index * (width - padding * 2) / Math.max(1, points.length - 1);
    const y = height - padding - point[key] / max * (height - padding * 2);
    return `${x},${y}`;
  }).join(' ');
  const count = Math.min(5, points.length);
  const labels = Array.from({ length: count }, (_, index) =>
    points[Math.round(index * (points.length - 1) / Math.max(1, count - 1))]);
  return <div className="analytics-chart" role="img" aria-label="活动与报名趋势折线图">
    <span className="chart-max">{max}</span><span className="chart-zero">0</span>
    <svg viewBox={`0 0 ${width} ${height}`} preserveAspectRatio="none">
      {[0, .25, .5, .75, 1].map((ratio) => <line key={ratio} x1={padding} x2={width - padding}
        y1={padding + ratio * (height - padding * 2)} y2={padding + ratio * (height - padding * 2)} className="chart-grid" />)}
      <polyline points={line('activities')} className="chart-line activities" />
      <polyline points={line('registrations')} className="chart-line registrations" />
    </svg>
    <div className="chart-axis">{labels.map((point) => <span key={point.date}>{point.date.slice(5)}</span>)}</div>
  </div>;
}

function StatusBars({ data, activity = false }: { data: StatusPoint[]; activity?: boolean }) {
  const max = Math.max(1, ...data.map((item) => item.value));
  return <div className="analytics-bars">
    {data.length === 0 && <div className="analytics-no-data">暂无数据</div>}
    {data.map((item) => <div className="analytics-bar" key={item.status}>
      <div><span>{activity ? activityStatusLabel(item) : statusNames[item.status] ?? '状态未知'}</span><strong>{item.value}</strong></div>
      <i><b style={{ width: `${item.value / max * 100}%` }} /></i>
    </div>)}
  </div>;
}

export default function Analytics({ classEndpoint }: { classEndpoint?: string }) {
  const [days, setDays] = useState(30);
  const [classId, setClassId] = useState('');
  const [snapshot, setSnapshot] = useState<{ query: string; data: AnalyticsOverview } | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [live, setLive] = useState<'connecting' | 'live' | 'offline'>('connecting');
  const query = `days=${days}${!classEndpoint && classId ? `&class_id=${encodeURIComponent(classId)}` : ''}`;

  const data = snapshot?.query === query ? snapshot.data : null;

  // 切换班级时终止旧查询。推送先返回时也要忽略还在途中的旧快照。
  const request = useRef<AbortController | null>(null);
  const load = useCallback(async () => {
    request.current?.abort();
    const controller = new AbortController();
    request.current = controller;
    setLoading(true);
    try {
      const next = await api<AnalyticsOverview>(`${classEndpoint ?? '/analytics/overview'}?${query}`, { signal: controller.signal });
      if (!controller.signal.aborted) { setSnapshot({ query, data: next }); setError(null); }
    } catch (failure) {
      if (!controller.signal.aborted) setError(failure instanceof Error ? failure.message : '加载失败');
    } finally {
      if (!controller.signal.aborted) setLoading(false);
    }
  }, [query, classEndpoint]);

  useEffect(() => {
    let fallback: number | undefined;
    let active = true;
    setLive('connecting');
    setError(null);
    void load();
    if (classEndpoint) {
      // 班级授权独立于管理者订阅，定时刷新时服务端会重新验证权限和班级。
      setLive('offline');
      const timer = window.setInterval(() => { if (!document.hidden) void load(); }, 30_000);
      return () => { request.current?.abort(); window.clearInterval(timer); };
    }
    const source = new EventSource(`/analytics/stream?${query}`, { withCredentials: true });
    source.addEventListener('snapshot', event => {
      if (!active) return;
      try {
        const next = JSON.parse((event as MessageEvent).data) as AnalyticsOverview;
        request.current?.abort();
        setSnapshot({ query, data: next });
        setError(null);
        setLoading(false);
        setLive('live');
        window.clearInterval(fallback);
        fallback = undefined;
      } catch { /* 忽略不是完整 JSON 的推送。 */ }
    });
    source.onerror = () => {
      if (!active) return;
      setLive('offline');
      if (fallback === undefined) fallback = window.setInterval(load, 15_000);
    };
    return () => {
      active = false;
      request.current?.abort();
      source.close();
      window.clearInterval(fallback);
    };
  }, [query, load, classEndpoint]);

  const metrics = data ? [
    ['活动总数', data.summary.activities],
    ['班级成员', data.summary.members],
    ['有效报名', data.summary.registrations],
    ['任务完成率', `${data.summary.task_completion_rate}%`],
    ['签到率', `${data.summary.attendance_rate}%`],
  ] : [];

  return <section className={classEndpoint ? 'home-stats ws-panel' : 'home-stats journal-card'} aria-labelledby="stats-title">
    <header className="stats-head">
      <h2 id="stats-title">{classEndpoint ? '班级统计' : '数据统计'}</h2>
      {!classEndpoint && <select aria-label="统计班级" className="ws-select" value={classId} onChange={e => setClassId(e.target.value)}>
        <option value="">全部班级</option>
        {snapshot?.data.classes.map(item => <option key={item.id} value={item.id}>{item.name}</option>)}
      </select>}
      <button className="ws-button light" type="button" onClick={load} disabled={loading}>刷新统计</button>
      <span className={`analytics-live ${live}`}>{live === 'live' ? '实时更新' : live === 'connecting' ? '连接中…' : '定时更新'}</span>
    </header>
    {classEndpoint && <p>报名、签到和反馈只统计当前班级的成员。</p>}
    <DataState loading={loading && !data} error={error} onRetry={load} loadingText="正在加载统计数据…" />
    {data && !error && <>
      <div className="analytics-metrics">{metrics.map(([label, value], index) => <article key={label}>
        <JunimoSticker color={(['green', 'blue', 'yellow', 'pink', 'purple'] as const)[index]} mood={index % 2 ? 'calm' : 'happy'} />
        <span>{label}</span><strong>{value}</strong>
      </article>)}</div>
      <div className="stats-overview">
        <section>
          <div className="trend-heading">
            <h3>活动与报名趋势</h3>
            <select className="ws-select" aria-label="趋势周期" value={days} onChange={e => setDays(Number(e.target.value))}>
              <option value={7}>近 7 天</option><option value={30}>近 30 天</option><option value={90}>近 90 天</option>
            </select>
          </div>
          <div className="chart-legend"><span className="blue">新建活动</span><span className="green">有效报名</span></div>
          <TrendChart points={data.trend} />
        </section>
        <section>
          <h3>需要关注</h3>
          <dl className="stats-list">{data.alerts.map(alert =>
            <div key={alert.code} className={alert.count ? 'attention' : ''} title={alert.description}>
              <dt>{alert.title}</dt><dd>{alert.count}</dd>
            </div>)}</dl>
        </section>
      </div>
      <div className="stats-breakdown">
        <section><h3>活动状态</h3><StatusBars activity data={data.activity_status} /></section>
        <section><h3>任务状态</h3><StatusBars data={data.task_status} /></section>
        <section><h3>签到与反馈</h3>
          <dl className="stats-list">
            <div><dt>参与人数</dt><dd>{data.participation.participants}</dd></div>
            <div><dt>签到人数</dt><dd>{data.participation.checked_in}</dd></div>
            <div><dt>反馈人数</dt><dd>{data.participation.feedback_count}</dd></div>
            <div><dt>平均评分</dt><dd>{data.participation.feedback_count ? `${data.participation.average_rating} / 5` : '暂无'}</dd></div>
          </dl>
        </section>
      </div>
      <p className="stats-updated">最近更新 {new Date(data.generated_at).toLocaleString('zh-CN')}</p>
    </>}
  </section>;
}

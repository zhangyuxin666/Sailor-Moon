<<<<<<< Updated upstream
=======
import { Link } from 'react-router-dom';
// 查询并订阅站内消息事件。

>>>>>>> Stashed changes
import { useEffect, useState } from 'react';
import { api, useApi } from '../../lib/api';
import DataState from '../../components/DataState';
import { formatDate } from '../../lib/utils';

interface Notice { id: number; content: string; created_at: string }

export default function Notifications({ standalone = false, preview = false }: { standalone?: boolean; preview?: boolean }) {
  const { data, loading, error, reload } = useApi<{ notifications: Notice[] }>(
    () => api<{ notifications: Notice[] }>('/notifications'), []);
  const [live, setLive] = useState<'connecting' | 'live' | 'offline'>('connecting');

  // 站内消息 SSE：收到推送立刻刷新；断开后降级为 30 秒轮询，重连成功自动停掉。
  useEffect(() => {
    let fallback: number | undefined;
    const source = new EventSource('/notifications/stream', { withCredentials: true });

    source.addEventListener('ready', () => {
      setLive('live');
      reload();                                   // 连上先补拉一次，覆盖断线期间错过的消息
      if (fallback !== undefined) { window.clearInterval(fallback); fallback = undefined; }
    });

    source.addEventListener('message', () => {
      setLive('live');
      reload();                                   // 收到 id 后重新取最近消息，正文仍从接口拿
    });

    source.onerror = () => {
      setLive('offline');
      if (fallback === undefined) fallback = window.setInterval(reload, 30_000);
    };

    return () => {
      source.close();
      if (fallback !== undefined) window.clearInterval(fallback);
    };
  }, [reload]);

  const label = live === 'live' ? '实时接收中' : live === 'connecting' ? '连接中…' : '定时更新';

  if (preview) return <section className="journal-card">
    <div className="personal-title"><h2>最新通知</h2><Link to="/my-notifications">全部通知 ›</Link></div>
    <DataState loading={loading && !data} error={error} onRetry={reload} />
    {data && !data.notifications.length && <p>暂无消息。</p>}
    {data?.notifications.slice(0, 3).map(n => <div className="personal-item" key={n.id}>
      <span>{n.content}<small>{formatDate(n.created_at)}</small></span>
    </div>)}
  </section>;

  const panel = <section className="ws-panel wide" aria-label="消息通知">
    <div className="ws-panel-title"><div>{!standalone && <h2>消息通知</h2>}<p>活动改期、取消与任务改派的站内记录。</p></div>
      <div className="notification-actions">
        <span className={`analytics-live ${live}`}>{label}</span>
        <button className="ws-button light" type="button" onClick={reload}>刷新通知</button>
      </div></div>
    <DataState loading={loading} error={error} onRetry={reload} empty={!loading && !error && !data?.notifications.length} emptyText="暂无消息" />
    <div className="ws-list">{data?.notifications.map(n => <div className="ws-list-item" key={n.id}>
      <span><strong>{n.content}</strong><small>{formatDate(n.created_at)}</small></span></div>)}</div>
  </section>;
  return standalone ? <div className="workspace-page">
    <header className="ws-header workspace-heading"><h1>消息通知</h1></header>
    {panel}
  </div> : panel;
}

import { FormEvent, useCallback, useEffect, useState } from 'react';
import DataState from '../../components/DataState';
import { api, type ApiError } from '../../lib/api';
import '../../styles/logs.css';

type Tab = 'operations' | 'errors' | 'logins' | 'audits' | 'behavior';

type Summary = {
  operations: number;
  failed_operations: number;
  active_users: number;
  errors: number;
  server_errors: number;
  logins: number;
  failed_logins: number;
  behavior_events: number;
  audit_records: number;
};

type OperationLog = {
  trace_id: string;
  username: string;
  ip_address: string;
  http_method: string;
  endpoint: string;
  query_text?: string;
  action: string;
  resource_type?: string;
  resource_id?: string;
  status_code: number;
  success: boolean;
  duration_ms: number;
  created_at: string;
};

type ErrorLog = {
  trace_id: string;
  username: string;
  ip_address: string;
  http_method: string;
  endpoint: string;
  status_code: number;
  severity: string;
  error_code: string;
  user_message: string;
  technical_message?: string;
  exception_type?: string;
  stack_trace?: string;
  created_at: string;
};

type LoginLog = {
  trace_id: string;
  username: string;
  ip_address: string;
  user_agent?: string;
  success: boolean;
  failure_reason?: string;
  created_at: string;
};

type AuditLog = {
  id: string;
  trace_id?: string;
  account_id?: string;
  action: string;
  resource_type?: string;
  resource_id?: string;
  detail_json?: string;
  ip_address?: string;
  created_at: string;
};

type BehaviorLog = {
  display_name: string;
  username: string;
  activity_id: string;
  title: string;
  event_type: string;
  category: string;
  duration_ms: number;
  occurred_at: string;
};

type Interest = {
  display_name: string;
  username: string;
  category: string;
  views: number;
  dwell_ms: number;
  share_clicks: number;
  score: number;
};

type LogsOverview = {
  generated_at: string;
  window_days: number;
  query: string;
  summary: Summary;
  operations: OperationLog[];
  errors: ErrorLog[];
  logins: LoginLog[];
  audits: AuditLog[];
  behavior: BehaviorLog[];
  interests: Interest[];
};

const emptyOverview: LogsOverview = {
  generated_at: '',
  window_days: 7,
  query: '',
  summary: {
    operations: 0, failed_operations: 0, active_users: 0, errors: 0,
    server_errors: 0, logins: 0, failed_logins: 0, behavior_events: 0, audit_records: 0,
  },
  operations: [], errors: [], logins: [], audits: [], behavior: [], interests: [],
};

const tabs: Array<{ key: Tab; label: string }> = [
  { key: 'operations', label: '操作日志' },
  { key: 'errors', label: '错误日志' },
  { key: 'logins', label: '登录日志' },
  { key: 'audits', label: '业务审计' },
  { key: 'behavior', label: '行为与兴趣' },
];

const categoryNames: Record<string, string> = {
  technology: '科技与编程', sports: '运动与健康', culture: '文化与艺术', general: '综合活动',
};

const eventNames: Record<string, string> = {
  view: '浏览活动', dwell: '停留阅读', share_clicked: '点击分享',
};

const actionNames: Record<string, string> = {
  'auth.login': '登录', 'auth.logout': '退出登录', 'auth.register': '注册账号',
  'search.query': '全文或语义搜索', 'search.suggest': '搜索联想', 'search.reindex': '重建搜索索引',
  'behavior.record': '记录用户行为',
};

function dateTime(value: string) {
  if (!value) return '-';
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString('zh-CN');
}

function actionName(value: string) {
  return actionNames[value] || value;
}

function Empty({ children }: { children: string }) {
  return <div className="logs-empty">{children}</div>;
}

export default function Logs() {
  const [days, setDays] = useState(7);
  const [query, setQuery] = useState('');
  const [appliedQuery, setAppliedQuery] = useState('');
  const [tab, setTab] = useState<Tab>('operations');
  const [data, setData] = useState<LogsOverview>(emptyOverview);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [demoTrace, setDemoTrace] = useState('');
  const [demoBusy, setDemoBusy] = useState(false);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const next = await api<LogsOverview>(
        `/api/logs/overview?days=${days}&limit=80&q=${encodeURIComponent(appliedQuery)}`,
      );
      setData(next);
      setError(null);
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : '日志加载失败');
    } finally {
      setLoading(false);
    }
  }, [appliedQuery, days]);

  useEffect(() => { void load(); }, [load]);

  function search(event: FormEvent) {
    event.preventDefault();
    setAppliedQuery(query.trim());
  }

  async function createDemoError() {
    if (demoBusy) return;
    setDemoBusy(true);
    setDemoTrace('');
    try {
      await api('/api/logs/demo-error', { method: 'POST' });
    } catch (failure) {
      const traceId = (failure as ApiError).data && typeof (failure as ApiError).data === 'object'
        ? String(((failure as ApiError).data as { trace_id?: string }).trace_id || '')
        : '';
      setDemoTrace(traceId);
      setTab('errors');
      await load();
    } finally {
      setDemoBusy(false);
    }
  }

  const counts: Record<Tab, number> = {
    operations: data.summary.operations,
    errors: data.summary.errors,
    logins: data.summary.logins,
    audits: data.summary.audit_records,
    behavior: data.summary.behavior_events,
  };

  return <div className="workspace-page logs-page">
    <div className="logs-sticker-field" aria-hidden="true"><i>⌕</i><i>✉</i><i>◈</i></div>
    <header className="workspace-heading logs-heading">
      <div>
        <p className="logs-kicker">OBSERVABILITY CENTER</p>
        <h1>日志与行为中心</h1>
        <p>把异常、接口操作、登录轨迹、业务审计和行为兴趣放在同一个地方查询。</p>
      </div>
      <button className="ws-button light" type="button" disabled={demoBusy} onClick={createDemoError}>
        {demoBusy ? '正在验证…' : '生成演示异常'}
      </button>
    </header>

    <section className="logs-metrics" aria-label="日志概览">
      <article><span>接口操作</span><strong>{data.summary.operations}</strong><small>失败 {data.summary.failed_operations}</small></article>
      <article className="warning"><span>错误日志</span><strong>{data.summary.errors}</strong><small>服务端错误 {data.summary.server_errors}</small></article>
      <article><span>活跃账号</span><strong>{data.summary.active_users}</strong><small>按操作账号去重</small></article>
      <article className="warning"><span>登录失败</span><strong>{data.summary.failed_logins}</strong><small>可用于识别暴力尝试</small></article>
      <article><span>行为事件</span><strong>{data.summary.behavior_events}</strong><small>浏览、停留、分享点击</small></article>
    </section>

    <section className="logs-legend" aria-label="日志分类说明">
      <article><b>操作日志</b><span>每次业务接口请求的账号、接口、状态码、耗时和 trace ID。</span></article>
      <article><b>错误日志</b><span>统一异常处理生成的规范中文提示、错误码、诊断和堆栈。</span></article>
      <article><b>登录日志</b><span>账号登录成功或失败、IP、浏览器和失败原因。</span></article>
      <article><b>业务审计</b><span>谁对哪个业务对象执行了创建、修改、删除等关键操作。</span></article>
      <article><b>行为与兴趣</b><span>参与者浏览、停留和分享活动后形成的兴趣特征与推荐依据。</span></article>
    </section>

    <section className="logs-toolbar">
      <form onSubmit={search}>
        <label>
          搜索 trace ID、接口、账号或资源
          <input value={query} maxLength={100} onChange={(event) => setQuery(event.target.value)}
            placeholder="例如：/api/search 或 trace ID" />
        </label>
        <button className="ws-button" type="submit">查询</button>
      </form>
      <label className="logs-period">
        时间范围
        <select className="ws-select" value={days} onChange={(event) => setDays(Number(event.target.value))}>
          <option value={1}>近 24 小时</option>
          <option value={7}>近 7 天</option>
          <option value={30}>近 30 天</option>
          <option value={90}>近 90 天</option>
        </select>
      </label>
      <button className="ws-button light" disabled={loading} type="button" onClick={load}>刷新</button>
    </section>

    {(demoTrace || appliedQuery) && <div className="logs-query-note">
      {demoTrace && <span>演示异常已写入，追踪号：<code>{demoTrace}</code></span>}
      {appliedQuery && <span>当前筛选：<strong>{appliedQuery}</strong></span>}
    </div>}

    <nav className="logs-tabs" aria-label="日志分类">
      {tabs.map((item) => <button key={item.key} className={tab === item.key ? 'active' : ''}
        type="button" onClick={() => setTab(item.key)}>
        {item.label}<span>{counts[item.key]}</span>
      </button>)}
    </nav>

    <DataState loading={loading} error={error} onRetry={load} loadingText="正在读取日志…" />

    {!loading && !error && <section className="logs-content">
      {tab === 'operations' && <div className="logs-table">
        <div className="logs-table-head"><span>请求</span><span>账号与来源</span><span>状态</span><span>追踪号</span></div>
        {data.operations.length === 0 && <Empty>当前范围内没有操作日志</Empty>}
        {data.operations.map((item) => <article className={item.success ? 'ok' : 'failed'} key={item.trace_id + item.created_at}>
          <div className="logs-primary">
            <strong>{actionName(item.action)}</strong>
            <code>{item.http_method} {item.endpoint}</code>
            {item.query_text && <small>参数：{item.query_text}</small>}
            <small>{item.resource_type || '系统'} {item.resource_id || ''}</small>
          </div>
          <div><strong>{item.username}</strong><small>{item.ip_address || '未知 IP'}</small><small>{dateTime(item.created_at)}</small></div>
          <div><b className={`logs-status ${item.success ? 'ok' : 'failed'}`}>{item.status_code}</b><small>{item.duration_ms} ms</small></div>
          <code className="logs-trace">{item.trace_id}</code>
        </article>)}
      </div>}

      {tab === 'errors' && <div className="logs-error-list">
        {data.errors.length === 0 && <Empty>当前范围内没有错误日志</Empty>}
        {data.errors.map((item) => {
          const demoError = item.technical_message === 'SIMULATED_BACKEND_FAILURE';
          return <article key={item.trace_id + item.created_at}>
            <header>
              <span className={`logs-severity ${item.severity.toLowerCase()}`}>{item.severity}</span>
              {demoError && <em className="logs-demo-badge">演示异常</em>}
              <strong>系统错误记录</strong>
              <b>HTTP {item.status_code}</b>
            </header>
            <div className="logs-error-fields">
              <div><span>中文提示</span><strong>{item.user_message}</strong></div>
              <div><span>错误码</span><code>{item.error_code}</code></div>
              <div><span>trace ID</span><code>{item.trace_id}</code></div>
              <div><span>异常类型</span><code>{item.exception_type || '未提供'}</code></div>
            </div>
            <p><span>请求接口</span><code>{item.http_method} {item.endpoint}</code></p>
            <div className="logs-error-meta">
              <span>账号：{item.username}</span><span>IP：{item.ip_address || '未知'}</span><span>{dateTime(item.created_at)}</span>
            </div>
            {(item.technical_message || item.stack_trace) && <details open={demoTrace === item.trace_id}>
              <summary>技术诊断与异常堆栈</summary>
              {item.technical_message && <><strong>技术诊断</strong><pre>{item.technical_message}</pre></>}
              {item.stack_trace && <><strong>异常堆栈</strong><pre>{item.stack_trace}</pre></>}
            </details>}
          </article>;
        })}
      </div>}

      {tab === 'logins' && <div className="logs-table compact">
        <div className="logs-table-head"><span>账号</span><span>结果</span><span>来源</span><span>追踪号</span></div>
        {data.logins.length === 0 && <Empty>当前范围内没有登录日志</Empty>}
        {data.logins.map((item) => <article className={item.success ? 'ok' : 'failed'} key={item.trace_id + item.created_at}>
          <div className="logs-primary"><strong>{item.username}</strong><small>{dateTime(item.created_at)}</small></div>
          <div><b className={`logs-status ${item.success ? 'ok' : 'failed'}`}>{item.success ? '成功' : '失败'}</b>
            {item.failure_reason && <small>{item.failure_reason === 'INVALID_CREDENTIALS' ? '账号或密码错误' : item.failure_reason === 'RATE_LIMITED' ? '登录过于频繁' : item.failure_reason}</small>}
          </div>
          <div><strong>{item.ip_address || '未知 IP'}</strong><small>{item.user_agent || '未知浏览器'}</small></div>
          <code className="logs-trace">{item.trace_id}</code>
        </article>)}
      </div>}

      {tab === 'audits' && <div className="logs-table compact">
        <div className="logs-table-head"><span>业务动作</span><span>资源</span><span>时间</span><span>追踪号</span></div>
        {data.audits.length === 0 && <Empty>当前范围内没有业务审计</Empty>}
        {data.audits.map((item) => <article key={item.id}>
          <div className="logs-primary"><strong>{actionName(item.action)}</strong><small>{item.detail_json || '无附加详情'}</small></div>
          <div><strong>{item.resource_type || '系统'}</strong><small>{item.resource_id || '-'}</small></div>
          <div><strong>{dateTime(item.created_at)}</strong><small>{item.ip_address || ''}</small></div>
          <code className="logs-trace">{item.trace_id || '历史记录无追踪号'}</code>
        </article>)}
      </div>}

      {tab === 'behavior' && <div className="logs-behavior">
        <p className="logs-behavior-note">
          行为数据来自参与者浏览活动、停留阅读和点击分享；管理者的后台管理操作只记录到操作日志和业务审计，不会产生兴趣分。
        </p>
        <section className="logs-interest-panel">
          <header><div><h2>用户兴趣画像</h2><p>用户 → 活动类别 → 内容，为后续图结构和推荐模型准备。</p></div></header>
          {data.interests.length === 0 && <Empty>还没有形成兴趣特征，需要参与者先浏览活动、停留阅读或点击分享</Empty>}
          <div className="logs-interest-grid">{data.interests.map((item) => <article key={item.username + item.category}>
            <span>{item.display_name}<small>@{item.username}</small></span>
            <b>{categoryNames[item.category] || item.category}</b>
            <div><span>浏览 {item.views}</span><span>停留 {Math.round(item.dwell_ms / 1000)} 秒</span><span>分享 {item.share_clicks}</span></div>
            <strong>{item.score} 分</strong>
          </article>)}</div>
        </section>
        <section className="logs-behavior-events">
          <header><div><h2>最近点击行为</h2><p>记录用户对哪个资源做了什么，为推荐和分析提供事实依据。</p></div></header>
          {data.behavior.length === 0 && <Empty>还没有用户行为事件；管理者的后台操作不会出现在这里</Empty>}
          {data.behavior.map((item, index) => <article key={`${item.username}:${item.activity_id}:${item.occurred_at}:${index}`}>
            <span><strong>{item.display_name}</strong><small>@{item.username}</small></span>
            <b>{eventNames[item.event_type] || item.event_type}</b>
            <span className="logs-behavior-target">{item.title}<small>{categoryNames[item.category] || item.category}</small></span>
            <time>{item.duration_ms ? `${Math.round(item.duration_ms / 1000)} 秒 · ` : ''}{dateTime(item.occurred_at)}</time>
          </article>)}
        </section>
      </div>}
    </section>}

    <footer className="logs-footer">
      数据窗口：近 {data.window_days} 天（页签数量为该窗口总计） · 最近刷新 {dateTime(data.generated_at)}
    </footer>
  </div>;
}

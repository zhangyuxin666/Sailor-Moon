import { useState } from 'react';
import { useOutletContext, useSearchParams } from 'react-router-dom';
import { useToast } from '../../components/Toast';
import { api, useApi } from '../../lib/api';
import { MemberGrants, RoleManagement, type Management } from './RoleManagement';
import './workspace-access.css';

type Page = { id: string; label: string; permission: string };
export type Scope = { id: string; name: string; role: string; role_keys: string[]; permissions: string[]; pages: Page[] };
type Entry = { version: string; code: string; label: string; enabled: boolean };
type Activity = { id: string; title: string; status: string; created_at: string };
type Classroom = { id: string; name: string; member_count: number };

export default function Workspace() {
  const nav = useOutletContext<{ data: { scopes: Scope[] } | null; loading: boolean; error: string | null }>();
  const [params, navigate] = useSearchParams();
  const scopes = nav.data?.scopes ?? [];
  const scope = scopes.find(s => s.id === params.get('org')) ?? (params.has('org') ? undefined : scopes[0]);
  if (!scope) return <p className="ws-panel" role="status">{nav.loading ? '正在获取权限…' : nav.error || '当前账号没有该组织的授权'}</p>;
  const page = params.get('tab') || scope.pages[0]?.id;
  return <div className="workspace-page rbac">
    <header className="ws-header workspace-heading">
      <h1>{scope.name}</h1><span>{scope.role}</span>
      {scopes.length > 1 && <select className="ws-select" aria-label="切换组织" value={scope.id}
        onChange={e => navigate({ org: e.target.value })}>
        {scopes.map(s => <option key={s.id} value={s.id}>{s.name}</option>)}
      </select>}
      <nav className="rbac-actions" aria-label="组织工作台">
        {scope.pages.map(p => <button key={p.id} aria-pressed={page === p.id}
          className={'ws-button' + (page === p.id ? '' : ' light')}
          onClick={() => navigate({ org: scope.id, tab: p.id })}>{p.label}</button>)}
      </nav>
    </header>
    {scope.pages.some(p => p.id === page && scope.permissions.includes(p.permission))
      ? <Organization key={[scope.id, page, params.get('account')].join(':')} scope={scope} page={page} account={params.get('account')} />
      : <p className="ws-panel">没有此页面的权限，请选择上方可用菜单。</p>}
  </div>;
}

function Organization({ scope, page, account }: { scope: Scope; page: string; account: string | null }) {
  const can = (code: string) => scope.permissions.includes(code);
  const base = '/auth/workspace/' + encodeURIComponent(scope.id);
  const { data, error, loading, reload } = useApi(async () => {
    switch (page) {
      case 'roles': case 'members': return { management: await api<Management>(base + '/roles') };
      case 'dictionary': return { dictionary: await api<Entry[]>(base + '/dictionary') };
      case 'activities': return { activities: await api<Activity[]>(base + '/activities') };
      case 'classes': return { classes: await api<Classroom[]>(base + '/classes') };
      default: throw new Error('未知菜单');
    }
  }, [scope, page]);
  const [lastMember, remember] = useState(account);
  const [entry, setEntry] = useState<Entry | null>(null);
  const { showToast } = useToast();
  const [busy, setBusy] = useState(false);

  async function save(path: string, body?: object, method = body ? 'POST' : 'DELETE') {
    if (busy) return;
    setBusy(true);
    try {
      await api(base + path, { method, body: JSON.stringify(body) });
      if (path === '/grant' && body && 'account' in body) remember(String(body.account));
      reload();
      setEntry(null);
      showToast('已保存');
    } catch (e) { showToast((e as Error).message, 'error'); }
    finally { setBusy(false); }
  }

  if (loading) return <p className="ws-panel" role="status">正在加载…</p>;
  if (!data) return <p className="ws-panel" role="alert">{error} <button className="ws-button" onClick={reload}>重试</button></p>;
  if (data.management) return page === 'roles'
    ? <RoleManagement data={data.management} busy={busy} save={save} />
    : <MemberGrants data={data.management} account={lastMember} busy={busy} save={save} />;
  return <section className="ws-panel">
    {data.dictionary && <>
      <div className="ws-panel-title"><h2>活动状态字典</h2>
        <button className="ws-button light" disabled={busy} onClick={() => { setEntry(null); reload(); }}>刷新字典</button>
      </div>
      {(entry ? can('system:dict:edit') : can('system:dict:add')) && <form className="ws-form" key={entry?.code || 'new'}
        onSubmit={e => {
          e.preventDefault();
          const form = new FormData(e.currentTarget);
          void save('/dictionary', { version: entry?.version, code: form.get('code'), label: form.get('label'), enabled: form.has('enabled') }, entry ? 'PUT' : 'POST');
        }}>
        <div className="ws-form-row">
          <label>状态码<input name="code" required maxLength={40} readOnly={!!entry} placeholder="queued" defaultValue={entry?.code} /></label>
          <label>显示名称<input name="label" required maxLength={60} placeholder="排队中" defaultValue={entry?.label} /></label>
        </div>
        <label className="workspace-check"><input type="checkbox" name="enabled" defaultChecked={entry?.enabled ?? true} />在活动列表启用</label>
        <div className="rbac-actions"><button className="ws-button" disabled={busy}>{entry ? '保存修改' : '新增字典项'}</button>
          {entry && <button type="button" className="ws-button light" onClick={() => setEntry(null)}>取消</button>}
        </div>
      </form>}
      {!data.dictionary.length && <p>尚未设置状态名称，活动列表将显示原始状态码。</p>}
      {data.dictionary.map(d => <div className="ws-list-item workspace-row" key={d.code}>
        <span>{d.code} · {d.label}{!d.enabled && '（已停用）'}</span>
        {can('system:dict:edit') && <button className="ws-button light" onClick={() => setEntry(d)}>编辑</button>}
        {can('system:dict:remove') && <button className="ws-button light" disabled={busy}
          onClick={() => confirm('删除该字典项？') && void save('/dictionary/' + d.code + '?version=' + d.version)}>删除</button>}
      </div>)}
    </>}
    {data.activities && <>
      <div className="ws-panel-title"><h2>组织活动 · 最近 100 条</h2></div>
      {!data.activities.length && <p>当前授权范围内暂无活动</p>}
      {data.activities.map(a => <div className="ws-list-item workspace-row" key={a.id}>
        <strong>{a.title}</strong><span>{a.status}</span><time>{a.created_at.slice(0, 10)}</time>
      </div>)}
    </>}
    {data.classes && <>
      <div className="ws-panel-title"><h2>班级概览</h2></div>
      {!data.classes.length && <p>当前授权范围内暂无班级</p>}
      {data.classes.map(c => <div className="ws-list-item workspace-row" key={c.id}>
        <strong>{c.name}</strong><span>{c.member_count} 名成员</span>
      </div>)}
    </>}
  </section>;
}

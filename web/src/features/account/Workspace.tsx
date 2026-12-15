import { useState } from 'react';
import { useOutletContext } from 'react-router-dom';
import { useToast } from '../../components/Toast';
import { api, useApi } from '../../lib/api';

export type Scope = { id: string; name: string; role: string; permissions: string[] };
type Role = { id: string; name: string; permissions: string };
type Member = { id: string; display_name: string; username: string; role_id?: string };
type Entry = { code: string; label: string; enabled: boolean };
type Activity = { id: string; title: string; status: string; created_at: string };
type Roles = { roles: Role[]; members: Member[] };
const permissionLabels = [
  ['activity.read', '查看组织活动'], ['dictionary.read', '查看状态字典'], ['dictionary.write', '维护状态字典（含查看）'],
];
const emptyEntry = { code: '', label: '', enabled: true };
const emptyRole = { id: '', name: '', permissions: '' };

export default function Workspace() {
  const nav = useOutletContext<{ data: { scopes: Scope[] } | null; loading: boolean; error: string | null }>();
  const [selected, select] = useState('');
  const scopes = nav.data?.scopes ?? [];
  const scope = scopes.find(s => s.id === selected) ?? scopes[0];
  if (!scope) return <p className="ws-panel" role="status">{nav.loading ? '正在获取权限…' : nav.error || '当前账号没有获授权的组织'}</p>;

  return <div className="workspace-page">
    <header className="ws-header workspace-heading"><h1>{scope.name} · {scope.role}</h1></header>
    {scopes.length > 1 && <select className="ws-select" aria-label="切换组织" value={scope.id}
      onChange={e => select(e.target.value)}>{scopes.map(s => <option key={s.id} value={s.id}>{s.name}</option>)}</select>}
    <Organization key={scope.id} scope={scope} />
  </div>;
}

function Organization({ scope }: { scope: Scope }) {
  const can = (code: string) => scope.permissions.includes(code);
  const base = '/auth/workspace/' + encodeURIComponent(scope.id);
  const roles = useApi(async () => can('role.manage') ? api<Roles>(base + '/roles') : null, [scope]);
  const dictionary = useApi(async () => can('dictionary.read') ? api<Entry[]>(base + '/dictionary') : null, [scope]);
  const activities = useApi(async () => can('activity.read') ? api<Activity[]>(base + '/activities') : null, [scope]);
  const [role, setRole] = useState(emptyRole);
  const [entry, setEntry] = useState(emptyEntry);
  const { showToast } = useToast();
  const [busy, setBusy] = useState(false);
  const codes = role.permissions.split(',').filter(Boolean);

  async function change(path: string, body?: object) {
    if (busy) return;
    setBusy(true);
    try {
      await api(base + path, body ? { method: 'POST', body: JSON.stringify(body) } : { method: 'DELETE' });
      if (path.startsWith('/dictionary')) {
        dictionary.reload();
        activities.reload();
        setEntry(emptyEntry);
      } else {
        roles.reload();
        setRole(emptyRole);
      }
      showToast('已保存');
    } catch (e) { showToast((e as Error).message, 'error'); }
    finally { setBusy(false); }
  }

  return <>
    {(roles.error || dictionary.error || activities.error) &&
      <p className="ws-panel" role="alert">{roles.error || dictionary.error || activities.error}</p>}
    {roles.data && <div className="ws-grid">
      <section className="ws-panel">
        <h2>{role.id ? '编辑角色' : '新增角色'}</h2>
        <form className="ws-form" onSubmit={e => {
          e.preventDefault();
          void change('/roles', { id: role.id || null, name: role.name, permissions: codes });
        }}>
          <label>角色名称<input required maxLength={40} placeholder="例如：班委" value={role.name}
            onChange={e => setRole({ ...role, name: e.target.value })} /></label>
          {permissionLabels.map(([code, label]) => <label className="workspace-check" key={code}>
            <input type="checkbox" checked={codes.includes(code)} onChange={e => setRole({ ...role,
              permissions: (e.target.checked ? [...codes, code] : codes.filter(c => c !== code)).join(',') })} />{label}
          </label>)}
          <div><button className="ws-button" disabled={busy}>保存角色</button>
            {role.id && <button type="button" className="ws-button light" onClick={() => setRole(emptyRole)}>取消</button>}</div>
        </form>
        <div className="ws-list">{roles.data.roles.map(r => <div key={r.id} className="ws-list-item workspace-row">
          <strong>{r.name}</strong>
          <button className="ws-button light" onClick={() => setRole(r)}>编辑</button>
          <button className="ws-button light" disabled={busy}
            onClick={() => confirm('删除角色并撤销全部关联授权？') && void change('/roles/' + r.id)}>删除</button>
        </div>)}</div>
      </section>
      <section className="ws-panel ws-form" style={{ alignContent: 'start', maxHeight: 510, overflowY: 'auto' }}>
        <h2>成员授权</h2>
        <p>每人可分配一个组织角色。修改角色或授权后，受影响的成员需重新登录。</p>
        {!roles.data.members.length && <p>请先在班级管理中添加成员。</p>}
        {roles.data.members.map(m => <label key={m.id}>{m.display_name}（{m.username}）
          <select disabled={busy} value={m.role_id ?? ''} onChange={e =>
            void change('/grant', { account: m.id, role: e.target.value || null })}>
            <option value="">无附加权限</option>
            {roles.data?.roles.map(r => <option key={r.id} value={r.id}>{r.name}</option>)}
          </select></label>)}
      </section>
    </div>}
    {dictionary.data && <section className="ws-panel">
      <h2>活动状态字典</h2>
      {can('dictionary.write') && <form className="ws-form" onSubmit={e => {
        e.preventDefault();
        void change('/dictionary', entry);
      }}>
        <div className="ws-form-row">
          <label>状态码（相同则更新）<input required maxLength={40} placeholder="queued" value={entry.code}
            onChange={e => setEntry({ ...entry, code: e.target.value })} /></label>
          <label>显示名称<input required maxLength={60} placeholder="排队中" value={entry.label}
            onChange={e => setEntry({ ...entry, label: e.target.value })} /></label>
        </div>
        <label className="workspace-check"><input type="checkbox" checked={entry.enabled}
          onChange={e => setEntry({ ...entry, enabled: e.target.checked })} />在活动列表启用</label>
        <div><button className="ws-button" disabled={busy}>保存字典项</button></div>
      </form>}
      {!dictionary.data.length && <p>尚未设置状态名称，活动列表将显示原始状态码。</p>}
      {dictionary.data.map(d => <div className="ws-list-item workspace-row" key={d.code}>
        <span>{d.code} · {d.label}{!d.enabled && '（已停用）'}</span>
        {can('dictionary.write') && <>
          <button className="ws-button light" onClick={() => setEntry(d)}>编辑</button>
          <button className="ws-button light" disabled={busy}
            onClick={() => confirm('删除该字典项？') && void change('/dictionary/' + d.code)}>删除</button>
        </>}
      </div>)}
    </section>}
    {activities.data && <section className="ws-panel">
      <h2>组织活动 · 最近 100 条</h2>
      {!activities.data.length && <p>暂无活动</p>}
      {activities.data.map(a => <div className="ws-list-item workspace-row" key={a.id}>
        <strong>{a.title}</strong><span>{a.status}</span><time>{a.created_at.slice(0, 10)}</time>
      </div>)}
    </section>}
  </>;
}

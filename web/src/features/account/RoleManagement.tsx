import { useState } from 'react';

type Node = { id: string; label: string; kind: 'M' | 'C' | 'F'; parent_id: string; permission: string };
type Role = { id: string; name: string; role_key: string; enabled: boolean; sort_order: number;
  data_scope: string; permissions: string; class_ids: string };
type Member = { id: string; display_name: string; username: string; role_ids: string };
export type Management = { roles: Role[]; members: Member[]; tree: Node[]; classes: { id: string; name: string }[] };
type Props = { data: Management; busy: boolean; save: (path: string, body?: object) => Promise<void> };
const split = (s: string) => s.split(',').filter(Boolean);
const toggle = (values: string[], id: string) => values.includes(id) ? values.filter(v => v !== id) : [...values, id];
const ranges: Record<string, string> = { MEMBER: '本人所在班级', CUSTOM: '指定班级', ALL: '本组织全部班级' };
const blank: Role = { id: '', name: '', role_key: '', enabled: true, sort_order: 0, data_scope: 'MEMBER',
  permissions: '', class_ids: '' };

export function RoleManagement({ data, busy, save }: Props) {
  const [role, set] = useState(blank);
  const [query, search] = useState('');
  const codes = split(role.permissions);
  const classes = split(role.class_ids);
  const matches = data.roles.filter(r => (r.name + ' ' + r.role_key).includes(query.trim()));
  function select(node: Node) {
    const next = new Set(codes);
    const children = data.tree.filter(n => n.parent_id === node.id);
    if (next.has(node.permission)) {
      next.delete(node.permission);
      children.forEach(n => next.delete(n.permission));
    } else {
      next.add(node.permission);
      const parent = data.tree.find(n => n.id === node.parent_id);
      if (parent?.permission) next.add(parent.permission);
    }
    set({ ...role, permissions: [...next].join(',') });
  }
  function checkbox(n: Node) {
    return <label key={n.id} className="workspace-check" title={n.permission}>
      <input type="checkbox" checked={codes.includes(n.permission)} onChange={() => select(n)} />{n.label}
    </label>;
  }
  return <div className="rbac-columns">
    <section className="ws-panel">
      <div className="ws-panel-title"><h2>组织角色 · {data.roles.length}</h2>
        <button className="ws-button" onClick={() => set(blank)}>＋ 新增</button></div>
      <input className="ws-input" aria-label="搜索角色" placeholder="名称或权限字符" value={query} onChange={e => search(e.target.value)} />
      <div className="ws-list rbac-scroll">
        {!matches.length && <p>{query ? '未找到匹配的角色' : '先创建一个角色，再到成员授权中分配。'}</p>}
        {matches.map(r => <article className="rbac-row" key={r.id}>
          <strong>{r.name} · {r.enabled ? '启用' : '停用'}</strong>
          <small>{r.role_key} · {ranges[r.data_scope]} · {data.members.filter(m => split(m.role_ids).includes(r.id)).length} 人</small>
          <div className="rbac-actions">
            <button className="ws-button light" onClick={() => set(r)}>编辑</button>
            <button className="ws-button light" disabled={busy}
              onClick={() => confirm('删除「' + r.name + '」并撤销相关授权？') && void save('/roles/' + r.id)}>删除</button>
          </div>
        </article>)}
      </div>
    </section>
    <section className="ws-panel">
      <div className="ws-panel-title"><h2>{role.id ? '编辑角色' : '新增角色'}</h2></div>
      <form className="ws-form" onSubmit={e => {
        e.preventDefault();
        void save('/roles', { ...role, id: role.id || null, permissions: codes,
          class_ids: role.data_scope === 'CUSTOM' ? classes : [] });
      }}>
        <div className="ws-form-row">
          <label>角色名称<input required maxLength={40} placeholder="例如：班委" value={role.name}
            onChange={e => set({ ...role, name: e.target.value })} /></label>
          <label>权限字符<input required maxLength={48} pattern="[a-z][a-z0-9_\-]{1,47}" placeholder="class_leader"
            title="小写字母开头，允许小写字母、数字、下划线和短横线，长度 2 至 48 位"
            value={role.role_key} onChange={e => set({ ...role, role_key: e.target.value })} /></label>
        </div>
        <div className="ws-form-row">
          <label>显示顺序<input type="number" required min={0} max={9999} value={role.sort_order}
            onChange={e => set({ ...role, sort_order: Number(e.target.value) })} /></label>
          <label className="workspace-check"><input type="checkbox" checked={role.enabled}
            onChange={e => set({ ...role, enabled: e.target.checked })} />启用角色</label>
        </div>
        <div><strong>菜单与按钮权限</strong>
          {data.tree.filter(n => n.kind === 'M').map(group => <fieldset key={group.id} className="rbac-tree">
            <legend>{group.label}</legend>
            {data.tree.filter(n => n.parent_id === group.id).map(page => <div key={page.id}>
              {checkbox(page)}
              <div className="rbac-actions">{data.tree.filter(n => n.parent_id === page.id).map(checkbox)}</div>
            </div>)}
          </fieldset>)}
        </div>
        <label>班级与活动数据范围<select value={role.data_scope} onChange={e => set({ ...role, data_scope: e.target.value })}>
          {Object.entries(ranges).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
        </select></label>
        {role.data_scope === 'CUSTOM' && <div className="rbac-actions">
          {!data.classes.length && '请先在班级管理中创建班级。'}
          {data.classes.map(c => <label key={c.id} className="workspace-check">
            <input type="checkbox" checked={classes.includes(c.id)}
              onChange={() => set({ ...role, class_ids: toggle(classes, c.id).join(',') })} />{c.name}
          </label>)}
        </div>}
        <small>字典在组织内共享。修改角色会使关联成员重新登录。</small>
        <div className="rbac-actions">
          <button className="ws-button" disabled={busy || !codes.length || (role.data_scope === 'CUSTOM' && !classes.length)}>保存角色</button>
          {role.id && <button type="button" className="ws-button light" onClick={() => set(blank)}>取消</button>}
        </div>
      </form>
    </section>
  </div>;
}

export function MemberGrants({ data, busy, save, account }: Props & { account: string | null }) {
  const [query, search] = useState('');
  const [selected, select] = useState(account || data.members[0]?.id);
  const matches = data.members.filter(m => (m.display_name + ' ' + m.username).includes(query.trim()));
  const member = matches.find(m => m.id === selected) ?? matches[0];
  if (account && !data.members.some(m => m.id === account)) {
    return <p className="ws-panel" role="alert">该成员已不在本组织，请返回成员授权列表。</p>;
  }
  return <div className="rbac-columns">
    <section className="ws-panel">
      <div className="ws-panel-title"><h2>组织成员 · {data.members.length}</h2></div>
      <input className="ws-input" placeholder="姓名或登录名" aria-label="搜索成员" value={query} onChange={e => search(e.target.value)} />
      <div className="ws-list rbac-scroll">
        {!matches.length && <p>{query ? '未找到匹配的成员' : '请先在班级管理中添加成员。'}</p>}
        {matches.map(m => <button key={m.id} className={'ws-button' + (m.id === member?.id ? '' : ' light')}
          aria-pressed={m.id === member?.id} onClick={() => select(m.id)}>{m.display_name}（{m.username}）</button>)}
      </div>
    </section>
    {member && <GrantForm key={member.id} member={member} data={data} busy={busy} save={save} />}
  </div>;
}

function GrantForm({ member, data, busy, save }: Props & { member: Member }) {
  const [ids, choose] = useState(split(member.role_ids));
  return <section className="ws-panel">
    <div className="ws-panel-title"><h2>分配角色 · {member.display_name}</h2></div>
    <form className="ws-form" onSubmit={e => { e.preventDefault(); void save('/grant', { account: member.id, role_ids: ids }); }}>
      <p>可同时选择多个角色。取消全部勾选并保存可撤销附加权限。成员需重新登录。</p>
      {!data.roles.length && <p>请先在角色管理中新增角色。</p>}
      {data.roles.map(r => <label key={r.id} className="workspace-check">
        <input type="checkbox" checked={ids.includes(r.id)} disabled={!r.enabled && !ids.includes(r.id)}
          onChange={() => choose(toggle(ids,r.id))} />{r.name} · {ranges[r.data_scope]}{!r.enabled && '（停用）'}
      </label>)}
      <button className="ws-button" disabled={busy || !data.roles.length}>保存授权</button>
    </form>
  </section>;
}

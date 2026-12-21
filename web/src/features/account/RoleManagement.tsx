import { useState } from 'react';
import { classPreview, roleTemplates } from '../../lib/role-options';

// 后端用 parent_id 还原树。M 为目录，C 为页面，F 为具体操作；页面和操作携带权限码。
type Node = { id: string; label: string; kind: 'M' | 'C' | 'F'; parent_id: string; permission: string };
// 角色列表把多个权限码及班级 ID 聚合为逗号分隔的字符串。编辑器在提交前将它们还原为数组。
type Role = { id: string; name: string; role_key: string; enabled: boolean; sort_order: number;
  data_scope: string; permissions: string; class_ids: string };
// 一个成员可同时关联多个角色。此处只显示本组织成员，跨组织校验仍在后端完成。
type Member = { id: string; display_name: string; username: string; class_ids: string; role_ids: string };
// 同一份管理数据供角色编辑和成员权限复用，减少两个表单分别查询菜单、成员与班级的次数。
export type Management = { roles: Role[]; members: Member[]; tree: Node[]; classes: { id: string; name: string }[] };
type Props = { data: Management; busy: boolean; save: (path: string, body?: object) => Promise<void> };
// 空字符串拆分后会产生一个空项，过滤它可避免提交一个不存在的权限或角色。
const split = (s: string) => s.split(',').filter(Boolean);
// 切换复选框时创建新数组，避免直接修改 React 保存的上一份状态。
const toggle = (values: string[], id: string) => values.includes(id) ? values.filter(v => v !== id) : [...values, id];
// 此映射用于显示中文名称。真正可见的班级由后端按当前操作权限计算。
const ranges: Record<string, string> = { MEMBER: '成员所在班级', CUSTOM: '指定班级', ALL: '本组织全部班级' };
// 新角色默认启用，只能查看本人所在班级。空 id 在提交时转为 null。
const blank: Role = { id: '', name: '', role_key: '', enabled: true, sort_order: 0, data_scope: 'MEMBER',
  permissions: '', class_ids: '' };

const help: Record<string, string> = {
  roster: '查看名单、添加学生、管理邀请码',
  notice: '向班级群发送通知',
  statistics: '仅查看班级汇总',
  attendance: '签到开放后为成员登记',
  feedback: '查看汇总和同意分享的文字',
  review_assignment: '查看提交情况和作业附件',
  dict_add: '新增活动状态', dict_edit: '修改名称或停用', dict_remove: '删除活动状态',
};
function focusEditor() {
  requestAnimationFrame(() => document.getElementById('role-editor')?.scrollIntoView({ block: 'start' }));
}

function rangeLabel(role: Role, data: Management) {
  if (!split(role.permissions).some(code => code.startsWith('school:'))) return '全组织活动状态';
  if (role.data_scope !== 'CUSTOM') return ranges[role.data_scope];
  const ids = split(role.class_ids);
  return data.classes.filter(c => ids.includes(c.id)).map(c => c.name).join('、') || '未指定班级';
}

// 角色管理包含左侧列表和右侧表单。保存由父组件统一处理网络请求、错误和刷新。
export function RoleManagement({ data, busy, save, assign }: Props & { assign: () => void }) {
  const [role, set] = useState(blank);
  const [query, search] = useState('');
  // 表单状态保留原数据结构。派生出的两个数组分别驱动权限勾选和指定班级勾选。
  const codes = split(role.permissions);
  const school = codes.some(code => code.startsWith('school:'));
  const duplicate = data.roles.some(r => r.id !== role.id && r.name === role.name.trim());
  const classes = split(role.class_ids);
  // 搜索只改变当前展示，不改变数据库授权。
  const matches = data.roles.filter(r => r.name.includes(query.trim()));
  // 权限树按父子关系联动。目录用于分组，只有页面和按钮参与权限集合。
  function select(node: Node) {
    // 先复制到 Set 去重，修改副本后再生成新的角色状态。
    const next = new Set(codes);
    const children = data.tree.filter(n => n.parent_id === node.id);
    if (next.has(node.permission)) {
      // 取消页面时连同下属按钮一起取消，避免出现能点编辑但无法进入页面的组合。
      next.delete(node.permission);
      children.forEach(n => next.delete(n.permission));
    } else {
      // 选中按钮时补选父页面。父节点若是无权限码的分组目录，则不加入提交集合。
      next.add(node.permission);
      const parent = data.tree.find(n => n.id === node.parent_id);
      if (parent?.permission) next.add(parent.permission);
    }
    set({ ...role, permissions: [...next].join(',') });
  }
  function checkbox(n: Node) {
    return <label key={n.id} className="workspace-check" data-checked={codes.includes(n.permission)}>
      <input type="checkbox" checked={codes.includes(n.permission)} onChange={() => select(n)} />
      <span>{n.kind === 'F' ? help[n.id] || n.label : n.label}
        {n.kind !== 'F' && help[n.id] && <small>{help[n.id]}</small>}
      </span>
    </label>;
  }
  const needsClass = school && role.data_scope === 'CUSTOM' && !classes.length;
  return <div className="rbac-columns">
    {/* 列表和编辑区共用同一个角色状态。新增按钮恢复空白表单，编辑按钮回填选中角色。 */}
    <section className="ws-panel">
      <div className="ws-panel-title"><h2>已有角色 · {data.roles.length}</h2>
        <button className="ws-button" onClick={() => { set(blank); focusEditor(); }}>新增角色</button></div>
      {data.roles.length > 0 && <button className="ws-button grant-link" onClick={assign}>去分配角色 →</button>}
      {data.roles.length > 4 && <input className="ws-input" aria-label="搜索角色" placeholder="搜索角色名称" value={query} onChange={e => search(e.target.value)} />}
      <div className="ws-list rbac-scroll">
        {!matches.length && <p>{query ? '未找到匹配的角色' : '先创建一个角色，再到成员权限中分配。'}</p>}
        {/* 人数统计按成员的角色 ID 集合匹配。一个成员同时属于两个角色时，会在各自的列表项中计入一次。 */}
        {matches.map(r => <article className="rbac-row" data-selected={role.id === r.id} key={r.id}>
          <strong>{r.name} · {r.enabled ? '启用' : '停用'}</strong>
          <small>{rangeLabel(r, data)} · {data.members.filter(m => split(m.role_ids).includes(r.id)).length} 人</small>
          <div className="rbac-actions">
            <button className="ws-button light" onClick={() => { set(r); focusEditor(); }}>编辑</button>
            {/* 删除会同时清理相关授权，先展示角色名让管理员确认目标。 */}
            <button className="ws-button light" disabled={busy}
              onClick={() => confirm('删除「' + r.name + '」并撤销相关授权？') && void save('/roles/' + r.id)}>删除</button>
          </div>
        </article>)}
      </div>
    </section>
    {/* 新增与修改共用同一表单，由 id 是否存在决定服务端检查哪项权限。 */}
    <section className="ws-panel">
      <div id="role-editor" className="ws-panel-title"><h2>{role.id ? '编辑角色' : '新增角色'}</h2></div>
      <form className="ws-form" onSubmit={e => {
        e.preventDefault();
        // 后端接收完整权限集合。只有指定班级模式才提交 class_ids，避免保留旧的范围选择。
        void save('/roles', { ...role, id: role.id || null, role_key: role.role_key || null, permissions: codes, data_scope: school ? role.data_scope : 'MEMBER',
          class_ids: school && role.data_scope === 'CUSTOM' ? classes : [] });
      }}>
        <div className="rbac-actions">
          <strong>套用模板</strong>
          {roleTemplates.map(t => <button type="button" key={t.name} className="ws-button light"
            onClick={() => set({ ...role, name: role.id ? role.name : t.name, data_scope: t.scope,
              permissions: t.permissions.join(',') })}>{t.name}</button>)}
        </div>
        <label>角色名称<input required maxLength={40} placeholder="例如：一班签到员" value={role.name}
          onChange={e => set({ ...role, name: e.target.value })} /></label>
        {duplicate && <small role="alert">此名称已被使用。请换个名称，或从已有角色中选择编辑。</small>}
        <div className="role-permissions">
          <strong>允许做什么 · 已选 {codes.length} 项</strong>
          {data.tree.filter(n => n.kind === 'M').map(group => {
            const pages = data.tree.filter(n => n.parent_id === group.id);
            return <fieldset key={group.id} className="rbac-tree">
              <legend>{group.label}</legend>
              <div className="role-grid">
                {pages.flatMap(page => [page, ...data.tree.filter(n => n.parent_id === page.id)]).map(checkbox)}
              </div>
            </fieldset>;
          })}
        </div>
        {school && <fieldset className="rbac-tree class-range">
          <legend>管理范围</legend>
          <div className="rbac-actions">
            {Object.entries(ranges).map(([value,label]) => <button type="button" key={value}
              aria-pressed={role.data_scope === value}
              onClick={() => set({ ...role, data_scope: value })}>{label}</button>)}
          </div>
          {role.data_scope === 'MEMBER' && <small>成员加入新班级后，也会获得该班的权限。只限固定班级时，请选“指定班级”。</small>}
          {role.data_scope === 'ALL' && <small>包括本组织今后新建的班级。</small>}
          {role.data_scope === 'CUSTOM' && <>
            <p>已选 {classes.length} 个班级 · 至少选择一个，可多选</p>
            <div className="class-picks">
              {!data.classes.length && '请先在班级管理中创建班级。'}
              {data.classes.map(c => <label key={c.id} className="workspace-check">
                <input type="checkbox" checked={classes.includes(c.id)}
                  onChange={() => set({ ...role, class_ids: toggle(classes, c.id).join(',') })} />{c.name}
              </label>)}
            </div>
          </>}
        </fieldset>}
        {codes.some(code => code.startsWith('system:dict:')) && <small>活动状态由本组织共享，不受班级范围限制。</small>}
        <small>每个角色共用一个管理范围。不同操作要管不同班级时，可给同一成员分配多个角色。</small>
        {role.id && <>
          <label className="workspace-check"><input type="checkbox" checked={role.enabled}
            onChange={e => set({ ...role, enabled: e.target.checked })} />启用角色</label>
          <small>保存后立即生效，已分配此角色的成员会自动同步。</small>
        </>}
        <div className="rbac-actions">
          <button className="ws-button" disabled={busy || duplicate || !codes.length || !role.name.trim() || needsClass}>保存角色</button>
          {!codes.length && <small>请至少勾选一项权限</small>}
          {needsClass && <small>请至少选择一个班级</small>}
          {role.id && <button type="button" className="ws-button light" onClick={() => set(blank)}>取消</button>}
        </div>
      </form>
    </section>
  </div>;
}

// 从班级列表的分配角色链接进入时，account 指向目标成员。直接打开授权页时先由管理者明确选择成员。
export function MemberGrants({ data, busy, save, account, classId }: Props & { classId: string; account: string | null }) {
  const [query, search] = useState('');
  const [selected, select] = useState(account);
  // 搜索不会将授权对象自动换成第一位匹配者。
  const members = data.members.filter(m => !classId || split(m.class_ids).includes(classId));
  const matches = members.filter(m => (m.display_name + ' ' + m.username).includes(query.trim()));
  const member = matches.find(m => m.id === selected);
  // 深链接中的成员已被移除时明确提示，避免管理员把角色错误分配给列表第一人。
  if (account && !members.some(m => m.id === account)) {
    return <p className="ws-panel" role="alert">该成员不在当前范围内，请返回成员权限列表。</p>;
  }
  return <div className="rbac-columns">
    {/* 搜索同时支持姓名和登录名，便于区分重名成员。 */}
    <section className="ws-panel">
      <div className="ws-panel-title"><h2>选择成员 · {matches.length} 人</h2></div>
      <input className="ws-input" placeholder="姓名或登录名" aria-label="搜索成员" value={query} onChange={e => search(e.target.value)} />
      <div className="ws-list rbac-scroll">
        {!matches.length && <p>{query ? '未找到匹配的成员' : '此范围内暂无可授权的成员。'}</p>}
        {/* aria-pressed 标识当前成员，点击只切换对象，实际授权在右侧提交。 */}
        {matches.map(m => <button key={m.id} className={'ws-button' + (m.id === member?.id ? '' : ' light')}
          aria-pressed={m.id === member?.id} onClick={() => { select(m.id); focusEditor(); }}>{m.display_name}（{m.username}）</button>)}
      </div>
    </section>
    {/* 用成员 ID 作为 key。切换对象时 React 重建表单，上一人的临时勾选不会带给下一人。 */}
    {!member && matches.length > 0 && <p className="ws-panel">请先选择成员，再勾选角色并核对管理范围。</p>}
    {member && <GrantForm key={member.id} member={member} data={data} busy={busy} save={save} />}
  </div>;
}

// 每次从该成员已有的角色关联初始化复选框，保存的是完整集合而非单次勾选的增量。
function GrantForm({ member, data, busy, save }: Props & { member: Member }) {
  const [ids, choose] = useState(split(member.role_ids));
  const active = data.roles.filter(r => r.enabled && ids.includes(r.id));
  return <section className="ws-panel">
    <div id="role-editor" className="ws-panel-title"><h2>分配角色 · {member.display_name}</h2><small>{member.username}</small></div>
    {/* 只提交目标账号与角色 ID 数组。空数组表示清空附加权限，原有基础身份保留。 */}
    <form className="ws-form" onSubmit={e => { e.preventDefault(); void save('/grant', { account: member.id, role_ids: ids }); }}>
      <p>角色可多选。取消勾选并保存即可撤销。保存后立即生效，电脑和手机会自动同步。</p>
      {!data.roles.length && <p>请先在“管理角色”中新增角色。</p>}
      {/* 未绑定的停用角色无法勾选，已有的停用角色允许取消，避免成员被锁在无效关联上。 */}
      {data.roles.map(r => <label key={r.id} className="workspace-check">
        <input type="checkbox" checked={ids.includes(r.id)} disabled={!r.enabled && !ids.includes(r.id)}
          onChange={() => choose(toggle(ids,r.id))} />{r.name} · {rangeLabel(r, data)}{!r.enabled && '（停用）'}
      </label>)}
      <fieldset className="rbac-tree role-preview">
        <legend>保存后的附加权限</legend>
        {!active.length && <small>仅保留基础身份。</small>}
        {data.tree.filter(n => n.kind !== 'M').map(n => {
          const roles = active.filter(r => split(r.permissions).includes(n.permission));
          if (!roles.length) return null;
          const label = n.kind === 'F' ? help[n.id] || n.label : n.label;
          return <div key={n.id}><strong>{label}</strong><span>{n.permission.startsWith('system:dict:')
            ? '本组织共享' : classPreview(roles, member.class_ids, data.classes)}</span></div>;
        })}
      </fieldset>
      <button className="ws-button" disabled={busy || !data.roles.length}>保存权限</button>
    </form>
  </section>;
}

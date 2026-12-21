import { activityStatusLabel } from '../../lib/activity-view';
import { useState } from 'react';
import { Link, Navigate, useOutletContext, useSearchParams } from 'react-router-dom';
import { useToast } from '../../components/Toast';
import { api, useApi } from '../../lib/api';
import { MemberGrants, RoleManagement, type Management } from './RoleManagement';
import './workspace-access.css';
import { Dictionary, type Entry } from './Dictionary';
import { EventActions } from './EventActions';
import { ClassActions } from './ClassActions';
import Analytics from '../dashboard/Analytics';

// Page 对应工作台页签。Scope 将组织 ID、角色标识、权限码和页面绑定，避免跨组织合并权限。
type Page = { id: string; label: string; permission: string };
export type Scope = { id: string; workspace_version: number; name: string; role: string; role_keys: string[]; permissions: string[]; pages: Page[] };
type Activity = { class_name: string; id: string; title: string; status: string; status_label?: string; created_at: string };
type Classroom = { id: string; name: string; member_count: number };

// 工作台复用 Layout 通过 Outlet 传入的导航数据，不需要各个页签重新请求登录身份。
export default function Workspace() {
  const nav = useOutletContext<{ data: { scopes: Scope[]; menus: { to: string }[] } | null; loading: boolean; error: string | null }>();
  // 地址栏中的 org、tab、account 用于定位组织、页签和被授权成员，均不是授权凭据。
  const [params, navigate] = useSearchParams();
  const scopes = nav.data?.scopes ?? [];
  // 显式指定的组织必须出现在可见范围中。只有没传 org 时才默认选择第一项，防止误操作其他组织。
  const scope = scopes.find(s => s.id === params.get('org')) ?? (params.has('org') ? undefined : scopes[0]);
  // 区分请求尚未完成、请求失败和没有任何授权，避免加载过程中发出错误的业务查询。
  if (nav.data && !scopes.length) return <Navigate to="/portal" replace />;
  if (nav.data && !scope) return <Navigate to="/workspace" replace />;
  if (!scope) return <p className="ws-panel" role="status">{nav.loading ? '正在获取权限…' : nav.error || '当前账号没有该组织的授权'}</p>;
  const canManageClasses = !!nav.data?.menus.some(menu => menu.to === '/members');
  const names: Record<string, string> = {
    classes: canManageClasses ? '我的班级' : '班级概览', activities: '各班活动', members: '成员权限',
    roles: '管理角色', dictionary: '活动状态', notice: '班级通知', statistics: '班级统计',
  };
  // 管理者保留原来的活动、作业与统计入口。受托人只看到自己获准的班级事务。
  const managerPages = ['classes', 'activities', 'notice', 'roles', 'members', 'dictionary'];
  const pages = scope.pages.filter(p => scope.permissions.includes(p.permission)
    && (!canManageClasses || managerPages.includes(p.id)));
  if (canManageClasses) pages.sort((a, b) => managerPages.indexOf(a.id) - managerPages.indexOf(b.id));
  const page = params.get('tab') || pages[0]?.id;
  const selected = pages.find(p => p.id === page);
  if (!selected && pages.length) return <Navigate to={'/workspace?org=' + encodeURIComponent(scope.id)} replace />;
  const selectedClass = params.get('classId');
  const changePage = (tab: string) => {
    navigate({ org: scope.id, tab, ...(canManageClasses && selectedClass
      && ['classes', 'activities', 'members'].includes(tab) && { classId: selectedClass }) });
  };
  return <div className="workspace-page rbac">
    <header className="desk-head">
      <div className="desk-title">
        <h1>班级管理</h1>
        {scopes.length > 1 ? <select className="ws-select" aria-label="切换组织" value={scope.id}
          onChange={e => navigate({ org: e.target.value })}>
          {scopes.map(s => <option key={s.id} value={s.id}>{s.name}</option>)}
        </select> : <strong>{scope.name}</strong>}
        {!canManageClasses && <span className="desk-role">我的角色 · {scope.role}</span>}
        {canManageClasses && (scopes.length > 1 || !pages.some(p => p.id === 'classes')) &&
          <Link className="ws-button light" to="/members">管理我的班级</Link>}
      </div>
      {pages.length > 6 ? <label className="desk-action-select">选择功能
        <select className="ws-select" value={page} onChange={e => changePage(e.target.value)}>
          {!selected && <option value={page}>请选择</option>}
          {pages.map(p => <option key={p.id} value={p.id}>{names[p.id] ?? p.label}</option>)}
        </select>
      </label> : <nav aria-label="班级管理">
        {pages.map(p => <button key={p.id} aria-pressed={page === p.id}
          onClick={() => changePage(p.id)}>{names[p.id] ?? p.label}</button>)}
      </nav>}
    </header>
    {selected
      ? (selected.permission.startsWith('school:') && !['classes', 'activities'].includes(page)
        ? <DelegatedAction key={[scope.id, scope.workspace_version, page].join(':')} scope={scope} page={selected} />
        : <Organization canManage={canManageClasses} canCreate={canManageClasses && scopes.length === 1}
            key={[scope.id, scope.workspace_version, page, params.get('account')].join(':')} scope={scope} page={page} account={params.get('account')} />)
      : <p className="ws-panel">没有此页面的权限，请选择上方可用菜单。</p>}
  </div>;
}

// 不复用其他权限的班级范围，多班级时先选择再操作，防止误发到第一项。
function DelegatedAction({ scope, page }: { scope: Scope; page: Page }) {
  const base = '/auth/workspace/' + encodeURIComponent(scope.id);
  const [params, navigate] = useSearchParams();
  const { data, loading, error, reload } = useApi(
    () => api<{ id: string; name: string }[]>(base + '/action-classes?permission=' + encodeURIComponent(page.permission)),
    [base, page.permission]
  );
  if (loading || !data) return <p className="ws-panel" role="status">{error || '正在加载班级…'}
    {error && <button type="button" className="ws-button light" onClick={reload}>重试</button>}
  </p>;
  if (!data.length) return <p className="ws-panel">暂时没有可操作的班级，请联系管理者确认你的班级范围。</p>;
  const requested = params.get('classId');
  const classId = data.find(c => c.id === requested)?.id ?? (data.length === 1 ? data[0].id : '');
  const props = { base, classId, permission: page.permission };
  return <>
    <div className="desk-filter">
      {data.length === 1 && classId ? <strong>当前班级 · {data[0].name}</strong> : <label>选择班级<select className="ws-select" value={classId}
        onChange={e => navigate({ org: scope.id, tab: page.id, classId: e.target.value })}>
        {!classId && <option value="">请先选择班级</option>}
        {data.map(c => <option key={c.id} value={c.id}>{c.name}</option>)}
      </select></label>}
      {requested && !classId && <small>此班级不在当前权限范围内，请重新选择。</small>}
    </div>
    {classId && (page.id === 'statistics'
      ? <Analytics key={classId} classEndpoint={base + '/classes/' + encodeURIComponent(classId) + '/analytics'} />
      : ['publish_activity', 'edit_activity', 'attendance', 'feedback'].includes(page.id)
        ? <EventActions key={classId} {...props} />
        : <ClassActions key={classId} {...props} />)}
  </>;
}

// 每次只加载当前页签。最终操作许可由服务端方法注解决定。
function Organization({ scope, page, account, canCreate, canManage }: { canCreate: boolean; canManage: boolean; scope: Scope; page: string; account: string | null }) {

  // 把组织 ID 编码为单一路径段，随后所有业务请求都使用同一组织前缀。
  const [params, navigate] = useSearchParams();
  const classId = params.get('classId') || '';
  const base = '/auth/workspace/' + encodeURIComponent(scope.id);
  const { data, error, loading, reload } = useApi(async () => {
    // 用固定分支把页面标识映射到已实现的接口，不能把任意地址栏文本直接拼成请求路径。
    switch (page) {
      case 'roles': case 'members': return { management: await api<Management>(base + '/roles') };
      case 'activities': return { options: await api<Classroom[]>(base + '/activity-classes') };
      case 'classes': {
        const [classes, options] = await Promise.all([
          api<Classroom[]>(base + '/classes'),
          scope.permissions.includes('school:activity:list') ? api<Classroom[]>(base + '/activity-classes') : [],
        ]);
        return { classes, options };
      }
      case 'dictionary': return { entries: await api<Entry[]>(base + '/dictionary') };
      default: throw new Error('未知菜单');
    }
  }, [scope, page]);
  // 保存后重新载入成员列表时保留刚操作的成员。
  const [lastMember, remember] = useState<{ id: string; classId: string } | null>(null);

  const { showToast } = useToast();
  const [busy, setBusy] = useState(false);

  // 默认有请求体用 POST、无请求体用 DELETE。
  async function save(path: string, body?: object, method = body ? 'POST' : 'DELETE') {
    // busy 防止重复点击。在 finally 中恢复按钮，使失败后仍可重试。
    if (busy) return;
    setBusy(true);
    try {
      await api(base + path, { method, body: JSON.stringify(body) });
      // 保存成功才刷新数据，确保前端拿到数据库新版本和最新授权关系。
      if (path === '/grant' && body && 'account' in body) remember({ id: String(body.account), classId });
      reload();
      showToast(path === '/grant' ? '权限已生效，成员的设备会自动同步' : path === '/roles' && body
        ? 'id' in body && body.id ? '角色已更新，成员权限已同步生效' : '角色已保存，可到“成员权限”分配'
        : path.startsWith('/roles/') ? '角色已删除，相关权限已收回' : '已保存');
    } catch (e) { showToast((e as Error).message, 'error'); }
    finally { setBusy(false); }
  }

  // 数据尚未返回时展示加载状态，读取失败时给出重试入口，避免在错误状态下渲染空表单。
  if (loading) return <p className="ws-panel" role="status">正在加载…</p>;
  if (!data) return <p className="ws-panel" role="alert">{error} <button className="ws-button" onClick={reload}>重试</button></p>;
  // 管理页签共用后端返回的管理数据。角色定义和把角色分给成员是两项不同操作。
  if (data.entries) return <Dictionary entries={data.entries} permissions={scope.permissions} busy={busy} save={save} reload={reload} />;
  const options = data.management?.classes ?? data.classes ?? data.options ?? [];
  function changeClass(id: string) {
    navigate({ org: scope.id, tab: page, ...(id && { classId: id }) });
  }
  function changeToMembers() { navigate({ org: scope.id, tab: 'members' }); }
  if (page === 'roles' && data.management) return <RoleManagement assign={changeToMembers} data={data.management} busy={busy} save={save} />;
  if (classId && !options.some(c => c.id === classId)) return <p className="ws-panel" role="alert">
    该班级不存在或不在可查看范围内。<button className="ws-button" onClick={() => changeClass('')}>返回全部班级</button></p>;
  const visible = data.classes?.filter(c => !classId || c.id === classId);
  return <>
    <div className="desk-filter">
      <label>选择班级<select className="ws-select" value={classId} onChange={e => changeClass(e.target.value)}>
        <option value="">全部班级</option>
        {options.map(c => <option key={c.id} value={c.id}>{c.name}</option>)}
      </select></label>
      {page === 'members' && <small>这里仅筛选成员，实际管理范围由角色决定。</small>}
      {page === 'classes' && <small>共 {visible?.length} 个班级</small>}
      {classId && <button className="ws-button light" onClick={() => changeClass('')}>清除筛选</button>}
      {page === 'classes' && canCreate && <Link className="desk-create" to="/members?new=1">＋ 新建班级</Link>}
    </div>
    {data.management && !data.management.roles.length && <div className="ws-panel">
      <p>先创建角色，选择该角色能做的事和可管理的班级，再分配给成员。</p>
      <button className="ws-button" onClick={() => navigate({ org: scope.id, tab: 'roles' })}>创建角色</button>
    </div>}
    {data.management && data.management.roles.length > 0 && <MemberGrants key={classId} data={data.management} account={lastMember?.classId === classId ? lastMember.id : account}
      classId={classId} busy={busy} save={save} />}
    {page === 'activities' && <ActivityList key={classId} base={base} classId={classId} />}
    {visible && <div className="desk-classes">
      {!visible.length && <p className="ws-panel">还没有可以查看的班级</p>}
      {visible.map(c => <section className="ws-panel" key={c.id}>
        <div className="desk-class"><span aria-hidden="true">班</span><div><h2>{c.name}</h2><small>{c.member_count} 名成员</small></div></div>
        <div className="rbac-actions">
          {canManage && <Link className="ws-button" to={'/members?class=' + encodeURIComponent(c.id)}>邀请与管理学生</Link>}
          {data.options?.some(o => o.id === c.id) && <button className="ws-button"
            onClick={() => navigate({ org: scope.id, tab: 'activities', classId: c.id })}>查看活动</button>}
          {scope.pages.some(p => p.id === 'members' && scope.permissions.includes(p.permission)) &&
            <button className="ws-button light" onClick={() => navigate({ org: scope.id, tab: 'members', classId: c.id })}>成员权限</button>}
        </div>
      </section>)}
    </div>}
  </>;
}

function ActivityList({ base, classId }: { base: string; classId: string }) {
  const { data, loading, error, reload } = useApi(() => api<Activity[]>(base + '/activities' +
    (classId ? '?classId=' + encodeURIComponent(classId) : '')), [base, classId]);
  return <section className="ws-panel">
    <div className="ws-panel-title"><h2>各班活动</h2><small>最近 100 条</small></div>
    {loading && <p role="status">正在加载…</p>}
    {error && <p role="alert">{error} <button className="ws-button" onClick={reload}>重试</button></p>}
    {data?.length === 0 && <p>所选范围内暂无活动</p>}
    {data?.map(a => <div className="desk-activity" key={a.id}>
      <div><strong>{a.title}</strong><small>{a.class_name}</small></div>
      <span>{activityStatusLabel(a)}</span><time>{a.created_at.slice(0, 10)}</time>
    </div>)}
  </section>;
}

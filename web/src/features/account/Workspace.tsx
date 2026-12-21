import { activityStatusLabel } from '../../lib/activity-view';
import { useState } from 'react';
import { Link, useOutletContext, useSearchParams } from 'react-router-dom';
import { useToast } from '../../components/Toast';
import { api, useApi } from '../../lib/api';
import { MemberGrants, RoleManagement, type Management } from './RoleManagement';
import './workspace-access.css';
import { Dictionary, type Entry } from './Dictionary';

// Page 对应工作台页签。Scope 将组织 ID、角色标识、权限码和页面绑定，避免跨组织合并权限。
type Page = { id: string; label: string; permission: string };
export type Scope = { id: string; name: string; role: string; role_keys: string[]; permissions: string[]; pages: Page[] };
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
  if (!scope) return <p className="ws-panel" role="status">{nav.loading ? '正在获取权限…' : nav.error || '当前账号没有该组织的授权'}</p>;
  const order = ['classes', 'activities', 'members', 'roles', 'dictionary'];
  const pages = scope.pages.filter(p => scope.permissions.includes(p.permission))
    .sort((a,b) => order.indexOf(a.id) - order.indexOf(b.id));
  const page = params.get('tab') || pages[0]?.id;
  const selectedClass = params.get('classId');
  const canManageClasses = nav.data?.menus.some(menu => menu.to === '/members');
  return <div className="workspace-page rbac">
    <header className="desk-head">
      <div className="desk-title">
        <h1>教务管理</h1>
        {scopes.length > 1 ? <select className="ws-select" aria-label="切换组织" value={scope.id}
          onChange={e => navigate({ org: e.target.value })}>
          {scopes.map(s => <option key={s.id} value={s.id}>{s.name}</option>)}
        </select> : <strong>{scope.name}</strong>}
        <small>{scope.role}</small>
        {canManageClasses && (scopes.length > 1 || !pages.some(p => p.id === 'classes')) &&
          <Link className="ws-button light" to="/members">班级管理</Link>}
      </div>
      <nav aria-label="组织工作台">
        {pages.map(p => <button key={p.id} aria-pressed={page === p.id}
          onClick={() => navigate({ org: scope.id, tab: p.id,
            ...(selectedClass && ['classes','activities','members'].includes(p.id) && { classId: selectedClass }) })}>{p.label}</button>)}
      </nav>
    </header>
    {/* 同时检查页签和权限码，再挂载内容。组织、页签或成员改变时重建组件，清掉上一个对象的表单状态。 */}
    {scope.pages.some(p => p.id === page && scope.permissions.includes(p.permission))
      ? <Organization canManage={!!canManageClasses} canCreate={!!canManageClasses && scopes.length === 1} key={[scope.id, page, params.get('account')].join(':')} scope={scope} page={page} account={params.get('account')} />
      : <p className="ws-panel">没有此页面的权限，请选择上方可用菜单。</p>}
  </div>;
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
      showToast('已保存');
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
  if (page === 'roles' && data.management) return <RoleManagement data={data.management} busy={busy} save={save} />;
  if (classId && !options.some(c => c.id === classId)) return <p className="ws-panel" role="alert">
    该班级不存在或不在可查看范围内。<button className="ws-button" onClick={() => changeClass('')}>返回全部班级</button></p>;
  const visible = data.classes?.filter(c => !classId || c.id === classId);
  return <>
    <div className="desk-filter">
      <label>选择班级<select className="ws-select" value={classId} onChange={e => changeClass(e.target.value)}>
        <option value="">全部班级</option>
        {options.map(c => <option key={c.id} value={c.id}>{c.name}</option>)}
      </select></label>
      {page === 'members' && <small>按班级查找成员。授权范围由角色决定。</small>}
      {page === 'classes' && <small>共 {visible?.length} 个班级</small>}
      {classId && <button className="ws-button light" onClick={() => changeClass('')}>清除筛选</button>}
      {page === 'classes' && canCreate && <Link className="desk-create" to="/members?new=1">＋ 新建班级</Link>}
    </div>
    {data.management && <MemberGrants key={classId} data={data.management} account={lastMember?.classId === classId ? lastMember.id : account}
      classId={classId} busy={busy} save={save} />}
    {page === 'activities' && <ActivityList key={classId} base={base} classId={classId} />}
    {visible && <div className="desk-classes">
      {!visible.length && <p className="ws-panel">当前授权范围内暂无班级</p>}
      {visible.map(c => <section className="ws-panel" key={c.id}>
        <div className="desk-class"><span aria-hidden="true">班</span><div><h2>{c.name}</h2><small>{c.member_count} 名成员</small></div></div>
        <div className="rbac-actions">
          {canManage && <Link className="ws-button" to={'/members?class=' + encodeURIComponent(c.id)}>管理学生</Link>}
          {data.options?.some(o => o.id === c.id) && <button className="ws-button"
            onClick={() => navigate({ org: scope.id, tab: 'activities', classId: c.id })}>查看活动</button>}
          {scope.pages.some(p => p.id === 'members' && scope.permissions.includes(p.permission)) &&
            <button className="ws-button light" onClick={() => navigate({ org: scope.id, tab: 'members', classId: c.id })}>成员授权</button>}
        </div>
      </section>)}
    </div>}
  </>;
}

function ActivityList({ base, classId }: { base: string; classId: string }) {
  const { data, loading, error, reload } = useApi(() => api<Activity[]>(base + '/activities' +
    (classId ? '?classId=' + encodeURIComponent(classId) : '')), [base, classId]);
  return <section className="ws-panel">
    <div className="ws-panel-title"><h2>组织活动</h2><small>最近 100 条</small></div>
    {loading && <p role="status">正在加载…</p>}
    {error && <p role="alert">{error} <button className="ws-button" onClick={reload}>重试</button></p>}
    {data?.length === 0 && <p>所选范围内暂无活动</p>}
    {data?.map(a => <div className="desk-activity" key={a.id}>
      <div><strong>{a.title}</strong><small>{a.class_name}</small></div>
      <span>{activityStatusLabel(a)}</span><time>{a.created_at.slice(0, 10)}</time>
    </div>)}
  </section>;
}

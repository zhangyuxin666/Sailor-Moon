import { activityStatusLabel } from '../../lib/activity-view';
import { useState } from 'react';
import { useOutletContext, useSearchParams } from 'react-router-dom';
import { useToast } from '../../components/Toast';
import { api, useApi } from '../../lib/api';
import { MemberGrants, RoleManagement, type Management } from './RoleManagement';
import './workspace-access.css';
import { Dictionary, type Entry } from './Dictionary';

// Page 对应工作台页签。Scope 将组织 ID、角色标识、权限码和页面绑定，避免跨组织合并权限。
type Page = { id: string; label: string; permission: string };
export type Scope = { id: string; name: string; role: string; role_keys: string[]; permissions: string[]; pages: Page[] };
type Activity = { id: string; title: string; status: string; status_label?: string; created_at: string };
type Classroom = { id: string; name: string; member_count: number };

// 工作台复用 Layout 通过 Outlet 传入的导航数据，不需要各个页签重新请求登录身份。
export default function Workspace() {
  const nav = useOutletContext<{ data: { scopes: Scope[] } | null; loading: boolean; error: string | null }>();
  // 地址栏中的 org、tab、account 用于定位组织、页签和被授权成员，均不是授权凭据。
  const [params, navigate] = useSearchParams();
  const scopes = nav.data?.scopes ?? [];
  // 显式指定的组织必须出现在可见范围中。只有没传 org 时才默认选择第一项，防止误操作其他组织。
  const scope = scopes.find(s => s.id === params.get('org')) ?? (params.has('org') ? undefined : scopes[0]);
  // 区分请求尚未完成、请求失败和没有任何授权，避免加载过程中发出错误的业务查询。
  if (!scope) return <p className="ws-panel" role="status">{nav.loading ? '正在获取权限…' : nav.error || '当前账号没有该组织的授权'}</p>;
  const page = params.get('tab') || scope.pages[0]?.id;
  return <div className="workspace-page rbac">
    <header className="ws-header workspace-heading">
      <h1>{scope.name}</h1><span>{scope.role}</span>
      {/* 切换组织时只保留新组织 ID，让下一次渲染重新选择该组织的默认页签。 */}
      {scopes.length > 1 && <select className="ws-select" aria-label="切换组织" value={scope.id}
        onChange={e => navigate({ org: e.target.value })}>
        {scopes.map(s => <option key={s.id} value={s.id}>{s.name}</option>)}
      </select>}
      {/* 页签顺序由后端菜单决定。选中状态来自 URL，刷新后仍能直接定位相同功能。 */}
      <nav className="rbac-actions" aria-label="组织工作台">
        {scope.pages.map(p => <button key={p.id} aria-pressed={page === p.id}
          className={'ws-button' + (page === p.id ? '' : ' light')}
          onClick={() => navigate({ org: scope.id, tab: p.id })}>{p.label}</button>)}
      </nav>
    </header>
    {/* 同时检查页签和权限码，再挂载内容。组织、页签或成员改变时重建组件，清掉上一个对象的表单状态。 */}
    {scope.pages.some(p => p.id === page && scope.permissions.includes(p.permission))
      ? <Organization key={[scope.id, page, params.get('account')].join(':')} scope={scope} page={page} account={params.get('account')} />
      : <p className="ws-panel">没有此页面的权限，请选择上方可用菜单。</p>}
  </div>;
}

// 每次只加载当前页签。最终操作许可由服务端方法注解决定。
function Organization({ scope, page, account }: { scope: Scope; page: string; account: string | null }) {

  // 把组织 ID 编码为单一路径段，随后所有业务请求都使用同一组织前缀。
  const base = '/auth/workspace/' + encodeURIComponent(scope.id);
  const { data, error, loading, reload } = useApi(async () => {
    // 用固定分支把页面标识映射到已实现的接口，不能把任意地址栏文本直接拼成请求路径。
    switch (page) {
      case 'roles': case 'members': return { management: await api<Management>(base + '/roles') };
      case 'activities': return { activities: await api<Activity[]>(base + '/activities') };
      case 'classes': return { classes: await api<Classroom[]>(base + '/classes') };
      case 'dictionary': return { entries: await api<Entry[]>(base + '/dictionary') };
      default: throw new Error('未知菜单');
    }
  }, [scope, page]);
  // 保存后重新载入成员列表时保留刚操作的成员。
  const [lastMember, remember] = useState(account);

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
      if (path === '/grant' && body && 'account' in body) remember(String(body.account));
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
  if (data.management) return page === 'roles'
    ? <RoleManagement data={data.management} busy={busy} save={save} />
    : <MemberGrants data={data.management} account={lastMember} busy={busy} save={save} />;
  return <section className="ws-panel">
    {/* 后端已按组织和授权班级筛选，前端只展示标题、状态和日期。 */}
    {data.activities && <>
      <div className="ws-panel-title"><h2>组织活动 · 最近 100 条</h2></div>
      {!data.activities.length && <p>当前授权范围内暂无活动</p>}
      {data.activities.map(a => <div className="ws-list-item workspace-row" key={a.id}>
        <strong>{a.title}</strong><span>{activityStatusLabel(a)}</span><time>{a.created_at.slice(0, 10)}</time>
      </div>)}
    </>}
    {/* 概览只显示名称和成员数。具备概览权限不会自动获得花名册或重置密码功能。 */}
    {data.classes && <>
      <div className="ws-panel-title"><h2>班级概览</h2></div>
      {!data.classes.length && <p>当前授权范围内暂无班级</p>}
      {data.classes.map(c => <div className="ws-list-item workspace-row" key={c.id}>
        <strong>{c.name}</strong><span>{c.member_count} 名成员</span>
      </div>)}
    </>}
  </section>;
}

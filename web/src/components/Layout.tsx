/**
 * 工作台布局组件
 * 对应旧 frontend 中各页面共用的侧边栏壳（ws-shell / ws-sidebar / ws-nav）。
 */
import { Suspense, useEffect, useState, type ReactNode } from 'react';
import { NavLink, Outlet, useLocation, useMatch, useNavigate } from 'react-router-dom';
import { api, useApi } from '../lib/api';
import type { Scope } from '../features/account/Workspace';
import { useAuth } from '../lib/auth';
import { passwordChangeRequired } from '../lib/auth-policy';
import '../styles/navigation.css';
import ValleyIcon from './ValleyIcon';
import WorkspacePet from './WorkspacePet';
import { CharacterSprite, storedAppearance } from './ValleyCharacterEditor';

// 设置是强制改密期间必须保留的入口，也是导航接口暂时不可用时的最小回退。
const settingsItem = { to: '/settings', label: '设置', icon: '⚙' };
// menus 用于整个侧栏，scopes 给工作台提供分组织的角色、权限和可见页签。
type Navigation = { menus: typeof settingsItem[]; scopes: Scope[] };

// 分组只整理后端允许的菜单，未授权项目不会生成链接。新增的未知路由仍会显示在顶层。
const sections = [
  { id: 'tasks', title: '活动与作业', icon: '▤', paths: ['/activity', '/my-tasks', '/assignments', '/activity-tasks', '/participation', '/discover', '/favorites'] },
  { id: 'class', title: '班级事务', icon: '◉', paths: ['/members', '/chat', '/my-notifications', '/workspace'] },
  { id: 'system', title: '系统管理', icon: '⚙', paths: ['/logs', '/settings'] },
];

function SidebarMenu({ items }: { items: Navigation['menus'] }) {
  const { account } = useAuth();
  const storageKey = 'sidebar:expanded:' + account?.id;
  const { pathname, search } = useLocation();
  // 学生的两个历史入口共用我的任务页面，根据当前页签选中正确的子菜单。
  const route = pathname === '/my-tasks' && !items.some(item => item.to === '/my-tasks')
    ? new URLSearchParams(search).get('tab') === 'activities' ? '/activity-tasks' : '/assignments'
    : '/' + pathname.split('/')[1];
  const current = sections.find(section => section.paths.includes(route))?.id;
  const [expanded, setExpanded] = useState<string[]>(() => {
    let saved: string[] = [];
    try { saved = sessionStorage.getItem(storageKey)?.split(',') ?? []; }
    catch { /* 浏览器禁用存储时仍可展开多个分组。 */ }
    return sections.map(s => s.id).filter(id => id === current || saved.includes(id));
  });
  // 跳转时展开目标分组，保留用户已经打开的其他分组。
  useEffect(() => {
    if (current) setExpanded(ids => ids.includes(current) ? ids : [...ids, current]);
  }, [current, route]);
  useEffect(() => {
    try { sessionStorage.setItem(storageKey, expanded.join(',')); }
    catch { /* 仅在当前组件中保留状态。 */ }
  }, [storageKey, expanded]);

  function link(item: typeof settingsItem, nested = false) {
    return <NavLink key={item.to} to={item.to} className={() => route === item.to ? 'active' : ''}
      aria-current={route === item.to ? 'page' : undefined}>
      {!nested && <span><ValleyIcon glyph={item.icon} /></span>}{item.label}
    </NavLink>;
  }

  // 只剩一个入口时直接显示，强制改密用户可以直接进入设置。
  const rendered = new Set<string>();
  return <>{items.map(item => {
    const group = sections.find(section => section.paths.includes(item.to));
    if (!group) return link(item);
    if (rendered.has(group.id)) return null;
    rendered.add(group.id);
    const children = group.paths.flatMap(path => items.filter(child => child.to === path));
    if (children.length === 1) return link(children[0]);
    const open = expanded.includes(group.id);
    return <div className="nav-section" key={group.id}>
      <button type="button" className="nav-heading" aria-expanded={open} aria-controls={'nav-' + group.id}
        onClick={() => setExpanded(ids => ids.includes(group.id)
          ? ids.filter(id => id !== group.id) : [...ids, group.id])}>
        <ValleyIcon glyph={group.icon} />{group.title}<i aria-hidden="true" />
      </button>
      <div id={'nav-' + group.id} className="nav-children" hidden={!open}>
        {children.map(child => link(child, true))}
      </div>
    </div>;
  })}</>;
}

// 登录状态来自 AuthProvider，切换账号会触发下面的导航查询。
export default function Layout({ children }: { children?: ReactNode }) {
  const { account, logout } = useAuth();
  const navigate = useNavigate();
  const isChat = useMatch('/chat');
  const location = useLocation();
  // 编辑或提交时给表单让出空间，窄屏也不会被悬浮角色遮住。
  const editing = location.pathname === '/activity/new' || location.pathname === '/my-tasks'
    || location.pathname === '/assignments';
  // 基础角色决定首页跳转和身份文字，是否显示班委工作台由后端授权快照决定。
  const isManager = account?.role === 'manager';
  const mustChangePassword = passwordChangeRequired(account);
  // 强制改密时不调用受保护的工作台接口。账号对象变化或完成重新登录后，重新取菜单。
  const nav = useApi(async () => mustChangePassword ? null : api<Navigation>('/auth/workspace'), [account, mustChangePassword]);
  const navItems = nav.data?.menus ?? [settingsItem];
  // 头像按用户名区分，避免切换账号后继续显示上一个人的设置。
  const [appearance, setAppearance] = useState(() => storedAppearance(account?.username));

  // 监听头像编辑器发出的更新事件，卸载时移除监听，防止多次订阅。
  useEffect(() => {
    const update = () => setAppearance(storedAppearance(account?.username));
    update();
    window.addEventListener('activity:avatar-updated', update);
    return () => window.removeEventListener('activity:avatar-updated', update);
  }, [account?.username]);

  // 先执行服务器退出与本地状态清理，再跳回登录页面。
  const handleLogout = async () => {
    await logout();
    navigate('/login');
  };

  return (
    <div className="ws-shell">
      {/* 侧边栏 */}
      <aside className="ws-sidebar">
        <NavLink to={isManager ? '/analytics' : '/portal'} className="ws-logo">
          <i><img className="valley-brand-chicken" src="/assets/stardew/chicken.png" alt="" /></i>
          <span>
            <strong>活动管家</strong>
            <small>CLASS JOURNAL</small>
          </span>
        </NavLink>

        {/* 逐项使用服务端返回的路由、图标和标题。网络失败时保留重试入口，不自动展开全部菜单。 */}
        <nav className={!isManager ? 'ws-nav participant-nav' : 'ws-nav'} aria-label="工作台导航">
          {nav.error && <button className="ws-button light" onClick={nav.reload}>重新加载菜单</button>}
          <SidebarMenu key={account?.id} items={navItems} />
        </nav>

        {/* 侧栏装饰图的地址写在 stardew.css 的同名样式里。 */}
        <div className="valley-sidebar-farm" aria-hidden="true" />
        {/* 底部用户信息 */}
        <div className="ws-user">
          <NavLink className="ws-avatar" aria-label="头像设置" to={mustChangePassword ? '/settings' : '/settings?section=avatar'}>
            <CharacterSprite value={appearance} />
          </NavLink>
          <span>
            <strong>{account?.display_name || '未登录'}</strong>
            <small>{isManager ? '管理者' : '参与者'}</small>
          </span>
          <button
            className="ws-button light"
            style={{ marginLeft: 'auto', padding: '5px 9px', minHeight: '30px', fontSize: '12px' }}
            onClick={handleLogout}
          >
            退出
          </button>
        </div>
      </aside>

      {/* 主内容区 */}
      <main className="ws-main">
        <Suspense fallback={<div className="page-loading" role="status">页面加载中…</div>}>
          {children ?? <Outlet context={nav} />}
        </Suspense>
      </main>
      {!isChat && !editing && <WorkspacePet username={account?.username} displayName={account?.display_name} />}
    </div>
  );
}

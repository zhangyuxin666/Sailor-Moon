/**
 * 工作台布局组件
 * 对应旧 frontend 中各页面共用的侧边栏壳（ws-shell / ws-sidebar / ws-nav）。
 */
import { useEffect, useState } from 'react';
import { NavLink, Outlet, useNavigate } from 'react-router-dom';
import { useAuth } from '../lib/auth';
import { passwordChangeRequired } from '../lib/auth-policy';
import ValleyIcon from './ValleyIcon';
import WorkspacePet from './WorkspacePet';
import { CharacterSprite, storedAppearance } from './ValleyCharacterEditor';

const settingsItem = { to: '/settings', label: '设置', icon: '⚙' };
<<<<<<< Updated upstream
const managerNav = [
  { to: '/analytics', label: '总览', icon: '◈' },
  { to: '/activity', label: '任务管理', icon: '▣' },
  { to: '/members', label: '班级管理', icon: '◉' },
  settingsItem,
];
const participantNav = [
  { to: '/portal', label: '总览', icon: '◈' },
  { to: '/assignments', label: '作业与待办', icon: '▤' },
  { to: '/activity-tasks', label: '活动任务', icon: '▣' },
  { to: '/my-notifications', label: '变更通知', icon: '☰' },
  { to: '/favorites', label: '我的收藏', icon: '✦' },
  { to: '/participation', label: '签到与反馈', icon: '✓' },
  settingsItem,
];

export default function Layout() {
=======
// menus 用于整个侧栏，scopes 给工作台提供分组织的角色、权限和可见页签。
type Navigation = { menus: typeof settingsItem[]; scopes: Scope[] };

// 分组只整理后端允许的菜单，未授权项目不会生成链接。新增的未知路由仍会显示在顶层。
// 仅排列当前账号可见的菜单。首页为两种身份共用的路由。
const menuOrder = ['/portal', '/my-tasks', '/discover', '/activity', '/assignments', '/chat',
  '/participation', '/my-notifications', '/members', '/favorites', '/workspace', '/analytics', '/settings', '/logs'];
const labels: Record<string, string> = {
  '/portal': '首页', '/analytics': '数据统计', '/my-notifications': '消息通知',
  '/chat': '班级群聊', '/workspace': '教务管理', '/logs': '操作日志',
};

function SidebarMenu({ items }: { items: Navigation['menus'] }) {
  const { pathname, search } = useLocation();
  const [open, setOpen] = useState(false);
  useEffect(() => setOpen(false), [pathname, search]);
  // 保留原始菜单供教务页判断管理权限，只合并侧栏入口。
  const hasWorkspace = items.some(item => item.to === '/workspace');
  const links = items.filter(item => item.to !== '/search' && !(hasWorkspace && item.to === '/members'));
  if (links.some(item => item.to === '/analytics') && !links.some(item => item.to === '/portal')) {
    links.push({ to: '/portal', label: '首页', icon: '◈' });
  }
  const rank = (path: string) => menuOrder.includes(path) ? menuOrder.indexOf(path) : menuOrder.length;
  links.sort((a, b) => rank(a.to) - rank(b.to));
  const link = (item: typeof settingsItem) => (
    <NavLink key={item.to} to={item.to} onClick={() => setOpen(false)}
      className={({ isActive }) => isActive || (item.to === '/workspace' && pathname === '/members') ? 'active' : undefined}>
      <span><ValleyIcon glyph={item.icon} /></span>{labels[item.to] ?? item.label}
    </NavLink>
  );
  const extra = links.slice(4);
  return <>
    {links.slice(0, 4).map(link)}
    {extra.length > 0 && <>
      <button type="button" className="nav-more" aria-controls="more-links" aria-expanded={open}
        onClick={() => setOpen(value => !value)}>{open ? '收起' : '更多'}</button>
      <div className="nav-extra" id="more-links" data-open={open}>{extra.map(link)}</div>
    </>}
  </>;
}

export default function Layout({ children }: { children?: ReactNode }) {
>>>>>>> Stashed changes
  const { account, logout } = useAuth();
  const navigate = useNavigate();
  const isManager = account?.role === 'manager';
  const mustChangePassword = passwordChangeRequired(account);
  const navItems = mustChangePassword ? [settingsItem] : isManager ? managerNav : participantNav;
  const [appearance, setAppearance] = useState(() => storedAppearance(account?.username));

  useEffect(() => {
    const update = () => setAppearance(storedAppearance(account?.username));
    update();
    window.addEventListener('activity:avatar-updated', update);
    return () => window.removeEventListener('activity:avatar-updated', update);
  }, [account?.username]);

  const handleLogout = async () => {
    await logout();
    navigate('/login');
  };

  return (
    <div className="ws-shell">
      {/* 侧边栏 */}
      <aside className="ws-sidebar">
        <NavLink to={mustChangePassword ? '/settings' : '/portal'} className="ws-logo">
          <i><img className="valley-brand-chicken" src="/assets/stardew/chicken.png" alt="" /></i>
          <span>
            <strong>活动管家</strong>

          </span>
        </NavLink>

<<<<<<< Updated upstream
        <nav className={navItems === participantNav ? 'ws-nav participant-nav' : 'ws-nav'} aria-label="工作台导航">
          {navItems.map((item) => (
            <NavLink key={item.to} to={item.to}>
              <span><ValleyIcon glyph={item.icon} /></span>
              {item.label}
            </NavLink>
          ))}
=======
        {navItems.some(item => item.to === '/search') &&
          <NavLink className="journal-search" to="/search">⌕ 搜索</NavLink>}
        <nav className={!isManager ? 'ws-nav participant-nav' : 'ws-nav'} aria-label="工作台导航">
          {nav.error && <button className="ws-button light" onClick={nav.reload}>重新加载菜单</button>}
          <SidebarMenu key={account?.id} items={navItems} />
>>>>>>> Stashed changes
        </nav>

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
            style={{ marginLeft: 'auto', padding: '5px 9px', minHeight: '28px', fontSize: '9px' }}
            onClick={handleLogout}
          >
            退出
          </button>
        </div>
      </aside>

      {/* 主内容区 */}
      <main className="ws-main">
        <div className="valley-workspace-bar">
          <span><img src="/assets/stardew/chicken.png" alt="" />今天也有新的收获</span>
        </div>
        <Outlet />
      </main>
      <WorkspacePet username={account?.username} displayName={account?.display_name} />
    </div>
  );
}

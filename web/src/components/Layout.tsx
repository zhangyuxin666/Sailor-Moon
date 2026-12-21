/**
 * 工作台布局组件
 * 对应旧 frontend 中各页面共用的侧边栏壳（ws-shell / ws-sidebar / ws-nav）。
 */
import { Suspense, type ReactNode } from 'react';
import { NavLink, Outlet, useLocation, useMatch, useNavigate } from 'react-router-dom';
import { NotificationFeed, useWorkspaceNavigation } from '../lib/useWorkspaceNavigation';
import { useAuth } from '../lib/auth';
import { passwordChangeRequired } from '../lib/auth-policy';
import '../styles/navigation.css';
import { journalSections, type Section } from '../lib/journal-nav';
import ValleyIcon from './ValleyIcon';
import WorkspacePet from './WorkspacePet';
import { CharacterSprite } from './ValleyCharacterEditor';

// 设置是强制改密期间必须保留的入口，也是导航接口暂时不可用时的最小回退。
const settingsItem = { to: '/settings', label: '设置', icon: '⚙' };
function SidebarMenu({ sections }: { sections: Section[] }) {
  return <>{sections.map(({ title, entries, selected }) => (
    <NavLink key={entries[0].to} to={entries[0].to} className={selected ? 'active' : ''}>
      <span><ValleyIcon glyph={entries[0].icon} /></span>{title}
    </NavLink>
  ))}</>;
}

function SectionTabs({ section }: { section?: Section }) {
  if (!section || section.entries.length < 2) return null;
  return <nav className="journal-tabs" aria-label={section.title}>
    {section.entries.map(item => <NavLink key={item.to} to={item.to}>{item.label}</NavLink>)}
  </nav>;
}

export default function Layout({ children }: { children?: ReactNode }) {
  const { account, expired, logout } = useAuth();
  const navigate = useNavigate();
  const isChat = useMatch('/chat');
  const location = useLocation();
  // 编辑或提交时给表单让出空间，窄屏也不会被悬浮角色遮住。
  const editing = location.pathname === '/activity/new' || location.pathname === '/my-tasks'
    || ['/assignments', '/workspace', '/members', '/settings', '/agent', '/knowledge'].includes(location.pathname);
  // 基础角色决定首页跳转和身份文字，是否显示班委工作台由后端授权快照决定。
  const isManager = account?.role === 'manager';
  const managerHome = isManager && location.pathname === '/portal';
  const mustChangePassword = passwordChangeRequired(account);
  const { nav, feed } = useWorkspaceNavigation(account?.id, !mustChangePassword && !expired);
  const navItems = nav.data?.menus ?? [settingsItem];
  const focusedEditor = location.pathname === '/activity/new'
    || (location.pathname === '/assignments' && new URLSearchParams(location.search).get('new') === '1')
    || (location.pathname === '/settings' && new URLSearchParams(location.search).get('section') === 'avatar');
  const sections = journalSections(navItems, location.pathname, isManager);
  const appearance = account?.appearance_index ?? 0;

  // 先执行服务器退出与本地状态清理，再跳回登录页面。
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

        {navItems.some(item => item.to === '/search') &&
          <NavLink className="journal-search" to="/search">⌕ 搜索</NavLink>}
        <nav className={!isManager ? 'ws-nav participant-nav' : 'ws-nav'} aria-label="工作台导航" style={{ '--sections': sections.length } as React.CSSProperties}>
          {nav.error && <button className="ws-button light" onClick={nav.reload}>重新加载菜单</button>}
          <SidebarMenu sections={sections} />
        </nav>

        {/* 侧栏装饰图的地址写在 stardew.css 的同名样式里。 */}
        <div className="valley-sidebar-farm" aria-hidden="true" />
        {/* 底部用户信息 */}
        <div className="ws-user">
          <NavLink className="ws-avatar" aria-label="角色档案" to={mustChangePassword ? '/settings' : '/settings?section=avatar'}>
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
        {!focusedEditor && <SectionTabs section={sections.find(section => section.selected)} />}
        <Suspense fallback={<div className="page-loading" role="status">页面加载中…</div>}>
          <NotificationFeed.Provider value={feed}>
            {children ?? <Outlet context={nav} />}
          </NotificationFeed.Provider>
        </Suspense>
      </main>
      {!isChat && !editing && !managerHome && <WorkspacePet appearance={appearance} username={account?.username} displayName={account?.display_name} />}
    </div>
  );
}

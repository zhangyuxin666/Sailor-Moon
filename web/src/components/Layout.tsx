/**
 * 工作台布局组件
 * 对应旧 frontend 中各页面共用的侧边栏壳（ws-shell / ws-sidebar / ws-nav）。
 */
import { Suspense, useEffect, useState } from 'react';
import { NavLink, Outlet, useMatch, useNavigate } from 'react-router-dom';
import { api, useApi } from '../lib/api';
import type { Scope } from '../features/account/Workspace';
import { useAuth } from '../lib/auth';
import { passwordChangeRequired } from '../lib/auth-policy';
import ValleyIcon from './ValleyIcon';
import WorkspacePet from './WorkspacePet';
import { CharacterSprite, storedAppearance } from './ValleyCharacterEditor';

const settingsItem = { to: '/settings', label: '设置', icon: '⚙' };
const chatItem = { to: '/chat', label: '班级群聊', icon: '◉' };
const managerNav = [
  { to: '/analytics', label: '总览', icon: '◈' },
  { to: '/activity', label: '任务管理', icon: '▣' },
  { to: '/search', label: '全局搜索', icon: '⌕' },
  { to: '/logs', label: '日志中心', icon: '≣' },
  { to: '/members', label: '班级管理', icon: '◉' },
  chatItem,
  settingsItem,
];
const participantNav = [
  { to: '/portal', label: '总览', icon: '◈' },
  { to: '/my-tasks', label: '我的任务', icon: '▤' },
  { to: '/discover', label: '发现活动', icon: '✧' },
  { to: '/my-notifications', label: '变更通知', icon: '☰' },
  { to: '/favorites', label: '我的收藏', icon: '✦' },
  { to: '/participation', label: '签到与反馈', icon: '✓' },
  chatItem,
  settingsItem,
];
type Navigation = { menus: typeof settingsItem[]; scopes: Scope[] };

export default function Layout() {
  const { account, logout } = useAuth();
  const navigate = useNavigate();
  const isChat = useMatch('/chat');
  const isManager = account?.role === 'manager';
  const mustChangePassword = passwordChangeRequired(account);
  const nav = useApi(async () => mustChangePassword ? null : api<Navigation>('/auth/workspace'), [account, mustChangePassword]);
  const navItems = nav.data?.menus ?? [settingsItem];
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
        <NavLink to={isManager ? '/analytics' : '/portal'} className="ws-logo">
          <i><img className="valley-brand-chicken" src="/assets/stardew/chicken.png" alt="" /></i>
          <span>
            <strong>活动管家</strong>
            <small>CLASS JOURNAL</small>
          </span>
        </NavLink>

        <nav className={!isManager ? 'ws-nav participant-nav' : 'ws-nav'} aria-label="工作台导航">
          {nav.error && <button className="ws-button light" onClick={nav.reload}>重新加载菜单</button>}
          {navItems.map((item) => (
            <NavLink key={item.to} to={item.to}>
              <span><ValleyIcon glyph={item.icon} /></span>
              {item.label}
            </NavLink>
          ))}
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
          <Outlet context={nav} />
        </Suspense>
      </main>
      {!isChat && <WorkspacePet username={account?.username} displayName={account?.display_name} />}
    </div>
  );
}

/**
 * 应用路由配置
 * SPA 覆盖全部页面：
 * - /login（公开）
 * - /privacy（公开）
 * - /forms/:id（公开报名）
 * - /portal、/assignments、/settings（需登录）
 * - /members、/activity、/activity/:id（需管理者）
 * - / 重定向到 /portal（已登录）或 /login（未登录）
 */
import { lazy } from 'react';
import { Routes, Route, Navigate, Outlet, useOutletContext, useSearchParams } from 'react-router-dom';
import Layout from './components/Layout';
import { useAuth } from './lib/auth';
import { RequireAuth, RequireManager } from './components/ProtectedRoute';

// React 第一次显示对应路由时，才运行 import() 加载该页面的代码。
// 路由组件按需加载，减少首次打开登录页时下载的业务代码。安全限制仍由后端接口独立执行。
const Login = lazy(() => import('./features/account/Login'));
const Portal = lazy(() => import('./features/dashboard/Portal'));
const PublicForm = lazy(() => import('./features/activity/PublicForm'));
const Privacy = lazy(() => import('./features/account/Privacy'));
const Assignments = lazy(() => import('./features/classroom/Assignments'));
const MyTasks = lazy(() => import('./features/classroom/MyTasks'));
const Discover = lazy(() => import('./features/activity/Discover'));
const Files = lazy(() => import('./features/dashboard/Files'));
const Notifications = lazy(() => import('./features/dashboard/Notifications'));
const Favorites = lazy(() => import('./features/dashboard/Favorites'));
const Members = lazy(() => import('./features/classroom/Members'));
const Workspace = lazy(() => import('./features/account/Workspace'));
const Settings = lazy(() => import('./features/account/Settings'));
const ActivityList = lazy(() => import('./features/activity/ActivityList'));
const ActivityDetail = lazy(() => import('./features/activity/ActivityDetail'));
const ActivityEditor = lazy(() => import('./features/activity/ActivityEditor'));
const Knowledge = lazy(() => import('./features/knowledge/Knowledge'));
const Participation = lazy(() => import('./features/activity/Participation'));
const Templates = lazy(() => import('./features/knowledge/Templates'));
const ClassChat = lazy(() => import('./features/activity/ClassChat'));
const SearchAccess = lazy(() => import('./features/search/SearchAccess'));
const Logs = lazy(() => import('./features/dashboard/Logs'));

// 共用布局，切换活动和作业时保留侧栏及授权数据。
function ManagerPages() {
  const navigation = useOutletContext();
  return <RequireManager><Outlet context={navigation} /></RequireManager>;
}

// 参与者专属页面只渲染对应账号的子路由，其他身份跳回管理者总览。
function ParticipantPages() {
  const { account } = useAuth();
  return account?.role === 'participant' ? <Outlet /> : <Navigate to="/portal" replace />;
}

// 将旧作业与活动任务链接转成统一任务页的页签参数，兼容后端旧菜单地址。
function LegacyTaskLink({ tab }: { tab: 'assignments' | 'activities' }) {
  const [params] = useSearchParams();
  const next = new URLSearchParams(params); next.set('tab', tab);
  return <Navigate to={`/my-tasks?${next.toString()}`} replace />;
}

// 已收藏的旧草案链接仍可继续编辑，普通旧入口直接回活动列表。
function LegacyDraftLink() {
  const [params] = useSearchParams();
  const id = params.get('draft');
  return <Navigate replace to={id ? '/activity/new?draft=' + encodeURIComponent(id) : '/activity'} />;
}

// 管理者继续使用原作业页面，参与者由兼容路由进入个人任务。
function AssignmentsPage() {
  const { account } = useAuth();
  return account?.role === 'participant' ? <LegacyTaskLink tab="assignments" /> : <Assignments />;
}

// 先按是否需要登录划分路由，再在受保护页面中校验基础角色。
export default function App() {
  return (
    <Routes>
      {/* 公开页面 */}
      <Route path="/login" element={<Login />} />
      <Route path="/privacy" element={<Privacy />} />
      <Route path="/forms/:id" element={<PublicForm />} />
      <Route path="/search" element={<SearchAccess />} />

      {/* 需登录的工作台页面（共用 Layout 侧边栏） */}
      <Route element={<RequireAuth><Layout /></RequireAuth>}>
        <Route path="/portal" element={<Portal />} />
        <Route path="/chat" element={<ClassChat />} />
        <Route path="/assignments" element={<AssignmentsPage />} />
        <Route path="/my-notifications" element={<Notifications standalone />} />
        <Route path="/participation" element={<Participation />} />
        {/* 两种基础角色都可能使用工作台，所以此处要求登录。可见页签由组织授权快照进一步决定。 */}
        <Route path="/workspace" element={<Workspace />} />
        <Route path="/settings" element={<Settings />} />
        <Route path="/my-files" element={<Files />} />
        {/* 参与者专有页面通过嵌套路由统一检查，班委的附加权限不会改变基础角色。 */}
        <Route element={<ParticipantPages />}>
          <Route path="/discover" element={<Discover />} />
          <Route path="/my-tasks" element={<MyTasks />} />
          <Route path="/activity-tasks" element={<LegacyTaskLink tab="activities" />} />
          <Route path="/favorites" element={<Favorites />} />
        </Route>
        <Route element={<ManagerPages />}>
          <Route path="/agent" element={<LegacyDraftLink />} />
          <Route path="/knowledge" element={<Knowledge />} />
          <Route path="/logs" element={<Logs />} />
          <Route path="/templates" element={<Templates />} />
          <Route path="/members" element={<Members />} />
          <Route path="/activity" element={<ActivityList />} />
          <Route path="/activity/new" element={<ActivityEditor />} />
          <Route path="/activity/:id" element={<ActivityDetail />} />
          <Route path="/analytics" element={<Navigate to="/portal" replace />} />
        </Route>
      </Route>

      {/* 根路径重定向 */}
      <Route path="/" element={<Navigate to="/portal" replace />} />

      {/* 404 兜底 */}
      <Route path="*" element={<Navigate to="/portal" replace />} />
    </Routes>
  );
}

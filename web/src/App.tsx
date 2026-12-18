/**
 * 应用路由配置
 * SPA 覆盖全部页面：
 * - /login（公开）
 * - /privacy（公开）
 * - /forms/:id（公开报名）
 * - /portal、/assignments、/settings（需登录）
 * - /agent、/members、/activity、/activity/:id（需管理者）
 * - / 重定向到 /portal（已登录）或 /login（未登录）
 */
import { lazy } from 'react';
import { Routes, Route, Navigate, Outlet, useSearchParams } from 'react-router-dom';
import Layout from './components/Layout';
import { useAuth } from './lib/auth';
import { RequireAuth, RequireManager } from './components/ProtectedRoute';

// React 第一次显示对应路由时，才运行 import() 加载该页面的代码。
const Login = lazy(() => import('./features/account/Login'));
const Portal = lazy(() => import('./features/dashboard/Portal'));
const PublicForm = lazy(() => import('./features/activity/PublicForm'));
const Privacy = lazy(() => import('./features/account/Privacy'));
const Agent = lazy(() => import('./features/activity/Agent'));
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
const Analytics = lazy(() => import('./features/dashboard/Analytics'));
const ClassChat = lazy(() => import('./features/activity/ClassChat'));
const GlobalSearch = lazy(() => import('./features/search/GlobalSearch'));
const Logs = lazy(() => import('./features/dashboard/Logs'));

function Overview() {
  const { account } = useAuth();
  return account?.role === 'manager' ? <Navigate to="/analytics" replace /> : <Portal />;
}

function ParticipantPages() {
  const { account } = useAuth();
  return account?.role === 'participant' ? <Outlet /> : <Navigate to="/analytics" replace />;
}

function LegacyTaskLink({ tab }: { tab: 'assignments' | 'activities' }) {
  const [params] = useSearchParams();
  const next = new URLSearchParams(params); next.set('tab', tab);
  return <Navigate to={`/my-tasks?${next.toString()}`} replace />;
}

function AssignmentsPage() {
  const { account } = useAuth();
  return account?.role === 'participant' ? <LegacyTaskLink tab="assignments" /> : <Assignments />;
}

export default function App() {
  return (
    <Routes>
      {/* 公开页面 */}
      <Route path="/login" element={<Login />} />
      <Route path="/privacy" element={<Privacy />} />
      <Route path="/forms/:id" element={<PublicForm />} />

      {/* 需登录的工作台页面（共用 Layout 侧边栏） */}
      <Route element={<RequireAuth><Layout /></RequireAuth>}>
        <Route path="/portal" element={<Overview />} />
        <Route path="/chat" element={<ClassChat />} />
        <Route path="/assignments" element={<AssignmentsPage />} />
        <Route path="/participation" element={<Participation />} />
        <Route path="/workspace" element={<Workspace />} />
        <Route path="/settings" element={<Settings />} />
        <Route path="/my-files" element={<Files />} />
        <Route element={<ParticipantPages />}>
          <Route path="/discover" element={<Discover />} />
          <Route path="/my-tasks" element={<MyTasks />} />
          <Route path="/activity-tasks" element={<LegacyTaskLink tab="activities" />} />
          <Route path="/my-notifications" element={<Notifications standalone />} />
          <Route path="/favorites" element={<Favorites />} />
        </Route>
      </Route>

      {/* 需管理者的页面 */}
      <Route element={<RequireManager><Layout /></RequireManager>}>
        <Route path="/agent" element={<Agent />} />
        <Route path="/knowledge" element={<Knowledge />} />
        <Route path="/search" element={<GlobalSearch />} />
        <Route path="/logs" element={<Logs />} />
        <Route path="/templates" element={<Templates />} />
        <Route path="/members" element={<Members />} />
        <Route path="/activity" element={<ActivityList />} />
        <Route path="/activity/new" element={<ActivityEditor />} />
        <Route path="/activity/:id" element={<ActivityDetail />} />
        <Route path="/analytics" element={<Analytics />} />
      </Route>

      {/* 根路径重定向 */}
      <Route path="/" element={<Navigate to="/portal" replace />} />

      {/* 404 兜底 */}
      <Route path="*" element={<Navigate to="/portal" replace />} />
    </Routes>
  );
}

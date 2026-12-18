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
import { Routes, Route, Navigate, Outlet, useSearchParams } from 'react-router-dom';
import Layout from './components/Layout';
import { useAuth } from './lib/auth';
import { RequireAuth, RequireManager } from './components/ProtectedRoute';
import Login from './features/account/Login';
import Portal from './features/dashboard/Portal';
import Agent from './features/activity/Agent';
import Assignments from './features/classroom/Assignments';
import MyTasks from './features/classroom/MyTasks';
import Notifications from './features/dashboard/Notifications';
import Favorites from './features/dashboard/Favorites';
import Discover from './features/activity/Discover';
import Members from './features/classroom/Members';
import Settings from './features/account/Settings';
import ActivityList from './features/activity/ActivityList';
import ActivityDetail from './features/activity/ActivityDetail';
import ActivityEditor from './features/activity/ActivityEditor';
import PublicForm from './features/activity/PublicForm';
import Privacy from './features/account/Privacy';
import Knowledge from './features/knowledge/Knowledge';
import Participation from './features/activity/Participation';
import Templates from './features/knowledge/Templates';
import Analytics from './features/dashboard/Analytics';
import Files from './features/dashboard/Files';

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
        <Route path="/assignments" element={<AssignmentsPage />} />
        <Route path="/participation" element={<Participation />} />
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

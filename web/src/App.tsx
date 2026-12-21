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
import { Routes, Route, Navigate, Outlet } from 'react-router-dom';
import Layout from './components/Layout';
import { useAuth } from './lib/auth';
import { RequireAuth, RequireManager } from './components/ProtectedRoute';
import Login from './features/account/Login';
import Portal from './features/dashboard/Portal';
import Agent from './features/activity/Agent';
import Assignments from './features/classroom/Assignments';
import ParticipantTasks from './features/classroom/ParticipantTasks';
import Notifications from './features/dashboard/Notifications';
import Favorites from './features/dashboard/Favorites';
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

<<<<<<< Updated upstream
function Overview() {
  const { account } = useAuth();
  return account?.role === 'manager' ? <Navigate to="/analytics" replace /> : <Portal />;
}

=======
// React 第一次显示对应路由时，才运行 import() 加载该页面的代码。
// 路由组件按需加载，减少首次打开登录页时下载的业务代码。安全限制仍由后端接口独立执行。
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
const SearchAccess = lazy(() => import('./features/search/SearchAccess'));
const Logs = lazy(() => import('./features/dashboard/Logs'));

// 参与者专属页面只渲染对应账号的子路由，其他身份跳回管理者总览。
>>>>>>> Stashed changes
function ParticipantPages() {
  const { account } = useAuth();
  return account?.role === 'participant' ? <Outlet /> : <Navigate to="/portal" replace />;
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
<<<<<<< Updated upstream
        <Route path="/portal" element={<Overview />} />
        <Route path="/assignments" element={<Assignments />} />
=======
        <Route path="/portal" element={<Portal />} />
        <Route path="/chat" element={<ClassChat />} />
        <Route path="/assignments" element={<AssignmentsPage />} />
        <Route path="/my-notifications" element={<Notifications standalone />} />
>>>>>>> Stashed changes
        <Route path="/participation" element={<Participation />} />
        <Route path="/settings" element={<Settings />} />
        <Route element={<ParticipantPages />}>
          <Route path="/activity-tasks" element={<ParticipantTasks />} />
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

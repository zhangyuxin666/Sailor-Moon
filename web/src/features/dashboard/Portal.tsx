import { Link, useLocation, useNavigate } from 'react-router-dom';
import { useAuth } from '../../lib/auth';
import { useVisibleFeed } from '../../lib/useVisibleFeed';
import { formatDate } from '../../lib/utils';
import type { DashboardData, DraftListResponse, ActivityListResponse } from '../../types';
import DataState from '../../components/DataState';
import WorkspacePet from '../../components/WorkspacePet';
import PersonalDashboard from './PersonalDashboard';
import Notifications from './Notifications';
import Analytics from './Analytics';
import './journal.css';

export default function Portal() {
  const { account } = useAuth();
  return account?.role === 'manager' ? <ManagerHome /> : <PersonalDashboard />;
}

function ManagerHome() {
  const { account, logout } = useAuth();
  const { hash } = useLocation();
  const navigate = useNavigate();
  const dashboard = useVisibleFeed<DashboardData>('/portal/dashboard', account?.id);
  const drafts = useVisibleFeed<DraftListResponse>('/agent/drafts/activities', account?.id);
  const recent = useVisibleFeed<ActivityListResponse>('/portal/activities', account?.id);
  const pending = (dashboard.data?.todos ?? []).filter(t => (t.total_count ?? 0) > (t.done_count ?? 0));
  const empty = dashboard.data?.classes?.length === 0;
  return <div className="journal-home">
    <header className="journal-card journal-head">
      <div className="manager-greeting">
        <WorkspacePet docked appearance={account?.appearance_index ?? 0} username={account?.username} displayName={account?.display_name} />
        <div><h1>你好，{account?.display_name}</h1>
          {dashboard.data && <p>{dashboard.data.classes?.length ?? 0} 个班级 · {pending.length} 份作业尚未收齐</p>}
        </div>
      </div>
      <div className="journal-actions">
        <Link className="ws-button" to="/activity/new">发布活动</Link>
        <Link className="ws-button" to="/assignments?new=1">布置作业</Link>
        <Link className="ws-button light" to="/members?new=1">创建班级</Link>
      </div>
    </header>
    {/^#join=[a-f0-9]{12}$/i.test(hash) && <section className="journal-card">
      <h2>班级邀请</h2>
      <p>当前登录的是管理者账号，请切换到参与者账号加入班级。</p>
      <button className="ws-button" onClick={async () => {
        await logout();
        navigate('/login?role=participant' + hash, { replace: true });
      }}>退出并切换账号</button>
    </section>}
    {empty && <div className="journal-card">先<Link to="/members?new=1">创建班级</Link>，再邀请学生加入，就可以布置作业和发布活动了。</div>}
    <Analytics />
    <div className="journal-columns">
      <section className="journal-card">
        <div className="personal-title"><h2>作业收集</h2><Link to="/assignments">全部作业 ›</Link></div>
        <DataState loading={!dashboard.data && dashboard.loading} error={dashboard.error} onRetry={dashboard.reload} />
        {dashboard.data && !pending.length && <p>目前没有待交作业。</p>}
        {pending.slice(0, 5).map(t => <Link key={t.id} className="personal-item" to={'/assignments?todo=' + encodeURIComponent(t.id)}>
          <span><strong>{t.title}</strong><small>{t.class_name} · {formatDate(t.deadline)} 截止</small></span>
          <span className="ws-tag amber">{(t.total_count ?? 0) - (t.done_count ?? 0)} 人未交</span>
        </Link>)}
      </section>
      <section className="journal-card">
        <div className="personal-title"><h2>活动草稿</h2><Link to="/activity?status=编辑中">全部草稿 ›</Link></div>
        <DataState loading={!drafts.data && drafts.loading} error={drafts.error} onRetry={drafts.reload} />
        {drafts.data && !drafts.data.drafts.length && <p>暂无草稿。</p>}
        {drafts.data?.drafts.slice(0, 3).map(d => <Link key={d.id} className="personal-item" to={'/activity/new?draft=' + encodeURIComponent(d.id)}>
          <strong>{d.title}</strong><span className="ws-tag">继续编辑 ›</span>
        </Link>)}
      </section>
      <section className="journal-card">
        <div className="personal-title"><h2>最近活动</h2><Link to="/activity">活动管理 ›</Link></div>
        <DataState loading={!recent.data && recent.loading} error={recent.error} onRetry={recent.reload} />
        {recent.data && !recent.data.activities.length && <p>暂无活动。</p>}
        {recent.data?.activities.slice(0, 4).map(a => <Link key={a.id} className="personal-item" to={'/activity/' + encodeURIComponent(a.id)}>
          <strong>{a.title}</strong><small>{formatDate(a.created_at)}</small>
        </Link>)}
      </section>
      <Notifications preview />
    </div>

  </div>;
}

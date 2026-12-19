import { Link, Navigate } from 'react-router-dom';
import Layout from '../../components/Layout';
import { useAuth } from '../../lib/auth';
import { passwordChangeRequired } from '../../lib/auth-policy';
import GlobalSearch from './GlobalSearch';

export default function SearchAccess() {
  const { account, loading } = useAuth();

  if (loading) return <div className="page-loading" role="status">正在加载搜索…</div>;
  if (passwordChangeRequired(account)) return <Navigate to="/settings" replace />;
  if (account) return <Layout><GlobalSearch /></Layout>;

  return (
    <div className="public-search-shell">
      <header className="public-search-topbar">
        <Link className="public-search-brand" to="/login">
          <strong>活动管家</strong>
          <small>游客搜索</small>
        </Link>
        <Link className="ws-button light" to="/login">登录</Link>
      </header>
      <main className="public-search-main">
        <GlobalSearch />
      </main>
    </div>
  );
}

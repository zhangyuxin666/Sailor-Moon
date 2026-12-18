/**
 * 设置页 /settings
 * 账号信息、修改密码、头像、隐私数据、退出登录、操作审计
 */
import { useState, type FormEvent } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { api, useApi } from '../../lib/api';
import { useAuth } from '../../lib/auth';
import { passwordChangeRequired } from '../../lib/auth-policy';
import { useToast } from '../../components/Toast';
import DataState from '../../components/DataState';
import PrivateContact from './PrivateContact';
import LoginMethodSettings from './LoginMethodSettings';
import ValleyCharacterEditor, { storedAppearance, type CharacterAppearance } from '../../components/ValleyCharacterEditor';
import { formatDate } from '../../lib/utils';
import type { AuditLogResponse } from '../../types';

function auditResult(detail?: string) {
  if (!detail) return '';
  try {
    const value = JSON.parse(detail)?.result;
    return value === 'success' ? '成功' : value === 'failure' ? '失败' : '';
  } catch { return ''; }
}

const settingsItems = [
  { key: 'account', label: '账号' }, { key: 'avatar', label: '头像' },
  { key: 'privacy', label: '隐私与数据' },
  { key: 'audit', label: '操作审计', managerOnly: true },
];

export default function Settings() {
  const { account, logout } = useAuth();
  const { showToast } = useToast();
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const isManager = account?.role === 'manager';
  const mustChangePassword = passwordChangeRequired(account);
  const items = settingsItems.filter((item) => !item.managerOnly || isManager);
  const section = mustChangePassword ? items[0] : items.find((item) => item.key === params.get('section'));
  const showAccount = section?.key === 'account';
  const showAudit = section?.key === 'audit';

  // 修改密码表单
  const [currentPassword, setCurrentPassword] = useState('');
  const [newPassword, setNewPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [changing, setChanging] = useState(false);
  const [loggingOut, setLoggingOut] = useState(false);

  // 操作审计（仅管理者发起请求）
  const { data: auditData, loading: auditLoading, error: auditError, reload: reloadAudit } = useApi<AuditLogResponse>(
    () =>
      showAudit
        ? api<AuditLogResponse>('/audit-logs?limit=50')
        : Promise.resolve({ logs: [] as AuditLogResponse['logs'] }),
    [showAudit],
  );

  async function handleChangePassword(e: FormEvent) {
    e.preventDefault();
    if (changing) return;
    if (newPassword.length < 8) {
      showToast('新密码至少 8 位', 'error');
      return;
    }
    if (newPassword !== confirmPassword) {
      showToast('两次输入的新密码不一致', 'error');
      return;
    }
    setChanging(true);
    try {
      await api('/auth/change-password', {
        method: 'POST',
        body: JSON.stringify({
          current_password: currentPassword,
          new_password: newPassword,
        }),
      });
      setCurrentPassword('');
      setNewPassword('');
      setConfirmPassword('');
      await logout();
      navigate('/login', { replace: true, state: { passwordChanged: true } });
    } catch (err) {
      showToast(err instanceof Error ? err.message : '修改失败', 'error');
    } finally {
      setChanging(false);
    }
  }

  async function handleLogout() {
    if (loggingOut || changing) return;
    setLoggingOut(true);
    try {
      await logout();
      navigate('/login', { replace: true });
    } catch (cause) {
      showToast(cause instanceof Error ? cause.message : '退出失败，请重试', 'error');
    } finally {
      setLoggingOut(false);
    }
  }

  if (!section) return <div className="workspace-page">
    <header className="ws-header workspace-heading"><h1>设置</h1></header>
    <section className="ws-panel" aria-label="设置选项">
      <div className="ws-list">{items.map((item) => <Link key={item.key} className="ws-list-item workspace-row settings-row" to={'/settings?section=' + item.key}>
        <span><strong>{item.label}</strong></span><b aria-hidden="true">›</b>
      </Link>)}</div>
    </section>
  </div>;

  return (
    <div className="workspace-page workspace-editor">
      {!mustChangePassword && <Link className="ws-button light workspace-back" to="/settings">‹ 返回设置</Link>}
      <header className="ws-header workspace-heading">
        <h1>{mustChangePassword ? '请先修改密码' : section.label}</h1>
      </header>

      {mustChangePassword && <p className="reason-box" role="status">修改密码前，仅可修改密码或退出账号。修改成功后请使用新密码重新登录。</p>}

      <div className="ws-grid">
        {/* 账号信息 + 修改密码 */}
        {showAccount && <section className="ws-panel">
          <div className="ws-panel-title">
            <div>
              <h2>账号信息</h2>
              <p>
                {account?.display_name} · {account?.username} · {account?.role === 'manager' ? '管理者' : '参与者'}
              </p>
            </div>
          </div>
          <form className="ws-form" onSubmit={handleChangePassword}>
            <label>
              当前密码
              <input
                type="password"
                required
                autoComplete="current-password"
                disabled={changing}
                value={currentPassword}
                onChange={(e) => setCurrentPassword(e.target.value)}
              />
            </label>
            <label>
              新密码
              <input
                type="password"
                minLength={8}
                required
                autoComplete="new-password"
                maxLength={128}
                disabled={changing}
                value={newPassword}
                onChange={(e) => setNewPassword(e.target.value)}
              />
            </label>
            <label>
              确认新密码
              <input
                type="password"
                minLength={8}
                required
                autoComplete="new-password"
                maxLength={128}
                disabled={changing}
                value={confirmPassword}
                onChange={(e) => setConfirmPassword(e.target.value)}
              />
            </label>
            <button className="ws-button" type="submit" disabled={changing}>
              {changing ? '提交中…' : '修改密码'}
            </button>
          </form>
        </section>}

        {showAccount && !mustChangePassword && <LoginMethodSettings />}
        {showAccount && !mustChangePassword && <PrivateContact />}

        {section.key === 'avatar' && account && <AvatarSettings key={account.username} username={account.username}
          name={account.display_name} role={isManager ? '管理者' : '参与者'} />}

        {/* 隐私与数据 */}
        {section.key === 'privacy' && <section className="ws-panel">
          <div className="ws-panel-title">
            <div>
              <h2>隐私与数据</h2>
              <p>查看政策并获取个人数据副本</p>
            </div>
          </div>
          <div className="ws-actions">
            <a className="ws-button light" href="/privacy" target="_blank" rel="noreferrer">
              隐私政策
            </a>
            <a className="ws-button light" href="/account/export">
              导出我的数据
            </a>
          </div>
        </section>}

        {/* 登录会话 */}
        {showAccount && <section className="ws-panel">
          <div className="ws-panel-title">
            <div>
              <h2>登录会话</h2>
              <p>在公共设备上使用后请退出</p>
            </div>
          </div>
          <button className="ws-button dark" disabled={loggingOut || changing} onClick={handleLogout}>
            {loggingOut ? '正在退出…' : '退出当前账号'}
          </button>
        </section>}
      </div>

      {/* 操作审计（仅管理者） */}
      {showAudit && (
        <section className="ws-panel" style={{ marginTop: 13 }}>
          <div className="ws-panel-title">
            <div>
              <h2>操作审计</h2>
              <p>最近 50 条关键管理操作</p>
            </div>
            <button className="ws-button light" disabled={auditLoading} onClick={reloadAudit}>
              刷新
            </button>
          </div>
          <DataState loading={auditLoading} error={auditError} onRetry={reloadAudit} loadingText="正在读取审计记录…" />
          {!auditLoading && !auditError && <div className="ws-list">
            {(auditData?.logs ?? []).length === 0 && (
              <div className="ws-empty">暂无审计记录</div>
            )}
            {(auditData?.logs ?? []).map((log, i) => (
              <div key={log.id ?? i} className="ws-list-item">
                <span className="ws-tag">{log.action}</span>
                <span>
                  <strong>{log.resource_type || '系统操作'} {auditResult(log.detail_json)}</strong>
                  <small>{log.resource_id || ''}</small>
                </span>
                <small>{formatDate(log.created_at)}</small>
              </div>
            ))}
          </div>}
        </section>
      )}
    </div>
  );
}

function AvatarSettings({ username, name, role }: { username: string; name: string; role: string }) {
  const { showToast } = useToast();
  const [appearance, setAppearance] = useState<CharacterAppearance>(() => storedAppearance(username));

  function save() {
    try {
      localStorage.setItem('valley-character:' + username, JSON.stringify(appearance));
      window.dispatchEvent(new Event('activity:avatar-updated'));
      showToast('头像已保存');
    } catch {
      showToast('浏览器无法保存头像', 'error');
    }
  }

  return <section className="ws-panel wide workspace-avatar-editor">
    <ValleyCharacterEditor value={appearance} onChange={setAppearance} name={name} role={role} showStorageNote={false} />
    <div className="workspace-submit"><button className="ws-button" type="button" onClick={save}>保存头像</button></div>
  </section>;
}

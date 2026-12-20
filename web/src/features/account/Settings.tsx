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

// 操作审计只读取 detail_json 中的固定结果码。旧记录缺少字段或格式异常时留空，不把原始详情直接渲染出来。
function auditResult(detail?: string) {
  if (!detail) return '';
  try {
    const value = JSON.parse(detail)?.result;
    return value === 'success' ? '成功' : value === 'failure' ? '失败' : '';
  } catch { return ''; }
}

// 设置目录用 managerOnly 标记仅供管理者查看的审计入口。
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
  // 先按基础角色过滤目录。强制改密时固定展示账号页，忽略 URL 中其他设置选项。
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
  // 仅在审计页面加载最近记录。普通账号即使手工修改查询参数，也不会通过这里加载管理者日志。
  const { data: auditData, loading: auditLoading, error: auditError, reload: reloadAudit } = useApi<AuditLogResponse>(
    () =>
      showAudit
        ? api<AuditLogResponse>('/audit-logs?limit=50')
        : Promise.resolve({ logs: [] as AuditLogResponse['logs'] }),
    [showAudit],
  );

  // 修改密码先检查重复提交、最小长度与两次输入一致性，原密码是否正确由服务器判断。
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
      // 只提交当前密码和新密码，目标账号由当前登录身份决定。
      await api('/auth/change-password', {
        method: 'POST',
        body: JSON.stringify({
          current_password: currentPassword,
          new_password: newPassword,
        }),
      });
      // 成功后清除输入，退出旧会话并跳转。登录页根据路由状态显示改密成功信息。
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

  // 主动退出与改密不能同时提交。退出完成后替换历史记录，减少回退到旧设置页的情况。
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

  // 没有指定设置项时显示当前角色有权使用的目录。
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

      {/* 强制改密期间给出受限原因。改密成功后当前 Cookie 失效，需要使用新密码重新登录。 */}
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
          {/* 表单中的旧密码用于身份核验，新密码用于生成新的加盐摘要，确认密码只用于前端比对。 */}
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

        {/* 账号完成强制改密后才挂载登录方式和紧急电话表单，后者只读取本人的脱敏数据。 */}
        {showAccount && !mustChangePassword && <LoginMethodSettings />}
        {showAccount && !mustChangePassword && <PrivateContact />}

        {/* 用用户名区分头像编辑器实例，避免账号切换后复用旧的外观编辑状态。 */}
        {section.key === 'avatar' && account && <AvatarSettings key={account.username} username={account.username}
          name={account.display_name} role={isManager ? '管理者' : '参与者'} />}

        {/* 隐私与数据 */}
        {/* 隐私页集中提供本人数据和协议相关入口。 */}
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
        {/* 退出按钮与上方的改密提交共用忙碌状态，避免重叠操作。 */}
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
      {/* 管理者可以主动刷新审计列表。记录按后端返回顺序展示，空列表和加载失败分别处理。 */}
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

// 头像外观按当前用户名读写本地偏好，与登录凭证和权限分开保存。
function AvatarSettings({ username, name, role }: { username: string; name: string; role: string }) {
  const { showToast } = useToast();
  const [appearance, setAppearance] = useState<CharacterAppearance>(() => storedAppearance(username));

  // 保存后通知 Layout 刷新头像，无需重新申请会话。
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

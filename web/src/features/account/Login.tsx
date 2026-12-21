// 展示登录和注册流程、登录方式切换。

import { useState, useEffect, type FormEvent } from 'react';
import { useNavigate, useLocation, Link } from 'react-router-dom';
import { api, useApi } from '../../lib/api';
import { useAuth } from '../../lib/auth';
import type { Account, AuthStatus } from '../../types';
import DataState from '../../components/DataState';
import { loginDestination, passwordChangeRequired } from '../../lib/auth-policy';
import ValleyCharacterEditor from '../../components/ValleyCharacterEditor';
import StardewLoginScene from './StardewLoginScene';
import LoginMethodPicker, { type LoginMethod } from './LoginMethodPicker';
import VerificationCodeForm from './VerificationCodeForm';
import type { LoginMethodAvailability } from '../../lib/login-methods';
import './login.css';

// 角色卡仅用于注册。登录后的真实身份来自后端，游客只查看演示数据。
type Role = 'manager' | 'participant';
const roles: { id: Role; name: string; description: string }[] = [
  { id: 'manager', name: '管理者', description: '建班、发活动和作业' },
  { id: 'participant', name: '参与者', description: '加入班级，提交作业' },
];

// 登录页处理首次初始化、普通注册和多种登录方式。成功后统一刷新认证上下文。
export default function Login() {
  const navigate = useNavigate();
  const location = useLocation();
  const { refresh } = useAuth();
  // initialized 表示数据库是否已存在账号，loading 表示状态请求尚未结束，二者不能混用。
  const [initialized, setInitialized] = useState(true);
  const [loading, setLoading] = useState(true);
  const [statusError, setStatusError] = useState('');
  const [attempt, setAttempt] = useState(0);
  const [error, setError] = useState('');
  const [submitting, setSubmitting] = useState(false);
  // 创建账号与登录共用表单。可用的额外登录方式由服务端配置决定。
  const [creating, setCreating] = useState(false);
  const [method, setMethod] = useState<LoginMethod>('password');
  const [resetting, setResetting] = useState(false);
  const [recovered, setRecovered] = useState(false);
  const { data: methods, loading: methodsLoading, error: methodsError, reload: reloadMethods } =
    useApi(() => api<LoginMethodAvailability>('/auth/login-methods'));
  const hash = location.hash || location.state?.from?.hash || '';
  const invite = /^#join=[a-f0-9]{12}$/i.test(hash) ? hash : '';
  const destination = loginDestination(location.state?.from, invite);
  const goToWorkspace = (account: Account) => {
    if (passwordChangeRequired(account)) {
      const { pathname, search, hash } = new URL(destination, window.location.origin);
      navigate('/settings', { replace: true, state: { from: { pathname, search, hash } } });
    } else navigate(destination, { replace: true });
  };
  const [role, setRole] = useState<Role>(invite || new URLSearchParams(location.search).get('role') === 'participant' ? 'participant' : 'manager');
  const [guestTour, setGuestTour] = useState(false);
  const [outfit, setOutfit] = useState(0);
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [displayName, setDisplayName] = useState('');
  const [organizationName, setOrganizationName] = useState('');
  const [acceptPrivacy, setAcceptPrivacy] = useState(false);
  // 只有已初始化、非新建账号等条件满足时才展示对应登录入口，防止首次建号流程混入其他方式。
  const newUser = creating || !initialized;
  function selectMethod(next: LoginMethod) {
    setMethod(next);
    setPassword('');
    setError('');
    setRecovered(false);
  }
  function switchRecovery(active: boolean) {
    setResetting(active);
    selectMethod(active ? (methods?.email && !methods.phone ? 'email' : 'phone') : 'password');
  }
  function switchMode(register: boolean) {
    if (creating === register) return;
    setCreating(register);
    selectMethod('password');
    setConfirmPassword('');
  }
  const passwordChanged = (location.state as { passwordChanged?: boolean } | null)?.passwordChanged === true;
  // 进入登录页先检查已有会话。已登录就按强制改密状态跳转；尚未初始化时引导创建首位管理者。
  useEffect(() => {
    let active = true;
    setLoading(true); setStatusError('');
    api<AuthStatus>('/auth/status').then(status => {
      // 路由离开后 active 为假，迟到的状态响应不能再次导航。
      if (!active) return;
      if (status.account) goToWorkspace(status.account);
      setInitialized(status.initialized);
      if (!status.initialized) { setCreating(true); setRole('manager'); }
    }).catch(e => { if (active) setStatusError(e.message); })
      .finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [navigate, attempt, destination]);

  // 拦截表单默认提交，避免浏览器刷新。提交中禁止重复发送登录或注册请求。
  const handleSubmit = async (event: FormEvent) => {
    event.preventDefault();
    if (submitting) return;
    setError('');
    if (newUser && password !== confirmPassword) { setError('两次输入的密码不一致'); return; }
    setSubmitting(true);
    try {
      // 基础登录只提交用户名和密码。新建账号才补充姓名、组织和同意协议等字段。
      const body: Record<string, unknown> = { username: username.trim(), password };
      if (newUser) Object.assign(body, { appearance_index: outfit, display_name: displayName.trim(), organization_name: organizationName.trim() || '我的山谷组织', accept_privacy: acceptPrivacy, role: initialized && invite ? 'participant' : role });
      // 根据初始化与注册状态选择请求入口，服务器成功响应时会写入会话 Cookie。
      const signedIn = await api<Account>(!initialized ? '/auth/bootstrap' : newUser ? '/auth/register' : '/auth/login', { method: 'POST', body: JSON.stringify(body) });
      // 重新读取当前身份后再跳转，首次使用临时密码时优先去设置页。
      await refresh();
      goToWorkspace(signedIn);
    } catch (e) { setError(e instanceof Error ? e.message : '登录失败，请重试'); }
    finally { setSubmitting(false); }
  };

  // 验证码登录成功后也要刷新账号状态，这样侧栏能加载正确的角色和可见菜单。
  async function finishCodeLogin(signedIn: Account) {
    await refresh();
    goToWorkspace(signedIn);
  }

  // 登录界面先区分加载、读取失败、游客体验和正常表单，避免未知状态下误提交。
  return <StardewLoginScene loading={loading}>
    {loading ? <p role="status">正在加载…</p>
      : statusError ? <DataState error={statusError} onRetry={() => setAttempt(v => v + 1)} />
      : guestTour ? <div className="valley-tour">
        <p className="portal-eyebrow">GUEST JOURNAL · 示例内容</p><h2 tabIndex={-1}>欢迎来到示例山谷</h2>
        <p>这里的活动与任务为演示内容。游客不访问真实班级数据，也不会创建账号。</p>
        <div className="valley-manual-grid"><article><h3>春日野餐</h3><p>周六 10:00 · 山谷草坪</p><p>准备野餐篮，和伙伴们一起出发。</p></article><article><h3>今日待办</h3><p>✓ 确定活动地点</p><p>□ 准备物料清单</p><p>□ 收集伙伴的报名信息</p></article></div>
        <Link className="valley-wood-button" to="/search">打开全局搜索</Link>
        <button className="valley-wood-button" onClick={() => { setGuestTour(false); setRole('participant'); switchMode(true); }}>注册 · 创建角色档案</button>
        <button className="valley-text-button" onClick={() => setGuestTour(false)}>返回登录</button>
      </div> : <>
        <header className="valley-character-heading">
          <h2 tabIndex={-1}><img src="/assets/stardew/chicken.png" alt="" />{newUser ? '建立你的山谷档案' : '活动管家'}</h2>
        </header>
        <div className="valley-character-layout profile-layout" data-creating={newUser}>
          <ValleyCharacterEditor value={outfit} onChange={setOutfit} previewOnly={!newUser} disabled={submitting}
            name={newUser ? displayName || username : '登录后使用账号保存的造型'}
            role={newUser ? (role === 'manager' ? '管理者' : '参与者') : ''} />
          <div className="valley-account-fields" data-resetting={resetting}>
            {newUser && initialized && <div className="valley-account-tabs" role="group" aria-label="账号操作">
              <button type="button" disabled={submitting} aria-pressed={!creating} onClick={() => switchMode(false)}>登录</button>
              <button type="button" disabled={submitting} aria-pressed={creating} onClick={() => switchMode(true)}>注册 · 创建角色档案</button>
            </div>}
            {newUser && initialized && !invite && <div className="valley-role-picker" role="group" aria-label="选择身份">
              {roles.map(item => <button type="button" key={item.id} aria-pressed={role === item.id} disabled={submitting} onClick={() => { setRole(item.id); setError(''); }}><strong>{item.name}</strong><small>{item.description}</small></button>)}
            </div>}
            {!newUser && <>
              <h3 className="login-welcome">{resetting ? '找回密码' : '欢迎回到山谷'}</h3>
              <LoginMethodPicker value={method} disabled={submitting} resetting={resetting}
                onChange={next => { if (method !== next) selectMethod(next); }} />
            </>}
            {invite && initialized && !resetting && <p className="valley-account-note">{newUser ? '将注册参与者账号，完成后请确认加入班级。' : '已收到班级邀请，请用参与者账号登录后确认加入。'}</p>}
            {!newUser && method === 'password' && (passwordChanged || recovered) &&
              <p className="login-success" role="status">密码已更新，请使用新密码登录。</p>}
            {!newUser && method !== 'password' && !methods?.[method] &&
              <div className="login-method-status" role="status">
                {methodsLoading ? '正在检查验证码服务…' : methodsError ? <>
                  <strong>暂时无法获取验证方式</strong>
                  <button className="ws-button light" type="button" onClick={reloadMethods}>重新加载</button>
                </> : <>
                  <strong>{method === 'phone' ? '短信' : '邮箱'}验证码服务暂未启用</strong>
                  {resetting
                    ? <p>{methods?.phone || methods?.email ? '请切换到另一种已绑定的验证方式。' : '若你是组织成员，请联系管理者重置密码。'}</p>
                    : <>
                      <p>服务启用后，可在「设置 → 账号」绑定{method === 'phone' ? '手机号' : '邮箱'}。</p>
                      <button className="ws-button light" type="button" onClick={() => selectMethod('password')}>使用密码登录</button>
                    </>}
                </>}
              </div>}
            {!newUser && (['phone', 'email'] as const).map(provider => methods?.[provider] &&
              <VerificationCodeForm key={provider + (resetting ? '-reset' : '-login')} method={provider}
                active={method === provider} onBusyChange={setSubmitting}
                {...(resetting ? { onReset: () => { switchRecovery(false); setRecovered(true); } } : { onLogin: finishCodeLogin })} />
            )}
            {(newUser || method === 'password') && <form className={newUser ? "auth-form profile-form" : "auth-form"} onSubmit={handleSubmit}>
                {!initialized && <p className="valley-account-note">首次使用，请先创建管理者和组织。</p>}
                {/* 注册需要显示姓名，管理者还可填写组织名称。参与者由管理者后续加入班级。 */}
                {newUser && <label>姓名<input autoComplete="name" required maxLength={40} value={displayName} onChange={e => setDisplayName(e.target.value)} /></label>}
                {newUser && (!initialized || (!invite && role === 'manager')) && <label>组织名称<input required maxLength={80} value={organizationName} placeholder="例如：软件工程五班" onChange={e => setOrganizationName(e.target.value)} /></label>}
                <label>用户名<input autoComplete="username" required minLength={newUser ? 3 : 1} maxLength={40} placeholder={newUser ? undefined : '请输入用户名'} pattern={newUser ? '[A-Za-z0-9_\\-]{3,40}' : undefined} title={newUser ? '3—40位英文字母、数字、下划线或短横线' : undefined} value={username} onChange={e => setUsername(e.target.value)} /></label>
                <div className="profile-password">
                  <label htmlFor="account-password">密码</label>
                  <input id="account-password" type="password" autoComplete={newUser ? 'new-password' : 'current-password'} required minLength={newUser ? 8 : 1} maxLength={128} placeholder={newUser ? '至少8位' : '请输入密码'} value={password} onChange={e => setPassword(e.target.value)} />
                  {!newUser && <button type="button" className="valley-text-button forgot-password" disabled={submitting}
                    onClick={() => switchRecovery(true)}>忘记密码？</button>}
                </div>
                {newUser && <label className="profile-password">确认密码<input type="password" autoComplete="new-password" required minLength={8} maxLength={128} value={confirmPassword} onChange={e => setConfirmPassword(e.target.value)} /></label>}
                {newUser ? <label className="privacy-check"><input type="checkbox" required checked={acceptPrivacy} onChange={e => setAcceptPrivacy(e.target.checked)} />我已阅读并同意 <Link to="/privacy" target="_blank">隐私政策与用户协议</Link></label> : null}
                {newUser && !invite && role === 'participant' && <p className="valley-account-note">已有班级账号请直接登录。自行注册后，可在首页输入老师提供的邀请码加入班级。</p>}
              {error && <div className="auth-error" role="alert">{error}</div>}
              <button type="submit" disabled={submitting}>{submitting ? '请稍候…' : newUser ? '保存档案并登录' : '登录'} <b aria-hidden="true">→</b></button>
            </form>}
            {!newUser && (resetting ? <div className="login-return">
              <button type="button" className="valley-text-button" disabled={submitting} onClick={() => switchRecovery(false)}><span aria-hidden="true">← </span>返回登录</button>
            </div> : <div className="login-links">
              <button type="button" className="valley-text-button" disabled={submitting} onClick={() => switchMode(true)}>注册 · 创建角色档案</button>
              <button type="button" className="valley-text-button" disabled={submitting} onClick={() => setGuestTour(true)}>游客体验</button>
            </div>)}
          </div>
        </div>
      </>}
  </StardewLoginScene>;
}

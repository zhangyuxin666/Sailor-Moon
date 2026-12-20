// 展示登录和注册流程、登录方式切换。

import { useState, useEffect, type FormEvent } from 'react';
import { useNavigate, useLocation, Link } from 'react-router-dom';
import { api, useApi } from '../../lib/api';
import { useAuth } from '../../lib/auth';
import type { Account, AuthStatus } from '../../types';
import DataState from '../../components/DataState';
import { passwordChangeRequired } from '../../lib/auth-policy';
import StardewLoginScene from './StardewLoginScene';
import ValleyCharacterEditor, { DEFAULT_APPEARANCE, readAppearance, type CharacterAppearance } from '../../components/ValleyCharacterEditor';
import PhoneCodeForm from './PhoneCodeForm';
import EmailCodeForm from './EmailCodeForm';
import type { LoginMethodAvailability } from '../../lib/login-methods';

// 角色卡控制登录页的交互和注册选项。登录后的真实身份来自后端，游客只查看演示数据。
type Role = 'manager' | 'participant' | 'guest';
const roles: { id: Role; name: string; description: string }[] = [
  { id: 'manager', name: '管理者', description: '建立组织，安排活动与任务' },
  { id: 'participant', name: '参与者', description: '加入班级，完成自己的任务' },
  { id: 'guest', name: '游客', description: '无需账号，游览示例山谷' },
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
  // 创建账号与已有账号登录共用表单。可用的额外登录方式由服务端配置决定。
  const [creating, setCreating] = useState(false);
  const [method, setMethod] = useState<'password' | 'phone' | 'email'>('password');
  const { data: methods, loading: methodsLoading, error: methodsError, reload: reloadMethods } =
    useApi(() => api<LoginMethodAvailability>('/auth/login-methods'));
  const invite = /^#join=[a-f0-9]{12}$/i.test(location.hash) ? location.hash : '';
  const destination = '/portal' + invite;
  const [role, setRole] = useState<Role>(invite || new URLSearchParams(location.search).get('role') === 'participant' ? 'participant' : 'manager');
  const [guestTour, setGuestTour] = useState(false);
  // 用户名、密码和确认密码保存在组件状态中。下方本地存储只用于外观偏好。
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [displayName, setDisplayName] = useState('');
  const [organizationName, setOrganizationName] = useState('');
  const [acceptPrivacy, setAcceptPrivacy] = useState(false);
  // 恢复上次的角色外观。本地数据不可读时使用默认外观，避免影响登录。
  const [appearance, setAppearance] = useState<CharacterAppearance>(() => {
    try { return readAppearance(JSON.parse(localStorage.getItem('valley-character:draft') || 'null')); }
    catch { return { ...DEFAULT_APPEARANCE }; }
  });
  // 选择外观时更新当前展示，并按用户名保存偏好，以便切换账号时恢复。
  const changeAppearance = (value: CharacterAppearance) => {
    setAppearance(value);
    try {
      localStorage.setItem('valley-character:draft', JSON.stringify(value));
      if (username.trim()) localStorage.setItem(`valley-character:${username.trim()}`, JSON.stringify(value));
    } catch { /* 浏览器禁用本地存储时，外观偏好无法持久化，仍可登录。 */ }
  };
  // 只有已初始化、非新建账号等条件满足时才展示对应登录入口，防止首次建号流程混入其他方式。
  const newUser = creating || !initialized;
  const showMethods = !newUser && role !== 'guest';
  const passwordChanged = (location.state as { passwordChanged?: boolean } | null)?.passwordChanged === true;
  const enabledMethodNames: string[] = [];
  if (methods?.phone) enabledMethodNames.push('手机号');
  if (methods?.email) enabledMethodNames.push('邮箱');

  // 进入登录页先检查已有会话。已登录就按强制改密状态跳转；尚未初始化时引导创建首位管理者。
  useEffect(() => {
    let active = true;
    setLoading(true); setStatusError('');
    api<AuthStatus>('/auth/status').then(status => {
      // 路由离开后 active 为假，迟到的状态响应不能再次导航。
      if (!active) return;
      if (status.account) navigate(passwordChangeRequired(status.account) ? '/settings' : destination, { replace: true });
      setInitialized(status.initialized);
      if (!status.initialized) { setCreating(true); setRole('manager'); }
    }).catch(e => { if (active) setStatusError(e.message); })
      .finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [navigate, attempt, destination]);

  // 用户名变化时尝试恢复该账号的外观，外观记录不参与权限判定。
  useEffect(() => {
    try {
      const saved = JSON.parse(localStorage.getItem(`valley-character:${username.trim()}`) || 'null');
      if (saved) setAppearance(readAppearance(saved));
    } catch { /* 浏览器禁用本地存储时，外观偏好无法持久化，仍可登录。 */ }
  }, [username]);

  // 拦截表单默认提交，避免浏览器刷新。提交中禁止重复发送登录或注册请求。
  const handleSubmit = async (event: FormEvent) => {
    event.preventDefault();
    if (submitting) return;
    setError('');
    // 游客分支只进入体验页，不向服务端申请管理者或参与者会话。
    if (role === 'guest') { setGuestTour(true); return; }
    if (newUser && password !== confirmPassword) { setError('两次输入的密码不一致'); return; }
    setSubmitting(true);
    try {
      // 基础登录只提交用户名和密码。新建账号才补充姓名、组织和同意协议等字段。
      const body: Record<string, unknown> = { username: username.trim(), password };
      if (newUser) Object.assign(body, { display_name: displayName.trim(), organization_name: organizationName.trim() || '我的山谷组织', accept_privacy: acceptPrivacy, role });
      // 根据初始化与注册状态选择请求入口，服务器成功响应时会写入会话 Cookie。
      const signedIn = await api<Account>(!initialized ? '/auth/bootstrap' : newUser ? '/auth/register' : '/auth/login', { method: 'POST', body: JSON.stringify(body) });
      // 登录权限取决于服务器确认的账号，登录页选中的身份卡只影响表单展示。
      try { localStorage.setItem(`valley-character:${signedIn.username}`, JSON.stringify(appearance)); } catch { /* 保存外观失败不影响服务器已经签发的会话。 */ }
      // 重新读取当前身份后再跳转，首次使用临时密码时优先去设置页。
      await refresh();
      navigate(passwordChangeRequired(signedIn) ? '/settings' : destination, { replace: true });
    } catch (e) { setError(e instanceof Error ? e.message : '暂时无法进入山谷，请重试'); }
    finally { setSubmitting(false); }
  };

  // 验证码登录成功后也要刷新账号状态，这样侧栏能加载正确的角色和可见菜单。
  async function finishCodeLogin(signedIn: Account) {
    await refresh();
    navigate(passwordChangeRequired(signedIn) ? '/settings' : destination, { replace: true });
  }

  // 登录界面先区分加载、读取失败、游客体验和正常表单，避免未知状态下误提交。
  return <StardewLoginScene loading={loading}>
    {loading ? <p role="status">正在打开山谷日记…</p>
      : statusError ? <DataState error={statusError} onRetry={() => setAttempt(v => v + 1)} />
      : guestTour ? <div className="valley-tour">
        <p className="portal-eyebrow">GUEST JOURNAL · 示例内容</p><h2 tabIndex={-1}>欢迎来到示例山谷</h2>
        <p>这里的活动与任务为演示内容。游客不访问真实班级数据，也不会创建账号。</p>
        <div className="valley-manual-grid"><article><h3>春日野餐</h3><p>周六 10:00 · 山谷草坪</p><p>准备野餐篮，和伙伴们一起出发。</p></article><article><h3>今日待办</h3><p>✓ 确定活动地点</p><p>□ 准备物料清单</p><p>□ 收集伙伴的报名信息</p></article></div>
        <Link className="valley-wood-button" to="/search">打开全局搜索</Link>
        <button className="valley-wood-button" onClick={() => { setGuestTour(false); setRole('participant'); setCreating(true); }}>创建自己的用户</button>
        <button className="valley-text-button" onClick={() => setGuestTour(false)}>返回身份选择</button>
      </div> : <>
        <header className="valley-character-heading"><p className="portal-eyebrow">A NEW DAY IN THE VALLEY</p><h2 tabIndex={-1}>{newUser ? '建立你的山谷档案' : '欢迎回到山谷'}</h2><p>选一个身份，开始属于你的故事。</p></header>
        <div className="valley-character-layout">
          <ValleyCharacterEditor value={appearance} onChange={changeAppearance} name={displayName || username} role={roles.find(r => r.id === role)?.name || ''} />
          <div className="valley-account-fields">
            {/* 切换身份卡只影响表单和提示。已存在账号的基础角色不会因点击卡片被更改。 */}
            <div className="valley-role-picker" role="group" aria-label="选择身份">
              {roles.map(item => <button type="button" key={item.id} aria-pressed={role === item.id} disabled={submitting || (!initialized && item.id === 'participant')} onClick={() => { setRole(item.id); setError(''); }}><strong>{item.name}</strong><small>{item.description}</small></button>)}
            </div>
            {role !== 'guest' && initialized && <div className="valley-account-tabs" role="group" aria-label="账号操作"><button type="button" disabled={submitting} aria-pressed={!creating} onClick={() => { setCreating(false); setError(''); }}>已有账号登录</button><button type="button" disabled={submitting} aria-pressed={creating} onClick={() => { setCreating(true); setError(''); }}>创建用户</button></div>}
            {/* 登录方式取决于服务端是否已配置。未启用的方式不可直接发起认证。 */}
            {showMethods && <>
              <div className="valley-account-tabs valley-login-methods" role="group" aria-label="登录方式">
                <button type="button" aria-pressed={method === 'password'} disabled={submitting}
                  onClick={() => { setMethod('password'); setError(''); }}>用户名密码</button>
                <button type="button" aria-pressed={method === 'phone'} disabled={submitting || !methods?.phone}
                  onClick={() => { setMethod('phone'); setError(''); }}>手机号登录</button>
                <button type="button" aria-pressed={method === 'email'} disabled={submitting || !methods?.email}
                  onClick={() => { setMethod('email'); setError(''); }}>邮箱验证码登录</button>
              </div>
              {methodsError ? <DataState error={methodsError} onRetry={reloadMethods} /> : !methodsLoading && <p className="valley-account-note">
                {enabledMethodNames.length
                  ? `请先在设置中绑定${enabledMethodNames.join('或')}后使用验证码登录。`
                  : '手机号登录和邮箱验证码登录暂未启用。'}
              </p>}
            </>}
            {/* 手机号登录由单独组件处理验证码。其余情况提交当前密码或新建账号表单。 */}
            {showMethods && method === 'phone' && methods?.phone ? <>
              {error && <div className="auth-error" role="alert">{error}</div>}
              <PhoneCodeForm onLogin={finishCodeLogin} onBusyChange={setSubmitting} />
            </> : showMethods && method === 'email' && methods?.email ? <>
              {error && <div className="auth-error" role="alert">{error}</div>}
              <EmailCodeForm onLogin={finishCodeLogin} onBusyChange={setSubmitting} />
            </> : <form className="auth-form" onSubmit={handleSubmit}>
              {role === 'guest' ? <div className="valley-guest-note"><h3>随时来山谷坐坐</h3><p>无需用户名和密码。先浏览示例活动与任务，准备好后再创建自己的档案。</p></div> : <>
                {invite && <p className="valley-account-note">已收到班级邀请，登录后请核对班级并确认加入。</p>}
                {passwordChanged && <p role="status">密码已更新，请重新登录。</p>}
                {!initialized && <p className="valley-account-note">首次使用，请先创建管理者和组织。</p>}
                {/* 注册需要显示姓名，管理者还可填写组织名称。参与者由管理者后续加入班级。 */}
                {newUser && <label>姓名<input autoComplete="name" required maxLength={40} value={displayName} onChange={e => setDisplayName(e.target.value)} /></label>}
                {newUser && role === 'manager' && <label>组织名称<input required maxLength={80} value={organizationName} placeholder="例如：软件工程五班" onChange={e => setOrganizationName(e.target.value)} /></label>}
                <label>用户名<input autoComplete="username" required minLength={newUser ? 3 : 1} maxLength={40} pattern={newUser ? '[A-Za-z0-9_-]{3,40}' : undefined} title={newUser ? '3—40位英文字母、数字、下划线或短横线' : undefined} value={username} onChange={e => setUsername(e.target.value)} /></label>
                <label>密码<input type="password" autoComplete={newUser ? 'new-password' : 'current-password'} required minLength={newUser ? 8 : 1} maxLength={128} placeholder={newUser ? '至少8位' : undefined} value={password} onChange={e => setPassword(e.target.value)} /></label>
                {newUser && <label>确认密码<input type="password" autoComplete="new-password" required minLength={8} maxLength={128} value={confirmPassword} onChange={e => setConfirmPassword(e.target.value)} /></label>}
                {newUser ? <label className="privacy-check"><input type="checkbox" required checked={acceptPrivacy} onChange={e => setAcceptPrivacy(e.target.checked)} />我已阅读并同意 <Link to="/privacy" target="_blank">隐私政策与用户协议</Link></label> : <p className="valley-account-note">身份以账号实际权限为准；选择身份不会更改账号权限。</p>}
                {newUser && role === 'participant' && <p className="valley-account-note">已有班级账号请直接登录。自行注册后，可在总览输入老师提供的邀请码加入班级。</p>}
              </>}
              {error && <div className="auth-error" role="alert">{error}</div>}
              <button type="submit" disabled={submitting}>{submitting ? '正在打开日记…' : role === 'guest' ? '以游客身份游览' : newUser ? '创建用户并进入山谷' : '登录并进入山谷'} <b aria-hidden="true">→</b></button>
            </form>}
          </div>
        </div>
      </>}
  </StardewLoginScene>;
}

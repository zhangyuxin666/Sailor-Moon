// 管理登录态上下文、会话恢复和认证操作。

import { createContext, startTransition, useContext, useState, useEffect, useRef, type FormEvent, type ReactNode } from 'react';
import { api, type ApiError } from './api';
import { legacyAppearance, mergeAppearance, type SavedAppearance } from './appearance';
import type { Account, AuthStatus } from '../types';

// 组件通过上下文读取账号、加载状态和操作函数。JWT 由浏览器 Cookie 携带，不放进 React 状态。
interface AuthContextValue {
  account: Account | null;
  expired: boolean;
  loading: boolean;
  error: string | null;
  refresh: () => Promise<void>;
  logout: () => Promise<void>;
  saveAppearance: (index: number, version: number) => Promise<void>;
}
const AuthContext = createContext<AuthContextValue | null>(null);

// 顶层认证组件负责首次恢复会话、主动退出、过期后重新登录，以及通知依赖账号的导航重新加载。
export function AuthProvider({ children }: { children: ReactNode }) {
  const [account, setAccount] = useState<Account | null>(null);
  // 请求序号用于识别迟到的响应。ref 让异步回调能读取当前账号，避免使用上次渲染留下的旧值。
  const authSequence = useRef(0);
  const accountRef = useRef(account);
  accountRef.current = account;
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  // 过期时保留原页面并弹出对话框，区分会话过期与用户主动退出。
  const [expired, setExpired] = useState(false);
  const [password, setPassword] = useState('');
  const [signInError, setSignInError] = useState('');
  const [signingIn, setSigningIn] = useState(false);
  const dialog = useRef<HTMLDialogElement>(null);

  // 首次加载和登录完成后调用 refresh，用服务端会话校准当前账号，防止只凭本地状态判断已登录。
  const refresh = async () => {
    const sequence = ++authSequence.current;
    setError(null);
    if (!accountRef.current) setLoading(true);
    try {
      const status = await api<AuthStatus>('/auth/status', { cache: 'no-store' });
      // 若请求期间已经退出或发起更新的认证操作，丢弃旧结果，避免旧账号重新出现。
      if (sequence !== authSequence.current) return;
      // 之前有账号而当前服务端返回空，表示需要重新认证。首次匿名访问则正常进入登录流程。
      if (!status.account && accountRef.current) setExpired(true);
      else setAccount(status.account);
    } catch (e) {
      // 只有当前请求可以写入错误或结束加载状态，避免旧请求覆盖新一次登录。
      if (sequence === authSequence.current) setError(e instanceof Error ? e.message : '认证状态加载失败');
    } finally {
      if (sequence === authSequence.current) setLoading(false);
    }
  };
  // 写操作附带原账号和编辑开始时的版本，避免其他设备或标签页的修改被覆盖。
  async function saveAppearance(index: number, version: number) {
    if (!account) throw new Error('请先登录');
    try {
      const saved = await api<SavedAppearance>('/account/appearance', {
        method: 'PUT',
        body: JSON.stringify({ account_id: account.id, appearance_index: index, appearance_version: version }),
      });
      setAccount(current => mergeAppearance(current, saved));
    } catch (e) {
      if ((e as ApiError).status === 409 && accountRef.current?.id === account.id) {
        await refresh();
      }
      throw e;
    }
  }

  // 老账号首次使用有本地造型的浏览器时导入一次。离线或导入失败仍可登录。
  useEffect(() => {
    if (!account || expired) return;
    const index = legacyAppearance(account);
    if (index == null) return;
    void saveAppearance(index, 0).then(() => {
      localStorage.removeItem('valley-character:' + account.username);
    }).catch(() => { /* 保留旧记录，重新登录时再尝试。 */ });
  }, [account, expired]);

  // 浏览器多个标签页共用 Cookie。从后台返回时检查其他标签页是否已退出、切换账号或发生撤权。
  // 同一账号仍有效时保留已挂载的表单；服务端对每次敏感操作仍单独检查权限。
  useEffect(() => {
    // 未登录或已弹出过期提示时暂停轮询，避免重复请求和重复弹窗。
    if (!account || expired) return;
    const controller = new AbortController();
    let checking = false;
    const check = async () => {
      // 页面不可见、上次检查未完成或组件已卸载时，跳过这一轮。
      if (checking || document.hidden || controller.signal.aborted) return;
      checking = true;
      const sequence = authSequence.current;
      try {
        // no-store 要求重新获取状态。异步返回后还要确认这段时间没有发生登录或退出。
        const status = await api<AuthStatus>('/auth/status', { signal: controller.signal, cache: 'no-store' });
        if (controller.signal.aborted || sequence !== authSequence.current) return;
        // 会话失效时弹窗，同一浏览器切换账号时重载，强制改密标记改变时更新路由判断依据。
        const latest = status.account;
        if (!latest) setExpired(true);
        else if (latest.id !== account.id) window.location.reload();
        else if (latest.force_password_change !== account.force_password_change || latest.role !== account.role
          || latest.display_name !== account.display_name || latest.appearance_version > account.appearance_version) {
          setAccount(current => current?.id === latest.id ? mergeAppearance(latest, current) : current);
        }
      } catch { /* 网络中断无法证明登录已失效，等待下一次检查。 */ }
      finally { checking = false; }
    };
    // 前台页面定期同步角色档案，切回应用和网络恢复时立即检查。
    const timer = window.setInterval(check, 15000);
    window.addEventListener('focus', check);
    window.addEventListener('online', check);
    document.addEventListener('visibilitychange', check);
    // 依赖变化或组件卸载时取消请求、清除定时器并解除监听，避免同一页面重复检查。
    return () => {
      controller.abort();
      window.clearInterval(timer);
      window.removeEventListener('focus', check);
      window.removeEventListener('online', check);
      document.removeEventListener('visibilitychange', check);
    };
  }, [account, expired]);

  // 先让所有旧认证请求失效，再请求服务端撤销会话。最后清除当前账号、密码和错误状态。
  const logout = async () => {
    authSequence.current += 1;
    setLoading(false);
    try { await api('/auth/logout', { method: 'POST' }); } catch { /* 请求失败也清除本地界面状态，服务端会话是否撤销仍取决于请求结果。 */ }
    // 与路由跳转一起切换账号，避免守卫把上一位用户的页面当作下次登录的目的地。
    startTransition(() => setAccount(null));
    setExpired(false);
    setPassword('');
    setSignInError('');
    setError(null);
  };
  // 弹窗只允许原账号登录，防止新身份接手上一位用户尚未提交的表单。
  const signIn = async (event: FormEvent) => {
    event.preventDefault();
    if (!account || signingIn) return;
    const sequence = ++authSequence.current;
    setSigningIn(true);
    setSignInError('');
    try {
      // 服务器通过响应头重发 Cookie，响应体用于恢复当前账号和更新动态菜单。
      const signedIn = await api<Account>('/auth/login', {
        method: 'POST', body: JSON.stringify({ username: account.username, password }),
      });
      // 登录完成前如果已经退出，就忽略迟到的登录响应。
      if (sequence !== authSequence.current) return;
      if (signedIn.username !== account.username) throw new Error('请使用当前账号重新登录');
      setAccount(signedIn);
      setExpired(false);
      setPassword('');
      setError(null);
    } catch (e) {
      // 错误只展示给当前登录尝试，结束时释放提交锁。
      if (sequence === authSequence.current) setSignInError(e instanceof Error ? e.message : '登录失败');
    } finally { setSigningIn(false); }
  };

  // api.ts 将认证错误转换为浏览器事件。在这里集中处理强制改密和登录过期，避免每个页面各写弹窗。
  useEffect(() => {
    const requirePasswordChange = () => setAccount((current) => current ? { ...current, force_password_change: 1 } : current);
    const requireAuthentication = () => { if (accountRef.current) setExpired(true); };
    window.addEventListener('activity:password-change-required', requirePasswordChange);
    window.addEventListener('activity:authentication-required', requireAuthentication);
    // 首次挂载后查询服务器会话，刷新网页时浏览器仍会自动带上有效 Cookie。
    void refresh();
    // 卸载时使挂起请求失效，并移除全局事件处理器。
    return () => {
      authSequence.current += 1;
      window.removeEventListener('activity:password-change-required', requirePasswordChange);
      window.removeEventListener('activity:authentication-required', requireAuthentication);
    };
  }, []);
  // 用状态控制原生对话框。检查 open 避免重复调用 showModal。
  useEffect(() => {
    if (expired && account && dialog.current && !dialog.current.open) dialog.current.showModal();
    else if (dialog.current?.open) dialog.current.close();
  }, [expired, account]);

  return (
    <AuthContext.Provider value={{ account, expired, loading, error, refresh, logout, saveAppearance }}>
      {children}
      {/* 只读用户名保证以原身份恢复。允许退出，阻止按 Esc 关闭对话框后继续误操作。 */}
      {account && <dialog ref={dialog} className="account-dialog" onCancel={(event) => event.preventDefault()} aria-labelledby="session-title">
        <form className="ws-form" onSubmit={signIn}>
          <h2 id="session-title">会话已过期</h2>
          <p>当前页面的未提交内容已保留。重新登录后，可继续操作并重试刚才的请求。</p>
          <label>用户名<input value={account.username} readOnly autoComplete="username" /></label>
          <label>密码<input type="password" value={password} onChange={(event) => setPassword(event.target.value)} autoComplete="current-password" required /></label>
          {signInError && <p className="auth-error" role="alert">{signInError}</p>}
          <div className="ws-actions">
            <button type="submit" disabled={signingIn}>{signingIn ? '登录中…' : '重新登录'}</button>
            <button type="button" className="secondary" disabled={signingIn} onClick={() => void logout()}>退出当前账号</button>
          </div>
        </form>
      </dialog>}
    </AuthContext.Provider>
  );
}
// 所有调用者必须处在 AuthProvider 内，否则无法共享登录状态。
export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error('useAuth 必须在 AuthProvider 内使用');
  return ctx;
}

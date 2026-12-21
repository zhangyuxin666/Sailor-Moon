import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { api } from '../../lib/api';
import type { Account } from '../../types';

type Props = { method: 'phone' | 'email' } & (
  | { onBound: () => void }
  | ({ active: boolean; onBusyChange: (busy: boolean) => void } & (
      | { onLogin: (account: Account) => Promise<void> }
      | { onReset: () => void }
    ))
);

// 绑定、登录和找回密码共享输入与倒计时，各自使用独立的发码和验证接口。
export default function VerificationCodeForm(props: Props) {
  const { method } = props;
  const phone = method === 'phone';
  const binding = 'onBound' in props;
  const resetting = 'onReset' in props;
  const endpoint = binding ? `/account/login-methods/${method}`
    : resetting ? `/auth/password-reset/${method}` : `/auth/${method}`;
  const [contact, setContact] = useState('');
  const [password, setPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [code, setCode] = useState('');
  const [challenge, setChallenge] = useState('');
  const [resendAt, setResendAt] = useState(0);
  const [seconds, setSeconds] = useState(0);
  const [pending, setPending] = useState<'sending' | 'submitting' | null>(null);
  const [error, setError] = useState('');
  const codeId = useId();
  const codeInput = useRef<HTMLInputElement>(null);
  const contactValid = phone ? /^1[3-9][0-9]{9}$/.test(contact) : /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(contact.trim());
  const canSend = !pending && !seconds && contactValid && (!binding || !!password);
  const canSubmit = !pending && !!challenge && /^[0-9]{6}$/.test(code);

  useEffect(() => {
    if (challenge) codeInput.current?.focus();
  }, [challenge]);

  useEffect(() => {
    if (!resendAt) return;
    const update = () => {
      const remaining = Math.max(0, Math.ceil((resendAt - Date.now()) / 1000));
      setSeconds(remaining);
      if (!remaining) setResendAt(0);
    };
    update();
    const timer = window.setInterval(update, 1000);
    return () => window.clearInterval(timer);
  }, [resendAt]);

  function setBusy(action: typeof pending) {
    setPending(action);
    if ('onBusyChange' in props) props.onBusyChange(!!action);
  }

  async function sendCode() {
    if (!canSend) return;
    setBusy('sending');
    setError('');
    try {
      const target = phone ? contact : contact.trim().toLowerCase();
      const result = await api<{ challenge_id: string }>(`${endpoint}/code`, {
        method: 'POST', body: JSON.stringify({ [method]: target, ...(binding && { password }) }),
      });
      if (binding) setPassword('');
      setCode('');
      setChallenge(result.challenge_id);
      setResendAt(Date.now() + 60_000);
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : '验证码发送失败，请重试');
    } finally {
      setBusy(null);
    }
  }

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (!canSubmit) return;
    if (resetting && password !== confirmPassword) {
      setError('两次输入的新密码不一致');
      return;
    }
    setBusy('submitting');
    setError('');
    const body = { challenge_id: challenge, code };
    const options = { method: 'POST', body: JSON.stringify(body) };
    try {
      if ('onBound' in props) {
        await api(endpoint, options);
        setContact('');
        setPassword('');
        setCode('');
        setChallenge('');
        props.onBound();
      } else if ('onReset' in props) {
        await api('/auth/password-reset', {
          method: 'POST', body: JSON.stringify({ ...body, provider: method, new_password: password }),
        });
        props.onReset();
      } else {
        await props.onLogin(await api<Account>(`${endpoint}/login`, options));
      }
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : '验证失败，请重试');
    } finally {
      setBusy(null);
    }
  }

  // 切换登录方式保留各自的验证码与倒计时，切换用途时由上层重新挂载。
  if (!binding && !props.active) return null;
  const name = phone ? '手机号' : '邮箱';
  const codeLabel = phone ? '短信验证码' : '邮箱验证码';
  return <form className={binding ? 'ws-form' : 'auth-form'} onSubmit={submit} aria-busy={!!pending}>
    <label>{phone ? '中国大陆手机号' : '邮箱地址'}
      <input type={phone ? 'tel' : 'email'} autoComplete={phone ? 'tel-national' : 'email'}
        inputMode={phone ? 'numeric' : 'email'} maxLength={phone ? 11 : 255} disabled={!!pending} required
        placeholder={binding ? undefined : phone ? '请输入已绑定的 11 位手机号' : '请输入已绑定的邮箱地址'}
        value={contact} onChange={event => {
          setContact(event.target.value.trim());
          setChallenge('');
          setCode('');
          setError('');
        }} />
    </label>
    {binding && <label>当前密码（获取验证码时验证）
      <input type="password" autoComplete="current-password" maxLength={128} disabled={!!pending}
        value={password} onChange={event => setPassword(event.target.value)} />
    </label>}
    <div className="verification-code">
      <label htmlFor={codeId}>{codeLabel}</label>
      <div className="verification-code-row">
        <input id={codeId} ref={codeInput} autoComplete="one-time-code" inputMode="numeric"
          maxLength={6} pattern="[0-9]{6}" required placeholder="6 位验证码" disabled={!!pending || !challenge}
          value={code} onChange={event => { setCode(event.target.value.replace(/\D/g, '')); setError(''); }} />
        <button type="button" className="ws-button light" disabled={!canSend} onClick={sendCode}
          aria-label={seconds ? undefined : '获取' + codeLabel}>
          {pending === 'sending' ? '发送中…' : seconds ? `${seconds} 秒后重发` : '获取验证码'}
        </button>
      </div>
    </div>
    {challenge && <div className="verification-note" role="status">
      {binding ? '验证码已发送，5 分钟内有效。' : `若${name}已绑定，将收到验证码，5 分钟内有效。`}
    </div>}
    {resetting && <div className="reset-password-fields">
      <label>新密码<input type="password" autoComplete="new-password" required minLength={8} maxLength={128}
        placeholder="至少 8 位" value={password} disabled={!!pending} onChange={e => { setPassword(e.target.value); setError(''); }} /></label>
      <label>确认新密码<input type="password" autoComplete="new-password" required minLength={8} maxLength={128}
        placeholder="再次输入新密码" value={confirmPassword} disabled={!!pending} onChange={e => { setConfirmPassword(e.target.value); setError(''); }} /></label>
    </div>}
    {error && <div className="auth-error" role="alert">{error}</div>}
    <button type="submit" className={binding ? 'ws-button' : undefined} disabled={!canSubmit}>
      {pending === 'submitting' ? '请稍候…' : binding ? '确认绑定' + name : resetting ? '重置密码' : '登录'}
      {!binding && <b aria-hidden="true">→</b>}
    </button>
  </form>;
}

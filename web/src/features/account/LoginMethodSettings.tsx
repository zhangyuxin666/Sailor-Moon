// 显示和管理手机号与邮箱绑定。

import { useState, type FormEvent } from 'react';
import { api, useApi } from '../../lib/api';
import type { LoginMethodAvailability } from '../../lib/login-methods';
import DataState from '../../components/DataState';
import VerificationCodeForm from './VerificationCodeForm';
import { useToast } from '../../components/Toast';

interface Bindings extends LoginMethodAvailability {
  bound_phone: string | null;
  bound_email: string | null;
  wechat_bound: boolean;
}

export default function LoginMethodSettings() {
  const { showToast } = useToast();
  const { data, loading, error, reload } = useApi(() => api<Bindings>('/account/login-methods'));
  const [password, setPassword] = useState('');
  const [busy, setBusy] = useState(false);

  async function changeBinding(event: FormEvent, remove: 'phone' | 'email') {
    event.preventDefault();
    if (!password || busy) return;
    setBusy(true);
    try {
      await api(`/account/login-methods?provider=${remove}`, {
        method: 'DELETE', body: JSON.stringify({ password }),
      });
      reload();
      showToast('已解除绑定');
      setPassword('');
    } catch (cause) {
      showToast(cause instanceof Error ? cause.message : '操作失败，请重试', 'error');
    } finally {
      setBusy(false);
    }
  }

  return <section className="ws-panel">
    <div className="ws-panel-title"><div>
      <h2>登录方式</h2>
      <p>绑定后，可通过短信或邮箱验证码登录和找回密码。</p>
    </div></div>
    <DataState loading={loading} error={error} onRetry={reload} />
    {data && <>
      <p>手机号 · {data.bound_phone ?? (data.phone ? '未绑定' : '服务暂未启用')}</p>
      <p>邮箱 · {data.bound_email ?? (data.email ? '未绑定' : '服务暂未启用')}</p>
      {data.phone && <details>
        <summary>{data.bound_phone ? '更换手机号' : '绑定手机号'}</summary>
        <VerificationCodeForm method="phone" onBound={() => { showToast('手机号绑定成功'); reload(); }} />
      </details>}
      {data.email && <details>
        <summary>{data.bound_email ? '更换邮箱' : '绑定邮箱'}</summary>
        <VerificationCodeForm method="email" onBound={() => { showToast('邮箱绑定成功'); reload(); }} />
      </details>}
      {(data.bound_phone || data.bound_email) && <form className="ws-form" onSubmit={event => event.preventDefault()}>
        <label>当前密码（解绑登录方式时验证）
          <input type="password" autoComplete="current-password" maxLength={128} required disabled={busy}
            value={password} onChange={event => setPassword(event.target.value)} />
        </label>
        <div className="ws-actions">
          {data.bound_phone && <button className="ws-button light" type="button" disabled={busy || !password}
            onClick={event => void changeBinding(event, 'phone')}>解绑手机号</button>}
          {data.bound_email && <button className="ws-button light" type="button" disabled={busy || !password}
            onClick={event => void changeBinding(event, 'email')}>解绑邮箱</button>}
        </div>
      </form>}
    </>}
  </section>;
}

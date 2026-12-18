import { useState, type FormEvent } from 'react';
import { api, useApi } from '../../lib/api';

const endpoint = '/auth/workspace/contact';
type Contact = { configured: boolean; masked: string; key: string; version: number; label: string };

export default function PrivateContact() {
  const { data, error, reload } = useApi(() => api<Contact>(endpoint));
  const [phone, setPhone] = useState('');
  const [message, setMessage] = useState('');
  const [busy, setBusy] = useState(false);

  async function save(event: FormEvent) {
    event.preventDefault();
    if (!data?.configured || busy) return;
    setBusy(true);
    try {
      if (!crypto.subtle) throw new Error('请使用 HTTPS 或本机地址打开页面');
      const algorithm = { name: 'RSA-OAEP', hash: 'SHA-256' };
      const key = await crypto.subtle.importKey('spki', Uint8Array.from(atob(data.key), c => c.charCodeAt(0)),
        algorithm, false, ['encrypt']);
      const encoder = new TextEncoder();
      const bytes = await crypto.subtle.encrypt({ name: 'RSA-OAEP', label: encoder.encode(data.label) },
        key, encoder.encode(phone));
      const encrypted = btoa(String.fromCharCode(...new Uint8Array(bytes)));
      await api(endpoint, { method: 'POST', body: JSON.stringify({ encrypted, version: data.version }) });
      setPhone('');
      setMessage('已加密保存');
      reload();
    } catch (e) {
      setMessage((e as Error).message);
      if ((e as { status?: number }).status === 409) reload();
    }
    finally { setBusy(false); }
  }

  return <section className="ws-panel">
    <h2>紧急联系电话</h2>
    {error && <p role="alert">{error}</p>}
    {data && !data.configured && <p>管理员尚未配置数据加密密钥，暂时无法保存。</p>}
    {data?.configured && <form className="ws-form" onSubmit={save}>
      <p>{data.masked || '尚未填写'} · 仅本人可查看脱敏号码，不用于登录</p>
      <label>手机号码<input type="tel" required pattern="1[3-9][0-9]{9}" maxLength={11}
        value={phone} onChange={e => setPhone(e.target.value)} /></label>
      <button className="ws-button" disabled={busy}>加密保存</button>
    </form>}
    <p role="status">{message}</p>
  </section>;
}

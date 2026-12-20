import { useState, type FormEvent } from 'react';
import { api, useApi } from '../../lib/api';

// GET 读取本人公钥、标签、版本和脱敏值，POST 提交密文与版本。账号由服务端从当前会话识别。
const endpoint = '/auth/workspace/contact';
type Contact = { configured: boolean; masked: string; key: string; version: number; label: string };

// 组件只在账号设置中挂载。输入框使用独立状态，避免把脱敏号码作为新的明文再次加密。
export default function PrivateContact() {
  const { data, error, reload } = useApi(() => api<Contact>(endpoint));
  const [phone, setPhone] = useState('');
  const [message, setMessage] = useState('');
  const [busy, setBusy] = useState(false);

  // 阻止浏览器直接提交表单。密钥未就绪或上一次提交仍在进行时，忽略本次请求。
  async function save(event: FormEvent) {
    event.preventDefault();
    if (!data?.configured || busy) return;
    setBusy(true);
    try {
      // 浏览器加密依赖 Web Crypto。缺少安全上下文时提示用户，不降级为明文提交。
      if (!crypto.subtle) throw new Error('请使用 HTTPS 或本机地址打开页面');
      // 将服务端返回的 Base64 公钥还原为字节，按 SPKI 导入，仅授予加密用途。私钥留在后端。
      const algorithm = { name: 'RSA-OAEP', hash: 'SHA-256' };
      const key = await crypto.subtle.importKey('spki', Uint8Array.from(atob(data.key), c => c.charCodeAt(0)),
        algorithm, false, ['encrypt']);
      // 标签和号码均编码为 UTF-8。label 包含用途、当前账号和版本，需与后端 OAEP 参数完全一致。
      const encoder = new TextEncoder();
      const bytes = await crypto.subtle.encrypt({ name: 'RSA-OAEP', label: encoder.encode(data.label) },
        key, encoder.encode(phone));
      // 将二进制密文转为 Base64 以便装入 JSON。Base64 负责传输编码，真正的加密发生在上一步。
      const encrypted = btoa(String.fromCharCode(...new Uint8Array(bytes)));
      // 请求体只发送密文和版本。改变账号或只篡改版本会使后端计算出的标签与原密文不符。
      await api(endpoint, { method: 'POST', body: JSON.stringify({ encrypted, version: data.version }) });
      // 成功后清空明文输入，并重新获取脱敏值、递增的版本及新标签。
      setPhone('');
      setMessage('已加密保存');
      reload();
    } catch (e) {
      // 提交冲突时读取最新版本，让用户核对后再提交，避免自动重放旧密文。
      setMessage((e as Error).message);
      if ((e as { status?: number }).status === 409) reload();
    }
    // 无论加密失败、网络失败还是成功，都要恢复按钮。
    finally { setBusy(false); }
  }

  return <section className="ws-panel">
    <h2>紧急联系电话</h2>
    {/* 读取失败与服务端没有配置数据密钥是两种状态，分别告知用户。 */}
    {error && <p role="alert">{error}</p>}
    {data && !data.configured && <p>管理员尚未配置数据加密密钥，暂时无法保存。</p>}
    {/* 仅在服务端启用加密时渲染表单，显示的是脱敏结果，输入框不回填原始号码。 */}
    {data?.configured && <form className="ws-form" onSubmit={save}>
      <p>{data.masked || '尚未填写'} · 仅本人可查看脱敏号码，不用于登录</p>
      {/* 浏览器先检查手机号格式，后端解密切面会独立再次验证。 */}
      <label>手机号码<input type="tel" required pattern="1[3-9][0-9]{9}" maxLength={11}
        value={phone} onChange={e => setPhone(e.target.value)} /></label>
      <button className="ws-button" disabled={busy}>加密保存</button>
    </form>}
    <p role="status">{message}</p>
  </section>;
}

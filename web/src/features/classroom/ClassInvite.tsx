import { useState, type FormEvent } from 'react';
import { QRCodeSVG } from 'qrcode.react';
import { api, useApi } from '../../lib/api';
import { useToast } from '../../components/Toast';
import type { ClassInfo } from '../../types';
import './class-invite.css';

const local = ['localhost', '127.0.0.1', '[::1]'].includes(location.hostname);
const login = location.origin + '/login?role=participant';

export function CopyInfo({ text, label }: { text: string; label: string }) {
  const { showToast } = useToast();
  const [manual, setManual] = useState(false);
  async function copy() {
    try {
      await navigator.clipboard.writeText(text);
      setManual(false);
      showToast('已复制，请单独发给对应学生');
    } catch { setManual(true); }
  }
  return <>
    <button className="ws-button light" type="button" onClick={copy}>{label}</button>
    {manual && <label>请手动复制<textarea readOnly value={text} onFocus={e => e.target.select()} /></label>}
  </>;
}

export function LoginInfo({ name, username }: { name: string; username: string }) {
  return <CopyInfo label="复制登录信息" text={[
    '班级 ' + name, '参与者登录名 ' + username,
    local ? '本机登录地址 ' + login + '（其他设备请使用老师提供的系统地址）' : '登录地址 ' + login,
    '使用老师单独提供的临时密码登录，首次登录请修改密码。已改密请使用自己的密码。',
  ].join('\n')} />;
}

type Invite = { code?: string; expires?: number };
type ClassTarget = { room: ClassInfo; classPath?: string };
export function ClassInvite({ room, classPath }: ClassTarget) {
  const url = (classPath ?? '/classes/' + encodeURIComponent(room.id)) + '/invite';
  const { data, error, loading, reload } = useApi(() => api<Invite>(url), [url]);
  const [busy, setBusy] = useState(false);
  const { showToast } = useToast();
  async function change(enabled: boolean) {
    if (busy || (data?.code && !confirm('原邀请码和二维码将立即失效，已加入的学生不受影响。继续吗？'))) return;
    setBusy(true);
    try {
      await api(url + '?enabled=' + enabled, { method: 'POST' });
      await reload();
    } catch (e) { showToast((e as Error).message, 'error'); }
    finally { setBusy(false); }
  }
  if (loading) return <p role="status">正在读取邀请码…</p>;
  if (error) return <p role="alert">{error} <button className="ws-button light" onClick={reload}>重试</button></p>;
  const code = data?.code;
  const link = login + '#join=' + code;
  const message = ['请加入「' + room.name + '」', '班级邀请码 ' + code,
    local ? '请使用老师提供的系统地址，登录参与者账号后在首页输入邀请码。' : '打开链接，登录或注册参与者账号后确认加入。' + link,
    '请勿转发给班外人员。'].join('\n');
  return <section className="invite-box">
    <div>
      <h2>邀请学生加入</h2>
      {code ? <>
        <strong className="join-code">{code}</strong>
        <p>有效至 {new Date(data.expires! * 1000).toLocaleString('zh-CN')}。仅分享给本班学生。</p>
        <div className="ws-actions">
          <CopyInfo key={code} text={message} label="复制入班邀请" />
          <button className="ws-button light" disabled={busy} onClick={() => change(true)}>更换邀请码</button>
          <button className="ws-button light" disabled={busy} onClick={() => change(false)}>关闭邀请</button>
        </div>
        {local && <p>当前使用本机地址，扫码只会得到邀请码。请用学生可访问的地址打开系统，生成可直接入班的二维码。</p>}
      </> : <>
        <p>学生可登录或注册参与者账号，在首页输入邀请码加入。邀请码 7 天内有效，可随时关闭。</p>
        <button className="ws-button" disabled={busy} onClick={() => change(true)}>生成班级邀请码</button>
      </>}
    </div>
    {code && <figure><QRCodeSVG value={local ? code : link} size={136} marginSize={3} title="班级邀请码" />
      <figcaption>{local ? '扫码获取邀请码' : '扫码加入班级'}</figcaption></figure>}
  </section>;
}

export function AddStudent({ room, classPath, done }: ClassTarget & { done: () => void }) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [added, setAdded] = useState('');
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (busy) return;
    const form = event.currentTarget;
    const body = Object.fromEntries(new FormData(form));
    setBusy(true);
    setError('');
    try {
      await api((classPath ?? '/classes/' + encodeURIComponent(room.id)) + '/students', { method: 'POST', body: JSON.stringify(body) });
      form.reset();
      setAdded(String(body.username));
      done();
    } catch (e) { setError((e as Error).message); }
    finally { setBusy(false); }
  }
  if (added) return <div role="status"><h2>已添加 {added}</h2>
    <p>学生已加入{room.name}。请把登录信息和刚设置的临时密码分别发给学生。</p>
    <div className="ws-actions"><LoginInfo name={room.name} username={added} />
      <button className="ws-button" onClick={() => setAdded('')}>继续添加</button></div>
  </div>;
  return <form className="ws-form" onSubmit={submit}>
    <p>为新学生创建参与者账号并加入本班。已有账号的学生请使用邀请码。</p>
    <div className="ws-form-row">
      <label>姓名<input name="display_name" maxLength={40} required /></label>
      <label>学号（选填）<input name="student_no" maxLength={40} /></label>
      <label>登录名<input name="username" autoComplete="off" required pattern="[A-Za-z0-9_\-]{3,40}" placeholder="3–40 位字母、数字、下划线或短横线" /></label>
      <label>临时密码<input name="password" type="password" autoComplete="new-password" required minLength={8} maxLength={128} placeholder="至少 8 位，首次登录需修改" /></label>
    </div>
    {error && <p role="alert">{error}</p>}
    <div><button className="ws-button" disabled={busy}>{busy ? '正在添加…' : '创建账号并加入本班'}</button></div>
  </form>;
}

import { useState, type FormEvent } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import { api } from '../../lib/api';
import { useToast } from '../../components/Toast';
import type { ClassInfo } from '../../types';
import './class-invite.css';

type Target = { class_id: string; name: string; organization: string };

export default function JoinClass({ classes, refresh }: { classes: ClassInfo[]; refresh: () => void }) {
  const { hash } = useLocation();
  const navigate = useNavigate();
  const { showToast } = useToast();
  const [code, setCode] = useState(new URLSearchParams(hash.slice(1)).get('join') ?? '');
  const [target, setTarget] = useState<Target>();
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy) return;
    setError('');
    setBusy(true);
    try {
      const result = await api<Target>('/classes/join', {method:'POST',
        body: JSON.stringify({ code: code.trim(), class_id: target?.class_id })});
      if (!target && !classes.some(c => c.id === result.class_id)) {
        setTarget(result);
        return;
      }
      showToast(target ? '已加入' + result.name : '你已在' + result.name);
      setTarget(undefined);
      setCode('');
      if (hash.startsWith('#join=')) navigate('/portal', { replace: true });
      refresh();
    } catch (err) {
      setError((err as Error).message);
      setTarget(undefined);
    } finally { setBusy(false); }
  }
  return <section className="journal-card join-class">
    <div><h2>我的班级</h2>
      <p>{classes.map(c => c.name).join('、') || '还没有加入班级。请向老师获取邀请码。'}</p>
    </div>
    <form onSubmit={submit}>
      {!target && hash.startsWith('#join=') && <p>邀请码已填好，点击“加入班级”核对班级信息。</p>}
      {target && <p>即将加入 <strong>{target.organization} · {target.name}</strong>。加入后，组织管理员可管理你的班级账号和重置密码。请确认这是你的班级。</p>}
      <div className="ws-actions">
        {!target && <input aria-label="班级邀请码" className="ws-input" required placeholder="输入班级邀请码" maxLength={20}
          value={code} disabled={busy} onChange={e => { setCode(e.target.value); setError(''); }} />}
        <button disabled={busy} className="ws-button">{busy ? '请稍候…' : target ? '确认加入' : '加入班级'}</button>
        {target && <button disabled={busy} type="button" className="ws-button light" onClick={() => setTarget(undefined)}>取消</button>}
      </div>
      {error && <p role="alert">{error}</p>}
    </form>
  </section>;
}

import { useEffect, useRef, useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { api, useApi } from '../../lib/api';
import { formatDate } from '../../lib/utils';
import DataState from '../../components/DataState';
import type { PublicFormField } from '../../types';

interface Enrollment {
  status: 'not_registered' | 'active' | 'cancelled';
  registration_id: number | null; name: string; contact: string;
  can_join: boolean; can_cancel: boolean; can_participate: boolean; checked_in: boolean;
  closed_reason: string | null; capacity?: number | null; remaining?: number | null;
  registration_deadline?: string | null; fields: PublicFormField[];
}

export default function ActivityEnrollment({ activityId, activityStatus, startEditing = false }: { activityId: string; activityStatus: string; startEditing?: boolean }) {
  const section = useRef<HTMLElement>(null);
  const endpoint = `/discovery/activities/${encodeURIComponent(activityId)}/enrollment`;
  const { data, loading, error, reload } = useApi(() => api<Enrollment>(endpoint), [endpoint]);
  const [updated, setUpdated] = useState<Enrollment | null>(null);
  const state = updated ?? data;
  const [editing, setEditing] = useState(startEditing);
  const [name, setName] = useState('');
  const [contact, setContact] = useState('');
  const [extra, setExtra] = useState<Record<string, string>>({});
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState('');
  const [message, setMessage] = useState('');
  const inFlight = useRef(false);
  const initialized = useRef(false);
  const pending = useRef<{ fingerprint: string; id: string } | null>(null);
  useEffect(() => {
    if (!data || initialized.current) return;
    initialized.current = true; setName(data.name); setContact(data.contact);
  }, [data]);
  useEffect(() => {
    if (!startEditing || !data || loading) return;
    section.current?.querySelector<HTMLInputElement>('input')?.focus({ preventScroll: true });
  }, [startEditing, data, loading]);

  async function join(event: FormEvent) {
    event.preventDefault();
    if (inFlight.current || !state?.can_join) return;
    inFlight.current = true; setBusy(true); setFailure(''); setMessage('');
    const payload = { name, contact, extra };
    const fingerprint = JSON.stringify(payload);
    if (pending.current?.fingerprint !== fingerprint) pending.current = { fingerprint, id: crypto.randomUUID() };
    try {
      const result = await api<Enrollment>(endpoint, { method: 'POST', body: JSON.stringify({ ...payload, request_id: pending.current.id }) });
      setUpdated(result); setEditing(false); pending.current = null;
      setMessage(result.status === 'active' ? '报名成功，已加入你的参与列表。' : '报名状态已刷新。');
    } catch (cause) { setFailure(cause instanceof Error ? cause.message : '报名失败，请重试。'); }
    finally { inFlight.current = false; setBusy(false); }
  }
  async function cancel() {
    if (inFlight.current || !state?.can_cancel || !state.registration_id || !window.confirm('确认取消这次报名？取消后将释放名额。')) return;
    inFlight.current = true; setBusy(true); setFailure(''); setMessage('');
    try {
      const result = await api<Enrollment>(`${endpoint}/${state.registration_id}`, { method: 'DELETE' });
      setUpdated(result); pending.current = null;
      setMessage(result.status === 'cancelled' ? '报名已取消，名额已释放。' : '报名状态已刷新。');
    } catch (cause) { setFailure(cause instanceof Error ? cause.message : '取消失败，请重试。'); }
    finally { inFlight.current = false; setBusy(false); }
  }
  function refresh() { setUpdated(null); setFailure(''); reload(); }
  const fields = state?.fields.filter(f => !['name', 'contact'].includes(f.name)) ?? [];
  return <section ref={section} className="reason-box discover-enrollment" aria-label="活动报名">
    <div className="ws-panel-title"><h3>活动报名</h3><button type="button" className="ws-button light" disabled={busy || loading} onClick={refresh}>刷新报名状态</button></div>
    <DataState loading={loading} error={error} onRetry={refresh} />
    {failure && <p role="alert">{failure}</p>}{message && <p role="status">{message}</p>}
    {state && !loading && <>
      {state.capacity != null && <p>报名名额 {state.capacity} 人 · 剩余 {state.remaining ?? 0} 人</p>}
      {state.registration_deadline && <p>报名截止：{formatDate(state.registration_deadline)}</p>}
      {state.status === 'active' ? <><p><span className="ws-tag green">已报名</span> · {state.name}</p>
        <p>报名不代表签到，请按活动安排完成签到。</p>
        {state.can_cancel ? <button type="button" className="ws-button light" disabled={busy} onClick={cancel}>{busy ? '正在处理…' : '取消报名'}</button>
          : <p>{state.checked_in ? '已经签到，不能自行取消报名。' : '活动已结束或取消，不能自行取消报名。'}</p>}
      </> : <>
        {state.status === 'cancelled' && <p>本次报名已取消。</p>}
        {!state.can_join && <p>{state.closed_reason || '当前暂不可报名。'}</p>}
        {state.can_join && !editing && <button type="button" className="ws-button" disabled={busy} onClick={() => setEditing(true)}>{state.status === 'cancelled' ? '重新报名' : '报名参加'}</button>}
        {state.can_join && editing && <form className="ws-form" onSubmit={join}>
          <fieldset disabled={busy} style={{ border: 0, padding: 0, margin: 0, minWidth: 0, display: 'grid', gap: 12 }}>
            <label>姓名<input required maxLength={120} value={name} onChange={e => setName(e.target.value)} autoComplete="name" /></label>
            <label>联系方式<input required maxLength={255} value={contact} onChange={e => setContact(e.target.value)} autoComplete="tel" /></label>
            {fields.map(field => <label key={field.name}>{field.label}{field.required ? '（必填）' : '（选填）'}
              {field.type === 'select' ? <select className="ws-select" required={field.required} value={extra[field.name] ?? ''} onChange={e => setExtra(old => ({ ...old, [field.name]: e.target.value }))}>
                <option value="">请选择</option>{field.options?.map(option => <option key={option} value={option}>{option}</option>)}
              </select> : <input maxLength={2000} required={field.required} value={extra[field.name] ?? ''} onChange={e => setExtra(old => ({ ...old, [field.name]: e.target.value }))} />}
            </label>)}
            <p>以上报名信息仅供活动负责人管理报名使用。</p>
            <div className="ws-actions"><button type="submit" className="ws-button">{busy ? '报名中…' : '确认报名'}</button><button type="button" className="ws-button light" onClick={() => setEditing(false)}>暂不报名</button></div>
          </fieldset>
        </form>}
      </>}
      {state.can_participate && ['ready', 'finished'].includes(activityStatus) && <p><Link to={`/participation?activity=${encodeURIComponent(activityId)}`}>前往签到与反馈 ›</Link></p>}
    </>}
  </section>;
}

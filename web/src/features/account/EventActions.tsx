import { useState, type FormEvent } from 'react';
import { api, useApi } from '../../lib/api';
import { formatDate, isoToLocal, localToISO } from '../../lib/utils';
import { useToast } from '../../components/Toast';
import DataState from '../../components/DataState';

interface EventChoice {
  id: string;
  title: string;
  description: string | null;
  event_time: string | null;
  version: number;
  attendance_open: boolean;
}

interface Member {
  account_id: string;
  display_name: string;
  username: string;
  checked_in: boolean;
}

interface Feedback {
  count: number;
  average_rating: number | null;
  ratings: Record<number, number>;
  comments: string[];
}

type Props = { base: string; classId: string; permission: string };

export function EventActions({ base, classId, permission }: Props) {
  const path = `${base}/classes/${encodeURIComponent(classId)}/events`;
  return <section className="ws-panel">
    {permission === 'school:activity:publish' ? <EventForm path={path} />
      : <EventPicker path={path} permission={permission} />}
  </section>;
}

function EventPicker({ path, permission }: { path: string; permission: string }) {
  const { data, loading, error, reload } = useApi(
    () => api<{ items: EventChoice[] }>(`${path}?permission=${encodeURIComponent(permission)}`), [path, permission],
  );
  const [selected, setSelected] = useState('');
  const [dirty, setDirty] = useState(false);
  const [busy, setBusy] = useState(false);
  const attendance = permission === 'school:attendance:manage';
  const items = data?.items ?? [];
  const item = items.find(event => event.id === selected)
    ?? (attendance ? items.find(event => event.attendance_open) : undefined) ?? items[0];
  const target = item && `${path}/${encodeURIComponent(item.id)}`;

  function choose(id?: string) {
    if (dirty && !window.confirm('尚有修改未保存，确定放弃这些修改吗？')) return;
    setDirty(false);
    if (id) setSelected(id);
    else reload();
  }

  return <div className="workspace-fields">
    <div className="ws-form" style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'end' }}>
      <label style={{ minWidth: 0, flex: '1 1 220px' }}>选择活动
        <select disabled={!item || busy} value={item?.id ?? ''} onChange={event => choose(event.target.value)}
          style={{ minWidth: 0, width: '100%' }}>
          {items.map(event => <option key={event.id} value={event.id}>
            {event.title} · {formatDate(event.event_time)}{attendance && !event.attendance_open ? ' · 未开放签到' : ''}
          </option>)}
        </select>
      </label>
      <button type="button" className="ws-button light" onClick={() => choose()} disabled={loading || busy}>刷新活动</button>
    </div>
    <DataState loading={loading} error={error} onRetry={reload} empty={!item} emptyText="这个班级暂时没有可操作的活动。" />
    {item && target && <div key={item.id} className="workspace-fields">
      {permission === 'school:activity:edit' && <EventForm path={target} item={item}
        onDirty={setDirty} onBusy={setBusy} onSaved={reload} />}
      {attendance && (item.attendance_open
        ? <CheckIns path={target + '/check-ins'} onBusy={setBusy} />
        : <p>签到尚未开放或已结束。请联系活动负责人开放签到后刷新。</p>)}
      {permission === 'school:feedback:view' && <FeedbackDetails path={target + '/feedback'} />}
    </div>}
  </div>;
}

function EventForm({ path, item, onDirty, onBusy, onSaved }: {
  path: string; item?: EventChoice; onDirty?: (value: boolean) => void;
  onBusy?: (value: boolean) => void; onSaved?: () => void;
}) {
  const { showToast } = useToast();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [submitted, setSubmitted] = useState('');
  const initialTime = isoToLocal(item?.event_time);

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (busy) return;
    const form = event.currentTarget;
    const values = new FormData(form);
    const title = String(values.get('title')).trim();
    const description = String(values.get('description')).trim();
    const time = String(values.get('time'));
    if (!title) return setError('请填写活动名称。');
    if (time !== initialTime && !(Date.parse(time) > Date.now())) return setError('请选择未来的活动时间。');
    if (item && title === item.title && description === (item.description ?? '') && time === initialTime) {
      onDirty?.(false);
      return setError('活动内容还没有变化。');
    }
    setBusy(true);
    onBusy?.(true);
    setError('');
    setSubmitted('');
    try {
      await api(path, { method: item ? 'PATCH' : 'POST', body: JSON.stringify({
        title: item?.title === title ? undefined : title,
        description: item?.description === description ? undefined : description,
        event_time: time === initialTime ? undefined : localToISO(time),
        expected_version: item?.version,
      }) });
      onDirty?.(false);
      if (item) {
        showToast('活动修改已保存');
        onSaved?.();
      } else {
        form.reset();
        setSubmitted(`「${title}」已提交，正在生成报名表和日历。`);
      }
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : '保存失败，请稍后重试。');
    } finally {
      setBusy(false);
      onBusy?.(false);
    }
  }

  return <form className="ws-form" onSubmit={save} onChange={() => { onDirty?.(true); setSubmitted(''); setError(''); }}>
    <fieldset className="workspace-fields" disabled={busy}>
      <label>活动名称<input required name="title" maxLength={200} defaultValue={item?.title} placeholder="例如 春日读书会" /></label>
      <label>活动时间<input type="datetime-local" step="any" name="time" required={!item || !!initialTime}
        defaultValue={initialTime} style={{ minWidth: 0, width: '100%' }} /></label>
      <label>活动说明（选填）<textarea rows={4} name="description" maxLength={2000}
        defaultValue={item?.description ?? ''} placeholder="可填写集合地点、活动安排和注意事项" /></label>
      <p>{item ? '修改后不会自动通知班级群，请及时告知参与者。' : '发布后自动生成报名表和日历，不会发送班级群消息。'}</p>
      {error && <p role="alert" className="auth-error">{error}</p>}
      {submitted && <p role="status" style={{ overflowWrap: 'anywhere' }}>{submitted}</p>}
      <div className="ws-actions">
        <button type="submit" className="ws-button">{busy ? '提交中…' : item ? '保存修改' : '发布活动'}</button>
      </div>
    </fieldset>
  </form>;
}

function CheckIns({ path, onBusy }: { path: string; onBusy: (value: boolean) => void }) {
  const { data, loading, error, reload } = useApi(() => api<{ items: Member[] }>(path), [path]);
  const { showToast } = useToast();
  const [busy, setBusy] = useState('');
  const [keyword, setKeyword] = useState('');
  const [failure, setFailure] = useState('');
  const members = data?.items ?? [];
  const visible = members.filter(member =>
    `${member.display_name} ${member.username}`.toLowerCase().includes(keyword.trim().toLowerCase()));

  async function checkIn(member: Member) {
    if (busy || member.checked_in) return;
    if (!window.confirm(`确认 ${member.display_name}（${member.username}）已到场并为其签到吗？`)) return;
    setBusy(member.account_id);
    onBusy(true);
    setFailure('');
    try {
      const requestId = crypto.getRandomValues(new Uint32Array(4)).join('-');
      await api(path, { method: 'POST', body: JSON.stringify({ account_id: member.account_id, request_id: requestId }) });
      showToast(`${member.display_name} 已签到`);
      reload();
    } catch (cause) {
      setFailure(cause instanceof Error ? cause.message : '签到失败，请刷新后重试。');
    } finally {
      setBusy('');
      onBusy(false);
    }
  }

  return <div className="workspace-fields">
    <DataState loading={loading} error={error} onRetry={reload} empty={!members.length}
      emptyText="签到名单中暂无成员，请联系负责人确认报名情况并更新名单。" />
    {!!members.length && <>
      <div className="ws-form">
        <label>已签到 {members.filter(member => member.checked_in).length} / {members.length} 人
          <input type="search" placeholder="按姓名或账号查找" value={keyword} onChange={event => setKeyword(event.target.value)} />
        </label>
      </div>
      {failure && <p role="alert" className="auth-error">{failure}</p>}
      {!visible.length && <p>签到名单里没有找到这位成员。</p>}
      <div className="ws-list">{visible.map(member =>
        <div className="ws-list-item workspace-row settings-row" key={member.account_id}>
          <span><strong style={{ whiteSpace: 'normal', overflowWrap: 'anywhere' }}>{member.display_name}</strong>
            <small>{member.username}</small></span>
          {member.checked_in ? <span className="ws-tag">已签到</span> :
            <button type="button" className="ws-button" disabled={!!busy} onClick={() => void checkIn(member)}>
              {busy === member.account_id ? '签到中…' : '代为签到'}
            </button>}
        </div>)}</div>
    </>}
  </div>;
}

function FeedbackDetails({ path }: { path: string }) {
  const { data, loading, error, reload } = useApi(() => api<Feedback>(path), [path]);
  if (!data?.count) return <DataState loading={loading} error={error} onRetry={reload} empty emptyText="还没有收到本班成员的反馈。" />;
  return <div className="workspace-fields">
    <div className="workspace-progress">
      <div className="workspace-heading"><strong>{data.average_rating} / 5 分</strong><span>共 {data.count} 人反馈</span></div>
      {[5, 4, 3, 2, 1].map(score => <div key={score}
        style={{ display: 'grid', gridTemplateColumns: 'auto minmax(0, 1fr) auto', alignItems: 'center', gap: 12 }}>
        <span>{score} 分</span><progress aria-label={`${score} 分`} max={data.count} value={data.ratings[score]} />
        <span>{data.ratings[score]} 人</span>
      </div>)}
    </div>
    <h3>成员同意分享的意见</h3>
    {!data.comments.length && <p>暂时没有成员分享文字意见。</p>}
    {data.comments.map((comment, index) =>
      <p key={index} className="reason-box" style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>{comment}</p>)}
  </div>;
}

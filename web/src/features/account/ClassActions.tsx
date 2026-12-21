import { useState, type FormEvent } from 'react';
import { api, useApi } from '../../lib/api';
import { formatDate, formatDateFull } from '../../lib/utils';
import { useToast } from '../../components/Toast';
import type { MemberListResponse, TodoDetail, TodoParticipant, TodoSummary } from '../../types';
import { AddStudent, ClassInvite } from '../classroom/ClassInvite';

type Props = { base: string; classId: string; permission: string };
type Options = { member_count: number; can_notify: boolean };
type Review = { todo: TodoDetail['todo']; participants: (TodoParticipant & { note?: string })[] };

export function ClassActions({ base, classId, permission }: Props) {
  const path = base + '/classes/' + encodeURIComponent(classId);
  switch (permission) {
    case 'school:member:manage': return <Members path={path} classId={classId} />;
    case 'school:assignment:publish': return <PublishAssignment path={path} />;
    case 'school:assignment:review': return <ReviewAssignments path={path + '/todos'} />;
    case 'school:notice:publish': return <PublishForm path={path + '/notices'} />;
    default: return <p className="ws-panel">请选择可用的班级操作。</p>;
  }
}

function LoadStatus({ error, reload }: { error: string | null; reload: () => void }) {
  return error ? <p role="alert">{error} <button type="button" className="ws-button light" onClick={reload}>重试</button></p>
    : <p role="status">正在加载…</p>;
}

function Members({ path, classId }: { path: string; classId: string }) {
  const { data, error, reload } = useApi(() => api<MemberListResponse & { name: string }>(path + '/members'), [path]);
  const [add, setAdd] = useState(false);
  const [query, setQuery] = useState('');
  const room = { id: classId, name: data?.name ?? '本班' };
  const matches = data?.members.filter(person =>
    [person.display_name, person.student_no, person.username].some(text => text?.toLowerCase().includes(query.trim().toLowerCase())));
  return <>
    <section className="ws-panel class-tools">
      <nav className="rbac-actions" aria-label="添加成员">
        <button type="button" aria-pressed={!add} onClick={() => setAdd(false)}>邀请入班</button>
        <button type="button" aria-pressed={add} onClick={() => setAdd(true)}>创建学生账号</button>
      </nav>
      {add ? <AddStudent classPath={path} room={room} done={reload} /> : <ClassInvite classPath={path} room={room} />}
    </section>
    <section className="ws-panel">
      <div className="ws-panel-title">
        <h2>班级成员{data && '（' + data.members.length + ' 人）'}</h2>
        <button type="button" className="ws-button light" disabled={!data && !error} onClick={reload}>刷新名单</button>
      </div>
      {!data ? <LoadStatus error={error} reload={reload} /> : !data.members.length ? <p>还没有成员，请先邀请学生加入。</p> : <>
        <input className="ws-input" aria-label="查找成员" type="search" value={query} onChange={e => setQuery(e.target.value)}
          placeholder="按姓名、学号或登录名查找" />
        {matches?.map(person => <div key={person.id} className="desk-activity">
          <div><strong>{person.display_name}</strong>{person.student_no && <small>学号 {person.student_no}</small>}</div>
          <small>登录名 {person.username}{person.status !== 'active' && '（已停用）'}</small>
        </div>)}
        {!matches?.length && <p>没有找到匹配的成员。</p>}
      </>}
    </section>
  </>;
}

function PublishAssignment({ path }: { path: string }) {
  const { data, error, reload } = useApi(() => api<Options>(path + '/todos/publish-options'), [path]);
  if (!data) return <section className="ws-panel"><LoadStatus error={error} reload={reload} /></section>;
  if (!data.member_count) return <section className="ws-panel">
    <p>本班还没有成员。学生加入后即可布置作业。</p>
    <button type="button" className="ws-button light" onClick={reload}>刷新人数</button>
  </section>;
  return <PublishForm path={path + '/todos'} assignment={data} />;
}

function PublishForm({ path, assignment }: { path: string; assignment?: Options }) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const { showToast } = useToast();
  async function publish(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (busy) return;
    const form = event.currentTarget;
    const values = new FormData(form);
    const title = String(values.get('title')).trim();
    const content = String(values.get('content')).trim();
    const deadline = String(values.get('deadline'));
    if (!title) return setError('请填写标题');
    if (!assignment && !content) return setError('请填写通知内容');
    if (assignment && !(Date.parse(deadline) > Date.now())) return setError('截止时间需要晚于当前时间');
    const notify = !!assignment?.can_notify && values.has('notify');
    const body = assignment ? { title, description: content, deadline, kind: 'homework', notify_class: notify } : { title, content };
    setBusy(true);
    setError('');
    try {
      const result = await api<{ assigned_count?: number }>(path, { method: 'POST', body: JSON.stringify(body) });
      form.reset();
      showToast(assignment ? '已向 ' + result.assigned_count + ' 名成员布置作业' + (notify ? '，已通知班级群聊' : '')
        : '通知已发送到班级群聊');
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : '发布失败，请稍后重试');
    } finally { setBusy(false); }
  }
  return <section className="ws-panel">
    <h2>{assignment ? '布置作业' : '发布班级通知'}</h2>
    <p>{assignment ? '本班 ' + assignment.member_count + ' 名成员可在「我的任务」中查看和提交作业。'
      : '通知将以你的名义发送到所选班级的群聊。'}</p>
    <form className="ws-form" onSubmit={publish}>
      <label>{assignment ? '作业标题' : '通知标题'}
        <input name="title" maxLength={120} required placeholder={assignment ? '例如：第三章课后练习' : '例如：周五班会安排'} />
      </label>
      {assignment && <label>截止时间<input name="deadline" type="datetime-local" required /></label>}
      <label>{assignment ? '作业要求（选填）' : '通知内容'}
        <textarea name="content" rows={5} maxLength={4000} required={!assignment}
          placeholder={assignment ? '说明题目、提交内容和文件格式' : '写下需要同学们知道的事'} />
      </label>
      {assignment?.can_notify && <label className="workspace-check">
        <input name="notify" type="checkbox" />同时通知班级群聊
      </label>}
      {error && <p role="alert">{error}</p>}
      <div><button className="ws-button" disabled={busy}>{busy ? '发布中…' : assignment ? '发布作业' : '发送通知'}</button></div>
    </form>
  </section>;
}

function ReviewAssignments({ path }: { path: string }) {
  const { data, error, reload } = useApi(() => api<{ todos: TodoSummary[] }>(path), [path]);
  const [selected, setSelected] = useState('');
  if (selected) return <Submissions path={path + '/' + encodeURIComponent(selected)} back={() => {
    setSelected('');
    reload();
  }} />;
  return <section className="ws-panel">
    <div className="ws-panel-title">
      <h2>检查作业</h2>
      <button type="button" className="ws-button light" onClick={reload}>刷新进度</button>
    </div>
    {!data ? <LoadStatus error={error} reload={reload} /> : !data.todos.length ? <p>本班还没有布置作业。</p>
      : data.todos.map(todo => <div key={todo.id} className="desk-activity">
        <div><strong>{todo.title}</strong><small>截止 {formatDateFull(todo.deadline)}</small></div>
        <span>已交 {todo.done_count} / {todo.total_count}</span>
        <button type="button" className="ws-button light" onClick={() => setSelected(todo.id)}>查看提交</button>
      </div>)}
  </section>;
}

function Submissions({ path, back }: { path: string; back: () => void }) {
  const { data, error, reload } = useApi(() => api<Review>(path), [path]);
  const [status, setStatus] = useState('');
  const done = data?.participants.filter(person => person.status === 'done').length ?? 0;
  const matches = data?.participants.filter(person => !status || status === person.status);
  return <section className="ws-panel">
    <div className="ws-panel-title">
      <button type="button" className="ws-button light" onClick={back}>返回作业列表</button>
      <button type="button" className="ws-button light" onClick={reload}>刷新提交</button>
    </div>
    {!data ? <LoadStatus error={error} reload={reload} /> : <>
      <h2>{data.todo.title}</h2>
      <small>截止 {formatDateFull(data.todo.deadline)}</small>
      {data.todo.description && <p style={{ whiteSpace: 'pre-wrap' }}>{data.todo.description}</p>}
      <div className="rbac-actions" role="group" aria-label="按提交状态筛选">
        <button type="button" aria-pressed={!status} onClick={() => setStatus('')}>全部 {data.participants.length}</button>
        <button type="button" aria-pressed={status === 'done'} onClick={() => setStatus('done')}>已交 {done}</button>
        <button type="button" aria-pressed={status === 'pending'} onClick={() => setStatus('pending')}>未交 {data.participants.length - done}</button>
      </div>
      {matches?.map(person => <article className="rbac-row" key={person.account_id}>
        <div className="rbac-actions">
          <strong>{person.display_name}</strong>
          {person.student_no && <small>学号 {person.student_no}</small>}
          <small>{person.status === 'done' ? '已交 · ' + formatDate(person.submitted_at) : '未交'}</small>
        </div>
        {person.note && <div style={{ whiteSpace: 'pre-wrap' }}>{person.note}</div>}
        {person.original_filename && <a href={path + '/submissions/' + encodeURIComponent(person.account_id) + '/file'} download>
          下载附件 · {person.original_filename}
        </a>}
      </article>)}
      {!matches?.length && <p>暂无符合条件的成员。</p>}
    </>}
  </section>;
}

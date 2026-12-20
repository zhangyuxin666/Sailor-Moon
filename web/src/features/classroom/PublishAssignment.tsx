import { useState, type FormEvent } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { api } from '../../lib/api';
import { useToast } from '../../components/Toast';
import type { ClassInfo } from '../../types';

// 只向教师有管理权限的班级发布。学生名单和最终人数由服务端在发布事务中确定。
export default function PublishAssignment({ classes, onPublished }: {
  classes: ClassInfo[]; onPublished: (id: string) => void;
}) {
  const [params, setParams] = useSearchParams();
  const open = params.get('new') === '1';
  function setOpen(value: boolean) {
    const next = new URLSearchParams(params);
    if (value) next.set('new', '1');
    else next.delete('new');
    setParams(next, { replace: true });
  }
  const [roomId, setRoomId] = useState(classes.length === 1 ? classes[0].id : '');
  const room = classes.find(item => item.id === roomId);
  const [notify, setNotify] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const { showToast } = useToast();

  // 截止时间按用户输入的本地时间提交，和已有作业接口使用同一格式。
  async function publish(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!room || busy) return;
    const form = new FormData(event.currentTarget);
    const deadline = String(form.get('deadline'));
    const title = String(form.get('title')).trim();
    if (!title) return setError('请填写作业标题');
    if (!(Date.parse(deadline) > Date.now())) return setError('截止时间需要晚于当前时间');
    setBusy(true);
    setError('');
    try {
      const result = await api<{ id: string; assigned_count: number }>(
        '/classes/' + encodeURIComponent(room.id) + '/todos', {
          method: 'POST',
          body: JSON.stringify({ title, description: form.get('description'), deadline, kind: 'homework', notify_class: notify }),
        });
      showToast(`已向${room.name}的 ${result.assigned_count} 人发布作业${notify ? '，已通知班级群聊' : ''}`);
      setOpen(false);
      onPublished(result.id);
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : '发布失败，请稍后重试');
    } finally {
      setBusy(false);
    }
  }

  if (!classes.length) return <Link className="ws-button" to="/members?new=1">先创建班级</Link>;
  if (!open) return <button className="ws-button" onClick={() => { setError(''); setOpen(true); }}>＋ 布置作业</button>;
  return <section className="ws-panel" aria-label="布置作业">
    <h2>布置作业</h2>
    <form className="ws-form" onSubmit={publish}>
      <div className="ws-form-row">
        <label>发布班级<select required value={roomId} onChange={e => setRoomId(e.target.value)}>
          <option value="">选择班级</option>
          {classes.map(c => <option key={c.id} value={c.id}>{c.name}（{c.member_count} 人）</option>)}
        </select></label>
        <label>截止时间<input required type="datetime-local" name="deadline" /></label>
      </div>
      <label>作业标题<input required maxLength={120} name="title" placeholder="例如：第三章课后练习" /></label>
      <label>作业要求<textarea rows={4} maxLength={4000} name="description" placeholder="说明题目、提交内容和文件格式" /></label>
      <label className="workspace-check"><input type="checkbox" checked={notify} onChange={e => setNotify(e.target.checked)} />同时通知班级群聊</label>
      {room && <p>{room.member_count ? `将向${room.name}的 ${room.member_count} 名成员发布。学生可在「作业与待办」中提交。` : '班级还没有成员，请先在班级管理中添加学生。'}</p>}
      {error && <p role="alert">{error}</p>}
      <div className="ws-actions">
        <button className="ws-button" disabled={busy || !room?.member_count}>{busy ? '发布中…' : '发布作业'}</button>
        <button className="ws-button light" type="button" disabled={busy} onClick={() => setOpen(false)}>取消</button>
      </div>
    </form>
  </section>;
}

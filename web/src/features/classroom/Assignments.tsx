// 展示班级作业，支持提交或管理作业。

import Notifications from '../dashboard/Notifications';
import AssignmentAttachment, { attachmentKey } from '../../components/AssignmentAttachment';
import ExportActions from '../../components/ExportActions';
/**
 * 作业与待办页 /assignments
 * 管理者：查看完成进度、在班级群聊催交、查看提交详情
 * 参与者：查看作业、提交完成说明和文件
 */
import { useSearchParams } from 'react-router-dom';
import PublishAssignment from './PublishAssignment';
import { useEffect, useRef, useState, type FormEvent } from 'react';
import { api, useApi } from '../../lib/api';
import { useAuth } from '../../lib/auth';
import { useToast } from '../../components/Toast';
import DataState from '../../components/DataState';
import { formatDate } from '../../lib/utils';
import type { DashboardData, TodoDetail } from '../../types';

type Filter = 'all' | 'done' | 'pending';

interface RemindResult {
  message?: string;
  missing?: unknown[];
}

export default function Assignments({ embedded = false }: { embedded?: boolean }) {
  const { account } = useAuth();
  const { showToast } = useToast();
  const isManager = account?.role === 'manager';
  const [params, setParams] = useSearchParams();
  const requestedTodo = params.get('todo');
  const autoOpenedTodo = useRef<string | null>(null);

  const { data, loading, error, reload } = useApi<DashboardData>(() =>
    api<DashboardData>('/portal/dashboard'),
  );

  const [filter, setFilter] = useState<Filter>('all');
  const [detail, setDetail] = useState<TodoDetail | null>(null);
  const dialogRef = useRef<HTMLDialogElement>(null);
  const detailSequence = useRef(0);
  const draftSubmissions = useRef<Record<string, { note: string }>>({});
  const [detailLoading, setDetailLoading] = useState(false);
  const [detailError, setDetailError] = useState('');
  const [selectedTodoId, setSelectedTodoId] = useState<string | null>(null);
  const [reminding, setReminding] = useState(false);

  // 提交表单状态
  const [note, setNote] = useState('');
  const [attachmentId, setAttachmentId] = useState<string | null>(null);
  const [uploadBusy, setUploadBusy] = useState(false);
  const [attachmentPending, setAttachmentPending] = useState(false);
  const [submitting, setSubmitting] = useState(false);

  const todos = data?.todos ?? [];

  const filtered = todos.filter((t) => {
    if (filter === 'all') return true;
    if (isManager) {
      if (filter === 'done') return t.done_count === t.total_count;
      return (t.done_count ?? 0) < (t.total_count ?? 0);
    }
    if (filter === 'done') return t.my_status === 'done';
    return t.my_status === 'pending';
  });

  async function openDetail(id: string) {
    if (submitting || uploadBusy) return;
    const sequence = ++detailSequence.current;
    setSelectedTodoId(id);
    setDetail(null);
    setDetailError('');
    setDetailLoading(true);
    if (!dialogRef.current?.open) dialogRef.current?.showModal();
    try {
      const d = await api<TodoDetail>('/todos/' + encodeURIComponent(id));
      if (sequence !== detailSequence.current) return;
      setDetail(d);
      const draft = draftSubmissions.current[id];
      setNote(draft?.note ?? d.assignment?.note ?? '');
      setAttachmentId(null);
      setAttachmentPending(false);
    } catch (e) {
      if (sequence === detailSequence.current) {
        setDetailError(e instanceof Error ? e.message : '加载详情失败');
      }
    } finally {
      if (sequence === detailSequence.current) setDetailLoading(false);
    }
  }

  const composing = isManager && params.get('new') === '1';
  useEffect(() => {
    if (!requestedTodo) { autoOpenedTodo.current = null; return; }
    if (autoOpenedTodo.current === requestedTodo) return;
    if (!data?.todos?.some((item) => item.id === requestedTodo)) return;
    autoOpenedTodo.current = requestedTodo;
    void openDetail(requestedTodo);
  }, [requestedTodo, data?.todos]);

  function closeDialog() {
    if (!submitting && !uploadBusy) dialogRef.current?.close();
  }

  function finishClose() {
    if (requestedTodo) {
      const next = new URLSearchParams(params);
      next.delete('todo');
      setParams(next, { replace: true });
    }
    detailSequence.current += 1;
    setDetail(null);
    setSelectedTodoId(null);
    setDetailError('');
    setDetailLoading(false);
  }

  function changeNote(value: string) {
    setNote(value);
    if (selectedTodoId) draftSubmissions.current[selectedTodoId] = { note: value };
  }

  async function handleRemind(id: string) {
    if (reminding) return;
    setReminding(true);
    try {
      const r = await api<RemindResult>(`/todos/${id}/remind`, { method: 'POST' });
      showToast(
        r.missing?.length ? `已发送群提醒，仍有 ${r.missing.length} 人未交` : (r.message ?? '已提醒'),
      );
    } catch (e) {
      showToast(e instanceof Error ? e.message : '提醒失败', 'error');
    } finally {
      setReminding(false);
    }
  }

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    if (!detail || submitting || uploadBusy || attachmentPending) return;
    setSubmitting(true);
    try {
      const formData = new FormData();
      formData.append('note', note);
      if (attachmentId) formData.append('file_id', attachmentId);
      await api(`/todos/${detail.todo.id}/submit`, { method: 'POST', body: formData });
      delete draftSubmissions.current[detail.todo.id];
      try { localStorage.removeItem(attachmentKey(account!.id, String(detail.todo.id))); } catch { /* Storage may be unavailable. */ }
      dialogRef.current?.close();
      reload();
      showToast(detail.assignment?.status === 'done' ? '更新提交成功' : '提交成功');
    } catch (err) {
      showToast(err instanceof Error ? err.message : '提交失败', 'error');
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <>
      {!embedded && !composing && <header className="ws-header">
        <div>
          <p className="ws-kicker">ASSIGNMENTS</p>
          <h1>作业与待办</h1>
          <p>{isManager ? '查看班级作业进度并在班级群聊催交。' : '查看班级作业、截止时间和提交状态。'}</p>
        </div>
      </header>}

      {isManager && data && <PublishAssignment classes={data.classes ?? []}
        onPublished={id => { setFilter('all'); reload(); void openDetail(id); }} />}
      <DataState loading={loading} error={error} onRetry={reload} loadingText="正在加载作业…" />
      {!loading && !error && data && !composing && <section className="ws-panel" style={{ marginTop: 13 }}>
        <div className="ws-panel-title">
          <div>
            <h2>全部作业</h2>
            <p>{isManager ? '点击作业查看完成情况' : '点击作业查看详情或提交'}</p>
          </div>
          <select
            className="ws-select"
            aria-label="筛选作业状态"
            value={filter}
            onChange={(e) => setFilter(e.target.value as Filter)}
          >
            <option value="all">全部</option>
            <option value="pending">未完成</option>
            <option value="done">已完成</option>
          </select>
        </div>
        <div className="ws-list">
          {filtered.length === 0 && <div className="ws-empty">{filter === 'all' ? '暂无作业与待办' : '暂无符合条件的作业'}</div>}
          {filtered.map((t) => {
            const done = isManager
              ? (t.total_count ?? 0) > 0 && t.done_count === t.total_count
              : t.my_status === 'done';
            return (
              <button
                key={t.id}
                className="ws-list-item"
                disabled={detailLoading}
                onClick={() => openDetail(t.id)}
              >
                <span className={`ws-tag ${done ? 'green' : 'amber'}`}>
                  {isManager
                    ? `${t.done_count ?? 0}/${t.total_count ?? 0}`
                    : done
                      ? '已提交'
                      : '待完成'}
                </span>
                <span>
                  <strong>{t.title}</strong>
                  <small>
                    {t.class_name} · {formatDate(t.deadline)} 截止
                  </small>
                </span>
                <b>›</b>
              </button>
            );
          })}
        </div>
      </section>}

      {/* 通知与发布表单分开，避免长列表把发布按钮挤出首屏。 */}
      {isManager && !composing && <details className="ws-panel workspace-disclosure">
        <summary>我的变更通知</summary>
        <Notifications />
      </details>}

      <dialog
        ref={dialogRef}
        className="account-dialog scroll-dialog"
        aria-labelledby="assignment-dialog-title"
        style={{ width: 'min(850px, 92vw)' }}
        onClose={finishClose}
        onCancel={(event) => { if (submitting || uploadBusy) event.preventDefault(); }}
      >
        <header className="dialog-header">
          <strong id="assignment-dialog-title">作业详情</strong>
          <button type="button" className="dialog-close" aria-label="关闭作业详情" disabled={submitting || uploadBusy} onClick={closeDialog}>
            ×
          </button>
        </header>
        <div className="dialog-body">
        <DataState loading={detailLoading} error={detailError} loadingText="正在读取作业详情…"
          onRetry={() => { if (selectedTodoId) void openDetail(selectedTodoId); }} />
        {detail && !detailLoading && !detailError && (
          <>
            {isManager ? (
              <>
                <p className="ws-kicker">PROGRESS</p>
                <h2>{detail.todo.title}</h2>
                {detail.todo.description && <p>{detail.todo.description}</p>}
                <div className="publish-bar">
                  <button className="ws-button" disabled={reminding} onClick={() => handleRemind(detail.todo.id)}>
                    {reminding ? '正在发送…' : '在班级群聊催交'}
                  </button>
                </div>
                <ExportActions todoId={String(detail.todo.id)}/>
                <div style={{ overflow: 'auto' }}>
                  <table className="data-table">
                    <thead>
                      <tr>
                        <th>学号</th>
                        <th>姓名</th>
                        <th>状态</th>
                        <th>提交时间</th>
                        <th>文件</th>
                      </tr>
                    </thead>
                    <tbody>
                      {detail.participants.map((p) => (
                        <tr key={p.account_id}>
                          <td>{p.student_no || '-'}</td>
                          <td>{p.display_name}</td>
                          <td>
                            <span className={`ws-tag ${p.status === 'done' ? 'green' : 'amber'}`}>
                              {p.status === 'done' ? '完成' : '未完成'}
                            </span>
                          </td>
                          <td>{p.submitted_at ? formatDate(p.submitted_at) : '-'}</td>
                          <td>
                            {p.original_filename ? (
                              <a href={`/todos/${detail.todo.id}/submissions/${p.account_id}/file`}>
                                下载
                              </a>
                            ) : (
                              '-'
                            )}
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              </>
            ) : (
              <>
                <p className="ws-kicker">SUBMIT</p>
                <h2>{detail.todo.title}</h2>
                {detail.todo.description && <p>{detail.todo.description}</p>}
                {detail.assignment?.status === 'done' && <div className="reason-box" role="status">
                  <span className="ws-tag green">已提交</span>
                  {detail.assignment.submitted_at && <p>最近提交时间：{formatDate(detail.assignment.submitted_at)}</p>}
                  <p>可以修改说明或更换附件，再点击“更新提交”。</p>
                </div>}
                {Boolean(detail.assignment?.original_filename) && <p>已提交附件：<a href={`/todos/${encodeURIComponent(String(detail.todo.id))}/submissions/${encodeURIComponent(account!.id)}/file`}>{String(detail.assignment?.original_filename)}</a>。不选新附件将保留原附件。</p>}
                <form className="ws-form" onSubmit={handleSubmit}>
                  <label>
                    完成说明
                    <textarea
                      rows={4}
                      value={note}
                      disabled={submitting}
                      onChange={(e) => changeNote(e.target.value)}
                    />
                  </label>
                  <AssignmentAttachment key={account!.id + ':' + detail.todo.id} accountId={account!.id} todoId={String(detail.todo.id)}
                    disabled={submitting} onReady={setAttachmentId} onBusy={setUploadBusy} onPending={setAttachmentPending} />
                  <button className="ws-button" type="submit" disabled={submitting || uploadBusy || attachmentPending}>
                    {submitting ? (detail.assignment?.status === 'done' ? '更新中…' : '提交中…') : attachmentPending ? '请先完成附件上传或移除附件' : detail.assignment?.status === 'done' ? '更新提交' : '确认提交'}
                  </button>
                </form>
              </>
            )}
          </>
        )}
        </div>
      </dialog>
    </>
  );
}

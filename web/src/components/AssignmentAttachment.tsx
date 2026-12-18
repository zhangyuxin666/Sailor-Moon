import { useEffect, useRef, useState } from 'react';
import { api } from '../lib/api';

type Task = { upload_id?: string; file_id?: string; filename: string; sha256: string; size: number; chunk_size: number; total_chunks: number };
export const attachmentKey = (account: string, todo: string) => `assignment-attachment:${account}:${todo}`;
async function sha(blob: Blob) {
  return Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256', await blob.arrayBuffer()))).map(x => x.toString(16).padStart(2, '0')).join('');
}

export default function AssignmentAttachment({ accountId, todoId, disabled, onReady, onBusy, onPending }: {
  accountId: string; todoId: string; disabled: boolean; onReady: (id: string | null) => void; onBusy: (busy: boolean) => void; onPending: (pending: boolean) => void;
}) {
  const key = attachmentKey(accountId, todoId);
  const [task, setTask] = useState<Task | null>(() => {
    try { return JSON.parse(localStorage.getItem(key) || 'null'); } catch { return null; }
  });
  const [file, setFile] = useState<File | null>(null);
  const [busy, setBusy] = useState(false);
  const [progress, setProgress] = useState(0);
  const [message, setMessage] = useState('');
  const [error, setError] = useState('');
  const stop = useRef(false);
  const running = useRef(false);
  useEffect(() => { onReady(task?.file_id ?? null); }, [task?.file_id, onReady]);
  useEffect(() => { onPending(!task?.file_id && !!(task || file)); }, [task, file, onPending]);
  useEffect(() => () => { stop.current = true; }, []);
  function save(t: Task | null) {
    setTask(t);
    try { if (t) localStorage.setItem(key, JSON.stringify(t)); else localStorage.removeItem(key); } catch { /* 当前页仍可操作。 */ }
  }
  async function upload() {
    if (!file || running.current) return;
    running.current = true; stop.current = false; setBusy(true); onBusy(true); setError('');
    try {
      if (file.size <= 0 || file.size > 200 * 1024 * 1024) throw new Error('请选择 200 MB 以内的非空文件。');
      if (!/\.(pdf|docx?|xlsx?|pptx?|txt|zip|png|jpe?g)$/i.test(file.name)) throw new Error('支持文档、表格、演示稿、ZIP 和图片。');
      setMessage('正在校验附件…');
      const hash = await sha(file);
      if (stop.current) return;
      let current = task;
      if (current && (current.sha256 !== hash || current.size !== file.size)) throw new Error('请重选原文件继续上传，或先移除当前附件。');
      if (!current) {
        const result = await api<Task & { instant: boolean }>('/files/uploads', { method: 'POST', body: JSON.stringify({ filename: file.name, content_type: file.type, size: file.size, sha256: hash }) });
        current = { ...result, filename: file.name, sha256: hash, size: file.size };
        save(current);
      }
      if (!current.file_id) {
        const state = await api<{ uploaded: number[]; status: string }>(`/files/uploads/${current.upload_id}`);
        if (state.status !== 'uploading' && state.status !== 'done') throw new Error('任务不可继续，请移除后重新上传。');
        const sent = new Set(state.uploaded);
        setProgress(Math.round(sent.size / current.total_chunks * 100));
        for (let i = 0; state.status !== 'done' && i < current.total_chunks; i++) {
          if (stop.current) break;
          if (sent.has(i)) continue;
          setMessage(`正在上传附件 ${i + 1}/${current.total_chunks}`);
          const chunk = file.slice(i * current.chunk_size, Math.min(file.size, (i + 1) * current.chunk_size));
          await api(`/files/uploads/${current.upload_id}/chunks/${i}`, { method: 'PUT', headers: { 'Content-Type': 'application/octet-stream', 'X-Chunk-Sha256': await sha(chunk) }, body: chunk });
          sent.add(i); setProgress(Math.round(sent.size / current.total_chunks * 100));
        }
        if (stop.current) { setMessage('已暂停；刷新后重选原文件即可继续。'); return; }
        setMessage('正在校验附件…');
        const result = await api<{ file_id: string }>(`/files/uploads/${current.upload_id}/complete`, { method: 'POST' });
        current = { ...current, file_id: result.file_id }; save(current);
      }
      setProgress(100); onReady(current.file_id!); setMessage('附件已就绪，确认提交后才会交给管理者。');
    } catch (e) { setError(e instanceof Error ? e.message : '上传失败，可重试继续。'); }
    finally { running.current = false; setBusy(false); onBusy(false); }
  }
  async function remove() {
    if (running.current) return;
    running.current = true; setBusy(true); onBusy(true); setError('');
    try {
      if (task?.upload_id && !task.file_id) await api(`/files/uploads/${task.upload_id}`, { method: 'DELETE' });
      // 已上传文件仍保留在个人文件空间，移除附件只清除本次作业的草稿关联。
      save(null); onReady(null); setFile(null); setProgress(0); setMessage('');
    } catch (e) { setError(e instanceof Error ? e.message : '移除失败'); }
    finally { running.current = false; setBusy(false); onBusy(false); }
  }
  return <section aria-label="作业附件" className="reason-box">
    <strong>作业附件（可选）</strong>
    <p>支持文档、ZIP 和图片，最大 200 MB，受剩余空间限制。上传后请确认提交。</p>
    {task && <p>{task.filename} · {task.file_id ? '已就绪，等待提交' : '已保留上传进度；请重选原文件继续'}</p>}
    {!task?.file_id && <label>选择附件<input type="file" accept=".pdf,.doc,.docx,.xls,.xlsx,.ppt,.pptx,.txt,.zip,.png,.jpg,.jpeg" disabled={disabled || busy} onChange={e => setFile(e.target.files?.[0] ?? null)} /></label>}
    {(busy || progress > 0) && <progress aria-label="附件上传进度" value={progress} max={100} style={{ width: '100%' }} />}
    <p role="status">{message}</p>{error && <p role="alert">{error}</p>}
    <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
      {!task?.file_id && <button type="button" className="ws-button light" disabled={!file || busy || disabled} onClick={upload}>{task ? '继续上传附件' : '上传附件'}</button>}
      {busy && <button type="button" className="ws-button light" onClick={() => { stop.current = true; setMessage('当前操作结束后暂停…'); }}>暂停上传</button>}
      {task && <button type="button" className="ws-button light" disabled={busy || disabled} onClick={remove}>移除附件</button>}
    </div>
    {!task?.file_id && (task || file) && <p>尚未上传完成的附件不会随作业提交。</p>}
  </section>;
}

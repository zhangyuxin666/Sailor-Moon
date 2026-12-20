import { useEffect, useRef, useState } from 'react';
import { api, useApi } from '../../lib/api';
import { useAuth } from '../../lib/auth';
import DataState from '../../components/DataState';

type Upload = { upload_id: string; filename: string; sha256: string; size: number; chunk_size: number; total_chunks: number };
type Asset = { id: string; original_filename: string; size_bytes: number };
type Progress = { uploaded: number[]; status: string };
const sizeText = (n: number) => `${(n / 1024 / 1024).toFixed(1)} MB`;
async function digest(blob: Blob) {
  return Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256', await blob.arrayBuffer())))
    .map(n => n.toString(16).padStart(2, '0')).join('');
}

export default function Files() {
  const { account } = useAuth();
  const key = `activity-upload:${account?.id}`;
  const [file, setFile] = useState<File | null>(null);
  const [task, setTask] = useState<Upload | null>(null);
  const [percent, setPercent] = useState(0);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState('');
  const [error, setError] = useState('');
  const stop = useRef(false);
  const locked = useRef(false);
  const mounted = useRef(true);
  const { data, loading, error: listError, reload } = useApi<{ files: Asset[] }>(() => api('/files/mine'), [account?.id]);
  useEffect(() => {
    mounted.current = true;
    try { const saved = localStorage.getItem(key); if (saved) setTask(JSON.parse(saved)); } catch { /* 存储不可用时仍可上传。 */ }
    return () => { mounted.current = false; stop.current = true; };
  }, [key]);
  function remember(value: Upload | null) {
    setTask(value);
    try { if (value) localStorage.setItem(key, JSON.stringify(value)); else localStorage.removeItem(key); } catch { /* 当前页面仍保留任务。 */ }
  }
  // 用文件摘要识别原文件，续传时根据服务端记录补传缺失或校验失败的分片。
  async function upload() {
    if (!file || locked.current) return;
    locked.current = true; stop.current = false; setBusy(true); setError('');
    try {
      // 整文件哈希用于秒传和确认恢复时选中的是同一份文件，限制前端内存占用。
      if (file.size === 0 || file.size > 200 * 1024 * 1024) throw new Error('请选择 200 MB 以内的非空文件。');
      setMessage('正在校验文件…');
      const sha256 = await digest(file);
      if (stop.current) { setMessage('已暂停，可继续上传。'); return; }
      let current = task;
      if (current && (current.sha256 !== sha256 || current.size !== file.size)) throw new Error('请选择与待续传任务内容相同的原文件，或先取消任务。');
      if (!current) {
        const result = await api<Upload & { instant: boolean }>('/files/uploads', { method: 'POST', body: JSON.stringify({ filename: file.name, size: file.size, content_type: file.type, sha256 }) });
        if (result.instant) { setPercent(100); setMessage('上传完成，已复用相同文件。'); reload(); return; }
        current = { ...result, filename: file.name, sha256, size: file.size };
        remember(current);
      }
      const status = await api<Progress>(`/files/uploads/${current.upload_id}`);
      if (status.status === 'done') { remember(null); setPercent(100); setMessage('文件已上传完成。'); reload(); return; }
      if (status.status !== 'uploading') throw new Error('上传任务不可继续，请取消任务后重试。');
      const uploaded = new Set(status.uploaded);
      setPercent(Math.round(uploaded.size / current.total_chunks * 100));
      for (let index = 0; index < current.total_chunks; index++) {
        if (stop.current) break;
        if (uploaded.has(index)) continue;
        setMessage(`正在上传第 ${index + 1} / ${current.total_chunks} 片`);
        const chunk = file.slice(index * current.chunk_size, Math.min(file.size, (index + 1) * current.chunk_size));
        await api(`/files/uploads/${current.upload_id}/chunks/${index}`, { method: 'PUT', headers: { 'Content-Type': 'application/octet-stream', 'X-Chunk-Sha256': await digest(chunk) }, body: chunk });
        uploaded.add(index);
        if (mounted.current) setPercent(Math.round(uploaded.size / current.total_chunks * 100));
      }
      if (stop.current) { if (mounted.current) setMessage('已暂停，已完成的分片会保留。'); return; }
      setMessage('正在合并并校验文件…');
      await api(`/files/uploads/${current.upload_id}/complete`, { method: 'POST' });
      remember(null); setFile(null); setPercent(100); setMessage('上传完成。'); reload();
    } catch (e) { if (mounted.current) setError(e instanceof Error ? e.message : '上传失败，请重试继续上传。'); }
    finally { locked.current = false; if (mounted.current) setBusy(false); }
  }
  async function cancel() {
    if (!task || locked.current) return;
    locked.current = true; setBusy(true); setError('');
    try { await api(`/files/uploads/${task.upload_id}`, { method: 'DELETE' }); remember(null); setPercent(0); setMessage('已取消上传。'); }
    catch (e) { setError(e instanceof Error ? e.message : '取消失败'); }
    finally { locked.current = false; setBusy(false); }
  }
  async function remove(id: string) {
    if (!window.confirm('确定删除这个文件？')) return;
    try { await api(`/files/${id}`, { method: 'DELETE' }); reload(); }
    catch (e) { setError(e instanceof Error ? e.message : '删除失败'); }
  }
  return <div className="workspace-page">
    <header className="ws-header"><div><p className="ws-kicker">MY FILES</p><h1>我的文件</h1><p>上传资料，随时暂停，下次接着传。</p></div></header>
    <section className="ws-panel" aria-label="上传文件">
      <div className="ws-panel-title"><h2>{task ? '继续上传' : '上传文件'}</h2><span>单文件最大 200 MB，受账号剩余额度限制</span></div>
      {task && <p>待续传：{task.filename} · {sizeText(task.size)}。刷新或重新进入后，请重新选择原文件。</p>}
      <label className="ws-form">选择文件<input type="file" disabled={busy} onChange={e => { setFile(e.target.files?.[0] ?? null); setError(''); }} /></label>
      {file && <p>{file.name} · {sizeText(file.size)}</p>}
      <progress aria-label="上传进度" value={percent} max={100} style={{ width: '100%', accentColor: '#668951' }} />
      <p role="status" aria-live="polite">{message || (task ? '已保留上次上传任务。' : '选择文件后开始上传。')} {percent > 0 && `${percent}%`}</p>
      {error && <p role="alert">{error}</p>}
      <div style={{ display: 'flex', gap: 10, flexWrap: 'wrap' }}>
        <button className="ws-button" disabled={!file || busy} onClick={upload}>{task ? '继续上传' : '开始上传'}</button>
        {busy && <button className="ws-button light" onClick={() => { stop.current = true; setMessage('当前操作结束后暂停…'); }}>暂停</button>}
        {task && <button className="ws-button light" disabled={busy} onClick={cancel}>取消任务</button>}
      </div>
    </section>
    <section className="ws-panel" aria-label="已上传文件">
      <div className="ws-panel-title"><h2>已上传文件</h2><button className="ws-button light" onClick={reload} disabled={loading}>刷新</button></div>
      <DataState loading={loading} error={listError} onRetry={reload} empty={!loading && !listError && !data?.files.length} emptyText="还没有文件，上传第一份资料吧。" />
      <div className="ws-list">{data?.files.map(item => <article className="ws-list-item workspace-row" key={item.id}>
        <span style={{ minWidth: 0, overflowWrap: 'anywhere' }}><strong>{item.original_filename}</strong><small> · {sizeText(item.size_bytes)}</small></span>
        <div style={{ display: 'flex', gap: 8 }}><a className="ws-button light" href={`/files/${encodeURIComponent(item.id)}/download`}>下载</a><button className="ws-button light" onClick={() => remove(item.id)}>删除</button></div>
      </article>)}</div>
    </section>
  </div>;
}

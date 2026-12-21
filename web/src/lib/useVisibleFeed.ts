import { useCallback, useEffect, useRef, useState } from 'react';
import { api } from './api';

// 后台刷新保留快照；失败单独提示，避免把请求失败误显示成零数据。
export function useVisibleFeed<T>(path: string | null, accountId?: string, intervalMs = 30_000) {
  const [data, setData] = useState<T | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [updated, setUpdated] = useState<Date | null>(null);
  const controller = useRef<AbortController | null>(null);
  const reload = useCallback(async () => {
    controller.current?.abort();
    if (!path) return;
    const request = new AbortController(); controller.current = request;
    setLoading(true);
    try {
      const next = await api<T>(path, { signal: request.signal });
      if (!request.signal.aborted) { setData(next); setError(null); setUpdated(new Date()); }
    } catch (e) { if (!request.signal.aborted) setError(e instanceof Error ? e.message : '刷新失败'); }
    finally { if (!request.signal.aborted) setLoading(false); }
  }, [path, accountId]);
  useEffect(() => {
    setData(null); setUpdated(null); setError(null); void reload();
    if (!path) return;
    const refreshVisible = () => { if (document.visibilityState === 'visible') void reload(); };
    const timer = window.setInterval(refreshVisible, intervalMs);
    document.addEventListener('visibilitychange', refreshVisible);
    return () => { controller.current?.abort(); window.clearInterval(timer); document.removeEventListener('visibilitychange', refreshVisible); };
  }, [reload, path, intervalMs]);
  return { data, loading, error, updated, reload };
}

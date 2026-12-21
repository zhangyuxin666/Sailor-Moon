/**
 * API 请求层
 * 封装 fetch，统一处理 JSON / 错误 / 会话 cookie（credentials: 'include'）。
 * 对应旧 frontend 中 App.api() 和 api() 函数。
 */
import { useState, useEffect, useCallback, useRef } from 'react';
import { sessionRequired } from './session-policy';

export interface ApiError extends Error {
  data?: unknown;
  status?: number;
  code?: string;
}

/**
 * 发起 API 请求。
 * - 默认带 cookie（同源会话）
 * - 默认声明 JSON 类型，调用方负责序列化 body
 * - 自动解析 JSON 或文本响应
 * - 非 2xx 抛出 ApiError，message 取后端 detail 字段
 */
export async function api<T = unknown>(
  path: string,
  options: RequestInit = {},
): Promise<T> {
  const headers = new Headers(options.headers);

  // FormData 时让浏览器自动设置 Content-Type（含 boundary）
  if (!(options.body instanceof FormData) && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json');
  }

  const response = await fetch(path, {
    ...options,
    headers,
    credentials: 'include',
  });

<<<<<<< Updated upstream
  const contentType = response.headers.get('content-type') || '';
  const data: unknown = contentType.includes('application/json')
    ? await response.json()
    : await response.text();
=======
  // 根据响应类型解析 JSON 或文本。保存授权等接口可能只返回成功状态和空响应体。
  const contentType = response.headers.get('content-type')?.split(';')[0].trim().toLowerCase();
  const body = await response.text();
  let data: unknown = body;
  if (contentType === 'application/json' || contentType?.endsWith('+json')) {
    try {
      data = body.trim() ? JSON.parse(body) : '';
    } catch (error) {
      if (response.ok) throw error;
      // 代理返回残缺 JSON 时仍按 HTTP 状态处理会话失效等错误。
      data = null;
    }
  }
>>>>>>> Stashed changes

  if (!response.ok) {
    const detail =
      (data as { detail?: string })?.detail ||
      (typeof data === 'string' ? data : '') ||
      `请求失败（${response.status}）`;
    const message = Array.isArray(detail)
      ? (detail as Array<{ msg: string }>).map((i) => i.msg).join('；')
      : String(detail);
    const error = new Error(message) as ApiError;
    error.status = response.status;
    error.code = (data as { code?: string })?.code;
    error.data = data;
    if (error.code === 'password_change_required') {
      window.dispatchEvent(new Event('activity:password-change-required'));
    }
    if (sessionRequired(path, response.status, error.code, message)) {
      window.dispatchEvent(new Event('activity:authentication-required'));
    }
    throw error;
  }

  return data as T;
}

/**
 * React Hook：封装数据加载状态。
 * 用法：const { data, loading, error, reload } = useApi(() => api<DashboardData>('/portal/dashboard'));
 *
 * @param fetcher 返回 Promise 的函数
 * @param deps 依赖数组，变化时重新加载
 */
export function useApi<T>(
  fetcher: () => Promise<T>,
  deps: unknown[] = [],
): {
  data: T | null;
  loading: boolean;
  error: string | null;
  reload: () => void;
} {
  const [data, setData] = useState<T | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const mountedRef = useRef(true);
  const requestSequence = useRef(0);

  // eslint-disable-next-line react-hooks/exhaustive-deps
  const load = useCallback(async () => {
    const sequence = ++requestSequence.current;
    setLoading(true);
    setData(null);
    setError(null);
    try {
      const result = await fetcher();
      if (mountedRef.current && sequence === requestSequence.current) {
        setData(result);
      }
    } catch (e) {
      if (mountedRef.current && sequence === requestSequence.current) {
        setError(e instanceof Error ? e.message : '请求失败');
      }
    } finally {
      if (mountedRef.current && sequence === requestSequence.current) {
        setLoading(false);
      }
    }
  }, deps);

  useEffect(() => {
    mountedRef.current = true;
    load();
    return () => {
      mountedRef.current = false;
      requestSequence.current += 1;
    };
  }, [load]);

  return { data, loading, error, reload: load };
}

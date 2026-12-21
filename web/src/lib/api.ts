/**
 * API 请求层
 * 封装 fetch，统一处理 JSON / 错误 / 会话 cookie（credentials: 'include'）。
 * 对应旧 frontend 中 App.api() 和 api() 函数。
 */
import { useState, useEffect, useCallback, useRef } from 'react';
import { sessionRequired } from './session-policy';

// 与 HTTP 状态一起保留业务错误码，区分重新登录、强制改密、权限不足和版本冲突。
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

  // credentials 让浏览器按 Cookie 规则自动携带会话。脚本无需读取 HttpOnly 中的 JWT。
  const response = await fetch(path, {
    ...options,
    headers,
    credentials: 'include',
  });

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

  // 非成功状态先提取统一的 detail 字段，兼容旧接口返回的文本与多条字段校验错误。
  if (!response.ok) {
    const detail =
      (data as { detail?: string })?.detail ||
      (typeof data === 'string' ? data : '') ||
      `请求失败（${response.status}）`;
    const message = Array.isArray(detail)
      ? (detail as Array<{ msg: string }>).map((i) => i.msg).join('；')
      : String(detail);
    // 将 HTTP 状态和业务码附到 Error 对象。加密表单依靠 status 判断是否需要重取版本。
    const error = new Error(message) as ApiError;
    error.status = response.status;
    error.code = (data as { code?: string })?.code;
    error.data = data;
    // 临时密码受限时通知认证上下文切换到强制改密状态。
    if (error.code === 'password_change_required') {
      window.dispatchEvent(new Event('activity:password-change-required'));
    }
    // 只有认证失效才触发重新登录事件。普通权限不足仍通过 throw 交给调用组件展示。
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
  // useApi 把加载过程、结果和错误保存在同一处，供动态菜单和各业务页复用。
  const [data, setData] = useState<T | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const mountedRef = useRef(true);
  const requestSequence = useRef(0);

  // eslint-disable-next-line react-hooks/exhaustive-deps
  const load = useCallback(async () => {
    // 给每次加载分配序号，较旧的请求即使后返回也无法覆盖当前结果。
    const sequence = ++requestSequence.current;
    // 重新加载时清空旧数据，避免切换组织后暂时显示上个组织的列表。
    setLoading(true);
    setData(null);
    setError(null);
    try {
      const result = await fetcher();
      // 组件仍挂载且序号对应最新请求时才展示结果，防止较慢的旧请求覆盖刚更新的授权。
      if (mountedRef.current && sequence === requestSequence.current) {
        setData(result);
      }
    } catch (e) {
      // 旧请求的报错同样不能覆盖新结果。
      if (mountedRef.current && sequence === requestSequence.current) {
        setError(e instanceof Error ? e.message : '请求失败');
      }
    } finally {
      // 只由最后发出的请求结束加载，防止较早完成的请求提前隐藏加载提示。
      if (mountedRef.current && sequence === requestSequence.current) {
        setLoading(false);
      }
    }
  }, deps);

  // 查询条件改变会重新执行 load；清理时增加序号，让尚未结束的请求自行失效。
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

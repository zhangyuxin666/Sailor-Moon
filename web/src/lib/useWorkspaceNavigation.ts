import { createContext, useEffect, useRef, useState } from 'react';
import type { Scope } from '../features/account/Workspace';
import { api } from './api';

type Navigation = {
  account_id: string;
  menus: { to: string; label: string; icon: string }[];
  scopes: Scope[];
};
type Feed = { live: 'connecting' | 'live' | 'offline'; revision: number };
const initialFeed: Feed = { live: 'connecting', revision: 0 };
export const NotificationFeed = createContext(initialFeed);

// 整个登录页面共用一条事件流。收到的只是变更信号，权限始终从当前账号的工作台重新读取。
export function useWorkspaceNavigation(accountId: string | undefined, enabled: boolean) {
  const [snapshot, setSnapshot] = useState<Navigation | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [feed, setFeed] = useState(initialFeed);
  const refresh = useRef<() => void>(() => {});
  useEffect(() => {
    if (!enabled || !accountId) return;
    let stopped = false;
    let current: AbortController | undefined;
    let connected = false;
    let needsUpdate = false;
    let retry: number | undefined;
    const stream = new EventSource('/notifications/stream', { withCredentials: true });

    async function check(changed = false) {
      if (stopped || (!changed && document.hidden)) return;
      // 后到的推送必须绕过正在执行的旧查询，普通的聚焦与定时检查则合并。
      if (current && !changed) return;
      current?.abort();
      const request = current = new AbortController();
      needsUpdate ||= changed;
      window.clearTimeout(retry);
      try {
        const next = await api<Navigation>('/auth/workspace', { signal: request.signal, cache: 'no-store' });
        if (stopped || request.signal.aborted) return;
        if (next.account_id !== accountId) {
          // 另一个标签页已切换登录账号，不能混用两个账号的数据。
          window.location.reload();
          return;
        }
        needsUpdate = false;
        setError(null);
        // 无变化时保留对象引用，不重置正在填写的作业、通知或角色表单。
        setSnapshot(previous => {
          if (previous?.account_id !== accountId) return next;
          const scopes = next.scopes.map(scope => {
            const prior = previous.scopes.find(item => item.id === scope.id);
            return prior && JSON.stringify(prior) === JSON.stringify(scope) ? prior : scope;
          });
          return scopes.length === previous.scopes.length && scopes.every((s, i) => s === previous.scopes[i])
            && JSON.stringify(previous.menus) === JSON.stringify(next.menus) ? previous : { ...next, scopes };
        });
      } catch (cause) {
        if (stopped || request.signal.aborted) return;
        // 已知权限发生变化但无法核实时，先收起旧内容，等连接恢复再查询。
        if (needsUpdate) setSnapshot(null);
        setError(cause instanceof Error ? cause.message : '权限加载失败');
        retry = window.setTimeout(() => void check(), 5000);
      } finally {
        if (current === request) current = undefined;
      }
    }

    const reconcile = () => void check();
    refresh.current = reconcile;
    stream.addEventListener('ready', () => {
      connected = true;
      setFeed(old => ({ live: 'live', revision: old.revision + 1 }));
      // 建连前或断线期间的更新可能没有收到，即使旧请求还在路上也要重新核实。
      void check(true);
    });
    stream.addEventListener('workspace', () => void check(true));
    stream.addEventListener('message', () => setFeed(old => ({ live: 'live', revision: old.revision + 1 })));
    stream.onerror = () => {
      connected = false;
      setFeed(old => ({ ...old, live: 'offline' }));
    };
    // 支持手机切回前台、网络恢复以及浏览器从页面缓存恢复。
    window.addEventListener('focus', reconcile);
    window.addEventListener('online', reconcile);
    window.addEventListener('pageshow', reconcile);
    document.addEventListener('visibilitychange', reconcile);
    let ticks = 0;
    const timer = window.setInterval(() => {
      // 流中断时短轮询兜底，连接正常时也偶尔补查数据库监听重连期间的遗漏。
      if (!connected || ++ticks >= 12) { ticks = 0; reconcile(); }
    }, 5000);
    reconcile();
    return () => {
      stopped = true;
      stream.close();
      current?.abort();
      window.clearTimeout(retry);
      window.clearInterval(timer);
      window.removeEventListener('focus', reconcile);
      window.removeEventListener('online', reconcile);
      window.removeEventListener('pageshow', reconcile);
      document.removeEventListener('visibilitychange', reconcile);
    };
  }, [accountId, enabled]);

  const data = snapshot?.account_id === accountId ? snapshot : null;
  return { feed, nav: { data, loading: !data && !error, error, reload: () => refresh.current() } };
}

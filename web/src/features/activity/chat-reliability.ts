// 每次进入班级创建独立的连接、同步游标和定时器。消息正文始终走 HTTP。
type Row = { sequence: number };
type Options<T extends Row> = {
  url: string;
  read: (after: number | undefined, signal: AbortSignal) => Promise<T[]>;
  append: (batch: T[]) => void;
  error: (message: string) => void;
  status: (text: string) => void;
};

export function retryDelay(count: number) {
  const base = Math.min(1000 * 2 ** count, 30000);
  // 在上限附近仍保留随机性，避免大量窗口同一时刻重新握手。
  return Math.round(base * (0.8 + Math.random() * 0.2));
}

export function mergeMessages<T extends Row>(current: T[], incoming: T[]) {
  // sequence 是班级内唯一的序号。历史页和增量页共用同一合并规则。
  const rows = new Map(current.map(row => [row.sequence, row]));
  for (const row of incoming) rows.set(row.sequence, row);
  return [...rows.values()].sort((a, b) => a.sequence - b.sequence);
}

export function startChat<T extends Row>({ url, read, append, error, status }: Options<T>) {
  const controller = new AbortController();
  const { signal } = controller;
  let socket: WebSocket | undefined;
  let reconnect: number | undefined;
  let heartbeat: number | undefined;
  let deadline: number | undefined;
  let attempts = 0;
  let cursor: number | undefined;
  let syncing = false;
  let pending = false;

  // 不等待旧连接的 close 事件。先撤销所有权，再关闭，迟到的回调由身份检查过滤。
  function detach() {
    window.clearInterval(heartbeat);
    window.clearTimeout(deadline);
    deadline = undefined;
    const old = socket;
    socket = undefined;
    old?.close();
  }

  function stop() {
    controller.abort();
    window.clearTimeout(reconnect);
    window.clearInterval(refresh);
    window.removeEventListener('offline', offline);
    window.removeEventListener('online', online);
    detach();
  }

  function denied() {
    stop();
    status('实时连接已停止，请检查登录状态或班级权限');
  }

  // 所有增量触发共用一个请求循环。请求期间的多个通知合并为一次尾随查询。
  async function sync() {
    if (signal.aborted) return;
    pending = true;
    if (syncing) return;
    syncing = true;
    try {
      while (pending && !signal.aborted) {
        pending = false;
        try {
          const batch = await read(cursor, signal);
          if (signal.aborted) return;
          if (batch.length) append(batch);
          // 首次只读最近 30 条，之后按服务端上限 100 条连续补页。
          const next = Math.max(cursor ?? 0, ...batch.map(row => row.sequence));
          if (cursor !== undefined && next > cursor && batch.length === 100) pending = true;
          cursor = next;
          error('');
        } catch (reason) {
          if (signal.aborted) return;
          error(reason instanceof Error ? reason.message : '消息加载失败');
          const code = (reason as { status?: number })?.status;
          if (code === 401 || code === 403) denied();
        }
      }
    } finally {
      syncing = false;
    }
  }

  function offline() {
    window.clearTimeout(reconnect);
    reconnect = undefined;
    detach();
    status('网络离线，恢复后自动重连');
  }

  function online() {
    if (socket || signal.aborted) return;
    window.clearTimeout(reconnect);
    reconnect = undefined;
    connect();
  }

  function retry() {
    if (signal.aborted || reconnect !== undefined) return;
    detach();
    if (!navigator.onLine) return offline();
    const delay = retryDelay(attempts++);
    status(`实时连接异常，${(delay / 1000).toFixed(1)} 秒后重连（第 ${attempts} 次）`);
    reconnect = window.setTimeout(() => {
      reconnect = undefined;
      connect();
    }, delay);
  }

  function connect() {
    if (signal.aborted || socket) return;
    if (!navigator.onLine) return offline();
    status(attempts ? '正在重连…' : '正在连接…');
    let current: WebSocket;
    try {
      current = new WebSocket(url);
    } catch {
      retry();
      return;
    }
    socket = current;
    // 握手卡住也要恢复。成功升级后，改由每次 ping 的响应期限检测假连接。
    deadline = window.setTimeout(retry, 10000);
    current.onopen = () => {
      if (current !== socket) return;
      window.clearTimeout(deadline);
      deadline = undefined;
      status('实时连接已建立');
      void sync();
      heartbeat = window.setInterval(() => {
        if (current !== socket) return;
        if (deadline !== undefined || current.readyState !== WebSocket.OPEN) return retry();
        deadline = window.setTimeout(retry, 10000);
        try {
          current.send('ping');
        } catch {
          retry();
        }
      }, 20000);
    };
    current.onmessage = event => {
      if (current !== socket) return;
      if (event.data === 'pong' && deadline !== undefined) {
        // 至少存活一个心跳周期且收到对应响应，才视为稳定，短连不清零。
        window.clearTimeout(deadline);
        deadline = undefined;
        attempts = 0;
      } else if (event.data === 'messages_changed') {
        void sync();
      }
    };
    // 浏览器在 error 后触发 close，统一由 close 读取关闭码并决定是否重试。
    current.onclose = event => {
      if (current !== socket) return;
      if ([1008, 4401, 4403].includes(event.code)) denied();
      else retry();
    };
  }

  const refresh = window.setInterval(sync, 15000);
  window.addEventListener('offline', offline);
  window.addEventListener('online', online);
  void sync();
  connect();
  return { sync, stop };
}

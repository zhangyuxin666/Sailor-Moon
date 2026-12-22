// 提供班级聊天室切换、消息历史与发送，通过 WebSocket 通知和 HTTP 查询同步消息。

import { useEffect, useRef, useState, type FormEvent } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { mergeMessages, startChat } from './chat-reliability';
import DataState from '../../components/DataState';
import { api, useApi } from '../../lib/api';
import { useAuth } from '../../lib/auth';
import '../../styles/class-chat.css';

type Room = { id: string; name: string };
type Message = {
  sequence: number;
  sender_id: string;
  sender_name: string;
  body: string;
  is_notice?: boolean;
  todo_id?: string;
  created_at: string;
};

const timeFormat = new Intl.DateTimeFormat('zh-CN', {
  month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit',
});

export default function ClassChat() {
  // 后端根据名册和管理权限返回当前账号可进入的班级群聊。
  const { data, loading, error, reload } = useApi(() => api<{ rooms: Room[] }>('/api/chat/rooms'));
  const [params] = useSearchParams();
  const requestedRoom = params.get('class') ?? '';
  const [selectedRoom, setSelectedRoom] = useState('');
  const rooms = data?.rooms ?? [];
  const room = rooms.find((item) => item.id === selectedRoom)
    ?? rooms.find((item) => item.id === requestedRoom)
    ?? rooms[0];

  return (
    <>
      <header className="ws-header">
        <h1>班级群聊</h1>
      </header>
      <DataState loading={loading} error={error} onRetry={reload}
        empty={!!data && rooms.length === 0} emptyText="班级列表为空。请班级管理员确认你已加入班级。" />
      {room && (
        <section className="ws-panel class-chat">
          <label className="class-chat-room">
            班级
            <select value={room.id} onChange={(event) => setSelectedRoom(event.target.value)}>
              {rooms.map((item) => <option key={item.id} value={item.id}>{item.name}</option>)}
            </select>
          </label>
          <Conversation key={room.id} roomId={room.id} />
        </section>
      )}
    </>
  );
}

function Conversation({ roomId }: { roomId: string }) {
  const { account } = useAuth();
  // 每个班一个群聊，前端的 roomId 就是后端的 classId。
  const endpoint = `/api/chat/rooms/${encodeURIComponent(roomId)}/messages`;
  const [messages, setMessages] = useState<Message[]>([]);
  const [loading, setLoading] = useState(true);
  const [connection, setConnection] = useState('正在连接…');
  const [historyError, setHistoryError] = useState('');
  const [draft, setDraft] = useState('');
  const [sendError, setSendError] = useState('');
  const [sending, setSending] = useState(false);
  const [loadingOlder, setLoadingOlder] = useState(false);
  const retry = useRef<{ body: string; id: string } | null>(null);
  const synchronize = useRef<() => void>(() => {});
  const messageList = useRef<HTMLDivElement>(null);
  const newestSequence = messages[messages.length - 1]?.sequence;
  // 【群聊入口】进入班级后调用 startChat 管理连接，并提供按游标读取消息的 HTTP 请求。（连接路径：WebSocket代理；读取消息：查询接口）
  useEffect(() => {
    const url = new URL('/ws/chat', window.location.href);
    url.protocol = url.protocol === 'https:' ? 'wss:' : 'ws:';
    url.searchParams.set('classId', roomId);
    const chat = startChat<Message>({
      url: url.href,
      status: setConnection,
      read: async (after, signal) => {
        const path = after === undefined ? endpoint : `${endpoint}?after=${after}`;
        return (await api<{ messages: Message[] }>(path, { signal })).messages;
      },
      append: batch => setMessages(previous => mergeMessages(previous, batch)),
      error: message => {
        setHistoryError(message);
        setLoading(false);
      },
    });
    synchronize.current = chat.sync;
    return () => {
      synchronize.current = () => {};
      chat.stop();
    };
  }, [endpoint, roomId]);

  useEffect(() => {
    const list = messageList.current;
    if (list && newestSequence !== undefined) list.scrollTop = list.scrollHeight;
  }, [newestSequence]);

  async function loadOlder() {
    if (loadingOlder || !messages.length) return;
    const list = messageList.current;
    const previousHeight = list?.scrollHeight ?? 0;
    const previousTop = list?.scrollTop ?? 0;
    setLoadingOlder(true);
    try {
      const { messages: earlier } = await api<{ messages: Message[] }>(`${endpoint}?before=${messages[0].sequence}`);
      setMessages((previous) => mergeMessages(previous, earlier));
      setHistoryError('');
      // 翻看更早的消息时保留原来可见的位置，避免列表插入历史消息后跳动。
      requestAnimationFrame(() => {
        if (list) list.scrollTop = previousTop + list.scrollHeight - previousHeight;
      });
    } catch (error) {
      setHistoryError(error instanceof Error ? error.message : '历史消息加载失败');
    } finally {
      setLoadingOlder(false);
    }
  }

  async function send(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const body = draft.trim();
    if (!body || sending) return;
    // 相同正文发送失败后复用消息 ID，服务端可返回已写入的消息。
    const previous = retry.current;
    const id = previous?.body === body ? previous.id : Array.from(
      crypto.getRandomValues(new Uint8Array(16)),
      (byte) => byte.toString(16).padStart(2, '0'),
    ).join('');
    retry.current = { body, id };
    setSending(true);
    setSendError('');
    try {
      // 【前端发送】POST 提交正文，后端确认后清空输入框并刷新消息。（下一步：发送接口）
      await api(endpoint, { method: 'POST', body: JSON.stringify({ body, client_message_id: id }) });
      retry.current = null;
      setDraft('');
      synchronize.current();
    } catch (error) {
      setSendError(error instanceof Error ? error.message : '发送失败，请重试');
    } finally {
      setSending(false);
    }
  }

  return (
    <>
      <p className="class-chat-connection" role="status">{connection}</p>
      <DataState error={historyError || null} onRetry={() => synchronize.current()} />
      <div className="class-chat-history" ref={messageList} aria-label="聊天记录" tabIndex={0}>
        {messages[0]?.sequence > 1 && (
          <button type="button" className="ws-button light class-chat-earlier" onClick={loadOlder} disabled={loadingOlder}>
            {loadingOlder ? '正在加载…' : '查看更早消息'}
          </button>
        )}
        <DataState loading={loading} loadingText="正在读取消息…" empty={!historyError && messages.length === 0}
          emptyText="还没有消息，先发一条吧。" />
        <ul className="class-chat-messages" role="log" aria-label="班级消息">
          {messages.map((message) => (
            <li key={message.sequence} className={message.sender_id === account?.id ? 'class-chat-mine' : ''}>
              <div className="class-chat-meta">
                {message.is_notice && <span className="class-chat-notice">班级通知</span>}
                <strong>{message.sender_name}</strong>
                <time dateTime={message.created_at}>{timeFormat.format(new Date(message.created_at))}</time>
              </div>
              <p>{message.is_notice ? message.body.replace(/^【班级通知】/, '') : message.body}</p>
              {message.todo_id && <Link className="ws-button light" to={'/assignments?todo=' + encodeURIComponent(message.todo_id)}>查看作业</Link>}
            </li>
          ))}
        </ul>
      </div>

      <form className="ws-form class-chat-compose" onSubmit={send}>
        <label>
          消息
          <textarea rows={2} maxLength={1000} value={draft} disabled={sending}
            onChange={(event) => setDraft(event.target.value)}
            onKeyDown={(event) => {
              if (event.key !== 'Enter' || event.shiftKey || event.nativeEvent.isComposing || event.nativeEvent.keyCode === 229) return;
              event.preventDefault();
              // 回车和点击发送都提交表单，交给同一个 send 函数。
              event.currentTarget.form?.requestSubmit();
            }} />
        </label>
        <button type="submit" className="ws-button" disabled={sending || !draft.trim()}>
          {sending ? '发送中…' : '发送'}
        </button>
      </form>
      {sendError && <p className="class-chat-error" role="alert">{sendError}</p>}
    </>
  );
}

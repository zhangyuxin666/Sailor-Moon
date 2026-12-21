import { FormEvent, useEffect, useRef, useState } from 'react';
import { api } from '../../lib/api';
import '../../styles/search.css';

type Mode = 'fulltext' | 'semantic';

type SearchHit = {
  id: string;
  type: 'activity' | 'knowledge' | string;
  parent_id: string;
  title_html: string;
  snippet_html: string;
  source: string;
  chunk_index: number;
  score: number;
  route: string;
};

type SearchResult = {
  query: string;
  mode: Mode | string;
  requested_mode?: Mode;
  fallback_reason?: string;
  total: number;
  total_relation: string;
  took_ms: number;
  suggestions: string[];
  corrected_query: string;
  used_fuzzy: boolean;
  results: SearchHit[];
};

type Suggestion = {
  text: string;
  source: string;
  type: string;
  parent_id: string;
};

type SearchHealth = {
  enabled: boolean;
  available: boolean;
  index: string;
  sync_mode: string;
  document_count: number;
};

type DeepStatus = {
  status: string;
  index: string;
  indexed: number;
  requested: number;
  index_count: number;
  available: boolean;
  error: string;
  elapsed_seconds: number;
};

type DeepResult = {
  after: number;
  returned: number;
  first_rank: number | null;
  last_rank: number | null;
  next_cursor: number;
  pagination: string;
  uses_from_size_offset: boolean;
  took_ms: number;
  hits: Array<{
    rank: number;
    title: string;
    content: string;
    category: string;
  }>;
};

const number = new Intl.NumberFormat('zh-CN');
const modeHelp = {
  fulltext: {
    title: '当前：全文与纠错搜索',
    text: '按标题和正文中的关键词匹配；相近写法会尝试纠正，例如“志原者”可以找到“志愿者”。',
  },
  semantic: {
    title: '当前：语义搜索',
    text: '把问题转换成向量，再寻找意思相近的内容；即使没有相同关键词，也可能找到相关资料。',
  },
} as const;

function HighlightedSuggestion({ text, query }: { text: string; query: string }) {
  const term = query.trim();
  if (!term) return <>{text}</>;
  const lowerText = text.toLocaleLowerCase();
  const lowerTerm = term.toLocaleLowerCase();
  const parts: Array<{ value: string; matched: boolean }> = [];
  let offset = 0;
  while (offset < text.length) {
    const matchedAt = lowerText.indexOf(lowerTerm, offset);
    if (matchedAt < 0) {
      parts.push({ value: text.slice(offset), matched: false });
      break;
    }
    if (matchedAt > offset) parts.push({ value: text.slice(offset, matchedAt), matched: false });
    parts.push({ value: text.slice(matchedAt, matchedAt + term.length), matched: true });
    offset = matchedAt + term.length;
  }
  return <>{parts.map((part, index) => part.matched
    ? <mark key={index}>{part.value}</mark>
    : <span key={index}>{part.value}</span>)}</>;
}

export default function SearchLabArchive() {
  const [mode, setMode] = useState<Mode>('fulltext');
  const [query, setQuery] = useState('');
  const [suggestions, setSuggestions] = useState<Suggestion[]>([]);
  const [results, setResults] = useState<SearchResult | null>(null);
  const [searching, setSearching] = useState(false);
  const [error, setError] = useState('');
  const [health, setHealth] = useState<SearchHealth | null>(null);
  const [message, setMessage] = useState('');
  const [deepAfter, setDeepAfter] = useState('4100000');
  const [deepQuery, setDeepQuery] = useState('志愿服务');
  const [deepStatus, setDeepStatus] = useState<DeepStatus | null>(null);
  const [deepResult, setDeepResult] = useState<DeepResult | null>(null);
  const [deepBusy, setDeepBusy] = useState(false);
  const [suggestionRevision, setSuggestionRevision] = useState(0);
  const requestSequence = useRef(0);
  const searchSequence = useRef(0);
  const normalizedQuery = query.trim();
  const inlineSuggestion = suggestions.find((item) =>
    item.text.toLocaleLowerCase().startsWith(normalizedQuery.toLocaleLowerCase()),
  )?.text || '';
  const inlineCompletion = inlineSuggestion.slice(normalizedQuery.length);

  useEffect(() => {
    let active = true;
    api<SearchHealth>('/api/search/health')
      .then((value) => active && setHealth(value))
      .catch(() => active && setHealth({
        enabled: false,
        available: false,
        index: '',
        sync_mode: '',
        document_count: 0,
      }));
    return () => { active = false; };
  }, []);

  useEffect(() => {
    const normalized = query.trim();
    if (!normalized) {
      setSuggestions([]);
      return;
    }
    const controller = new AbortController();
    const sequence = ++requestSequence.current;
    //防抖，280毫秒
    const timer = window.setTimeout(async () => {
      try {
        const response = await api<{ suggestions: Suggestion[] }>(
          `/api/search/suggest?q=${encodeURIComponent(normalized)}`,
          { signal: controller.signal },
        );
        if (sequence === requestSequence.current) setSuggestions(response.suggestions);
      } catch {
        if (sequence === requestSequence.current) setSuggestions([]);
      }
    }, 280);
    return () => {
      window.clearTimeout(timer);
      controller.abort();
    };
  }, [query, suggestionRevision]);

  useEffect(() => {
    let active = true;
    const load = async () => {
      try {
        const value = await api<DeepStatus>('/api/search/deep/status');
        if (!active) return;
        setDeepStatus(value);
        if (value.status === 'running') window.setTimeout(load, 2500);
      } catch {
        // The seed status endpoint is informative only.
      }
    };
    void load();
    return () => { active = false; };
  }, []);

  //1. 前端发起请求
  async function runSearch(term = query, selectedMode = mode) {
    const normalized = term.trim();
    if (!normalized) return;
    const sequence = ++searchSequence.current;
    setSearching(true);
    setError('');
    setMessage('');
    setSuggestions([]);
    setResults(null);
    try {
      const response = await api<SearchResult>(
        `/api/search?q=${encodeURIComponent(normalized)}&mode=${selectedMode}&size=10`,
      );
      if (sequence === searchSequence.current) setResults(response);
    } catch (reason) {
      if (sequence === searchSequence.current) {
        setError(reason instanceof Error ? reason.message : '搜索失败');
      }
    } finally {
      if (sequence === searchSequence.current) setSearching(false);
    }
  }

  async function submit(event: FormEvent) {
    event.preventDefault();
    await runSearch();
  }

  async function reindex() {
    setMessage('');
    setError('');
    try {
      const result = await api<Record<string, unknown>>('/api/search/reindex', { method: 'POST' });
      setMessage(
        `索引重建完成：知识库 ${number.format(Number(result.knowledge_documents || 0))} 个文档，`
        + `活动 ${number.format(Number(result.activity_documents || 0))} 条，`
        + `共写入 ${number.format(Number(result.indexed_chunks || 0))} 个搜索文档。`,
      );
      const nextHealth = await api<SearchHealth>('/api/search/health');
      setHealth(nextHealth);
      setSuggestionRevision((value) => value + 1);
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : '索引重建失败');
    }
  }

  async function seedDeep() {
    if (deepBusy || !window.confirm('将重建深分页演示索引并写入一千万条模拟数据，可能占用数 GB 磁盘和较长时间。继续？')) return;
    setDeepBusy(true);
    setMessage('');
    setError('');
    try {
      const response = await api<DeepStatus>('/api/search/deep/seed?count=10000000', { method: 'POST' });
      setDeepStatus(response);
      setMessage('千万级数据正在后台写入 Elasticsearch，可继续使用其他页面功能。');
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : '启动深分页数据生成失败');
    } finally {
      setDeepBusy(false);
    }
  }

  async function readDeepPage() {
    const after = Number(deepAfter);
    if (!Number.isSafeInteger(after) || after < 0) {
      setError('游标必须是大于等于 0 的整数');
      return;
    }
    setDeepBusy(true);
    setError('');
    try {
      setDeepResult(await api<DeepResult>(
        `/api/search/deep?after=${after}&size=10&q=${encodeURIComponent(deepQuery.trim())}`,
      ));
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : '深分页查询失败');
    } finally {
      setDeepBusy(false);
    }
  }

  return (
    <section className="workspace-page search-page">
      <header className="workspace-heading">
        <div>
          <h1>全局搜索</h1>
          <p>Elasticsearch 全文检索、联想、纠错、语义 kNN 与深分页实验台</p>
        </div>
        <span className={`search-health ${health?.available ? 'online' : 'offline'}`}>
          <i />
          {health?.available
            ? `ES 在线 · ${number.format(health.document_count)} 个文档`
            : health?.enabled ? 'ES 暂不可用' : '搜索功能未启用'}
        </span>
      </header>

      <div className="search-toolbar">
        <div className="search-modes" role="tablist" aria-label="搜索模式">
          <button className={mode === 'fulltext' ? 'active' : ''} type="button"
            aria-selected={mode === 'fulltext'}
            onClick={() => {
              setMode('fulltext');
              if (query.trim()) void runSearch(query, 'fulltext');
            }}>{mode === 'fulltext' ? '✓ ' : ''}全文与纠错</button>
          <button className={mode === 'semantic' ? 'active' : ''} type="button"
            aria-selected={mode === 'semantic'}
            onClick={() => {
              setMode('semantic');
              if (query.trim()) void runSearch(query, 'semantic');
            }}>{mode === 'semantic' ? '✓ ' : ''}语义搜索</button>
        </div>
        <button className="ws-button light" type="button" onClick={reindex}>
          同步业务库到 ES 索引
        </button>
      </div>

      <div className={`search-mode-status ${mode}`}>
        <strong>{modeHelp[mode].title}</strong>
        <span>{modeHelp[mode].text}</span>
      </div>

      <form className={`search-box ${suggestions.length > 0 ? 'has-suggestions' : ''}`} onSubmit={submit}>
        <span aria-hidden="true">⌕</span>
        <div className="search-input-wrap">
          <div className="search-input-ghost" aria-hidden="true">
            <span className="typed">{normalizedQuery}</span>
            <span className="completion">{inlineCompletion}</span>
          </div>
          <input
            aria-label="输入搜索内容"
            autoComplete="off"
            placeholder={mode === 'semantic' ? '例如：适合班级参加的户外实践活动' : '输入活动、资料或关键词，错别字也可尝试'}
            value={query}
            onChange={(event) => setQuery(event.target.value)}
            onFocus={() => {
              if (query.trim()) setSuggestionRevision((value) => value + 1);
            }}
            onKeyDown={(event) => {
              if (event.key === 'Tab' && inlineSuggestion) {
                event.preventDefault();
                setQuery(inlineSuggestion);
                setSuggestions([]);
              }
            }}
          />
        </div>
        <button className="ws-button" disabled={searching || !query.trim()}>
          {searching ? '搜索中…' : '搜索'}
        </button>
        {suggestions.length > 0 && (
          <em className="search-assist-state" aria-live="polite">联想 {suggestions.length} 条</em>
        )}
        {suggestions.length > 0 && query.trim() && (
          <div className="search-suggestions">
            <div className="search-suggestions-title">搜索联想</div>
            {suggestions.map((item) => (
              <button
                key={`${item.type}:${item.parent_id}:${item.text}`}
                type="button"
                onMouseDown={(event) => event.preventDefault()}
                onClick={() => {
                  setQuery(item.text);
                  void runSearch(item.text);
                }}
              >
                <span><HighlightedSuggestion text={item.text} query={query} /></span>
                <small>{item.type === 'activity' ? '活动' : '知识资料'}</small>
              </button>
            ))}
          </div>
        )}
      </form>

      {error && <p className="search-alert" role="alert">{error}</p>}
      {message && <p className="search-message" role="status">{message}</p>}
      {results?.fallback_reason && <p className="search-alert">{results.fallback_reason}</p>}

      <div className="search-guide">
        <article>
          <b>全文与纠错</b>
          <span>用于日常关键词搜索，支持联想、错别字、高亮和相关度排序。</span>
        </article>
        <article>
          <b>语义搜索</b>
          <span>用于“字面不同但意思相近”的查询，依赖 ES 中的向量字段和 kNN。</span>
        </article>
        <article>
          <b>同步业务库到 ES</b>
          <span>把 PostgreSQL 中的最新活动和资料重新写入 Elasticsearch。</span>
        </article>
      </div>

      {results && (
        <section className="search-results" aria-live="polite">
          <div className="search-result-meta">
            <span>
              {results.total_relation === 'gte' ? '至少 ' : ''}
              {number.format(results.total)} 条结果 · {results.took_ms} ms ·
              {results.mode === 'semantic'
                ? ' 本次结果：语义 kNN（向量相似度）'
                : ' 本次结果：全文 BM25（关键词匹配）'}
            </span>
            {results.corrected_query && results.corrected_query !== results.query && (
              <button
                className="correction"
                type="button"
                onClick={() => {
                  setQuery(results.corrected_query);
                  void runSearch(results.corrected_query);
                }}
              >
                你可能是想搜：{results.corrected_query}
              </button>
            )}
          </div>
          {results.used_fuzzy && results.suggestions.length > 0 && (
            <p className="fuzzy-hint">已启用模糊匹配，候选词：{results.suggestions.join('、')}</p>
          )}
          {results.results.length === 0 ? (
            <div className="search-empty">
              <strong>没有匹配结果</strong>
              <p>可以尝试纠正关键词，或先点击“同步业务库到 ES 索引”。</p>
            </div>
          ) : results.results.map((hit) => (
            <a className="search-hit" href={hit.route} key={hit.id}>
              <span className={`search-kind ${hit.type}`}>
                {hit.type === 'activity' ? '活动' : '知识'}
              </span>
              <div>
                <h2 dangerouslySetInnerHTML={{ __html: hit.title_html }} />
                <p dangerouslySetInnerHTML={{ __html: hit.snippet_html }} />
                <small>
                  {hit.source}
                  {hit.chunk_index >= 0 ? ` · 第 ${hit.chunk_index + 1} 段` : ''}
                  {` · 相关度 ${hit.score.toFixed(2)}`}
                </small>
              </div>
            </a>
          ))}
        </section>
      )}

      <section className="deep-panel">
        <div className="deep-heading">
          <div>
            <span className="deep-badge">性能验收演示，不参与日常业务搜索</span>
            <h2>千万级深分页实验</h2>
            <p>
              这里在 1000 万条数据中先做全文关键词匹配，再验证系统能否高效读取第 410 万条之后的十条记录。
              它使用 <code>search_after</code>，不加载前面的全部数据，也不使用 <code>from + size</code>。
            </p>
          </div>
          <button className="ws-button light" type="button" disabled={deepBusy || deepStatus?.status === 'running'} onClick={seedDeep}>
            {deepStatus?.status === 'running' ? '正在生成数据…' : '生成 1000 万条演示数据'}
          </button>
        </div>
        {deepStatus && (
          <p className="deep-status">
            状态：{deepStatus.status}
            {deepStatus.status === 'running' ? ` · 已写入 ${number.format(deepStatus.indexed)} / ${number.format(deepStatus.requested)}` : ''}
            {' · '}当前索引 {number.format(deepStatus.index_count)} 条
            {deepStatus.elapsed_seconds ? ` · ${deepStatus.elapsed_seconds} 秒` : ''}
            {deepStatus.error ? ` · ${deepStatus.error}` : ''}
          </p>
        )}
        <div className="deep-controls">
          <label>
            全文关键词
            <input value={deepQuery} maxLength={100} onChange={(event) => setDeepQuery(event.target.value)}
              placeholder="例如：志愿服务" />
          </label>
          <label>
            查询游标之后
            <input inputMode="numeric" value={deepAfter} onChange={(event) => setDeepAfter(event.target.value)} />
          </label>
          <button className="ws-button" type="button" disabled={deepBusy} onClick={readDeepPage}>
            读取后 10 条
          </button>
        </div>
        {deepResult && (
          <div className="deep-result">
            <strong>
              返回第 {number.format(deepResult.first_rank || 0)}–{number.format(deepResult.last_rank || 0)} 条，
              耗时 {deepResult.took_ms} ms，游标 {number.format(deepResult.after)} → {number.format(deepResult.next_cursor)}
            </strong>
            {deepResult.hits.map((item) => (
              <article key={item.rank}>
                <b>#{number.format(item.rank)}</b>
                <span>{item.title}</span>
                <small>{item.category}</small>
              </article>
            ))}
            {deepResult.uses_from_size_offset === false && (
              <p>本次查询明确未使用 from/size 偏移，因此不受默认 10,000 条窗口限制。</p>
            )}
          </div>
        )}
      </section>
    </section>
  );
}

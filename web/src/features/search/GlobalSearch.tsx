import { FormEvent, useEffect, useRef, useState } from 'react';
import { api } from '../../lib/api';
import '../../styles/search.css';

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

const number = new Intl.NumberFormat('zh-CN');
const typeLabels: Record<string, string> = {
  activity: '活动',
  class: '班级',
  task: '活动任务',
  todo: '班级作业',
  template: '业务模板',
  knowledge: '知识资料',
};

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

export default function GlobalSearch() {
  const [query, setQuery] = useState('');
  const [suggestions, setSuggestions] = useState<Suggestion[]>([]);
  const [results, setResults] = useState<SearchResult | null>(null);
  const [searching, setSearching] = useState(false);
  const [error, setError] = useState('');
  const [suggestionRevision, setSuggestionRevision] = useState(0);
  const requestSequence = useRef(0);
  const searchSequence = useRef(0);
  const normalizedQuery = query.trim();
  const inlineSuggestion = suggestions.find((item) =>
    item.text.toLocaleLowerCase().startsWith(normalizedQuery.toLocaleLowerCase()),
  )?.text || '';
  const inlineCompletion = inlineSuggestion.slice(normalizedQuery.length);

  useEffect(() => {
    const normalized = query.trim();
    if (!normalized) {
      setSuggestions([]);
      return;
    }

    const controller = new AbortController();
    const sequence = ++requestSequence.current;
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

  async function runSearch(term = query) {
    const normalized = term.trim();
    if (!normalized) return;
    const sequence = ++searchSequence.current;
    setSearching(true);
    setError('');
    setSuggestions([]);
    setResults(null);
    try {
      const response = await api<SearchResult>(
        `/api/search?q=${encodeURIComponent(normalized)}&size=10`,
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

  return (
    <section className="workspace-page search-page search-page-simple">
      <header className="ws-header workspace-heading">
        <div>
          <h1>全局搜索</h1>
          <p>搜索活动、班级、任务、作业、模板和知识资料，自动提供联想、错别字纠正和结果高亮。</p>
        </div>
      </header>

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
            placeholder="搜索活动、班级、任务、作业、模板或知识资料"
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
                <small>{typeLabels[item.type] || item.type}</small>
              </button>
            ))}
          </div>
        )}
      </form>

      {error && <p className="search-alert" role="alert">{error}</p>}
      {results?.fallback_reason && <p className="search-alert">{results.fallback_reason}</p>}

      {results && (
        <section className="search-results" aria-live="polite">
          <div className="search-result-meta">
            <span>
              {results.total_relation === 'gte' ? '至少 ' : ''}
              {number.format(results.total)} 条结果 · {results.took_ms} ms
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
            <p className="fuzzy-hint">已自动尝试模糊匹配，候选词：{results.suggestions.join('、')}</p>
          )}
          {results.results.length === 0 ? (
            <div className="search-empty">
              <strong>没有匹配结果</strong>
              <p>没有找到匹配的活动、班级、任务或知识资料，换一个关键词试试。</p>
            </div>
          ) : results.results.map((hit) => (
            <a className="search-hit" href={hit.route} key={hit.id}>
              <span className={`search-kind ${hit.type}`}>
                {typeLabels[hit.type] || hit.type}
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
    </section>
  );
}

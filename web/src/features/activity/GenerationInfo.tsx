// 显示生成来源、依据和需用户确认的信息。

import { Link } from 'react-router-dom';
import type { Generation } from '../../types/generation';

const reasons: Record<string, string> = {
  template: '由可复用模板生成，请确认本次日期与负责人',
  not_configured: '未配置模型，使用离线模板',
  model_unavailable: '模型不可用，使用离线模板',
  ai_service_unavailable: 'AI 服务不可用，使用本地统计兜底',
};

const retrieval: Record<string, string> = {
  used: '检索到参考资料',
  empty: '无相关依据',
  unavailable: '检索不可用',
};

export default function GenerationInfo({ value }: { value?: Generation | null }) {
  if (!value) return <p>历史记录未保存生成来源。</p>;
  const model = value.mode === 'model';
  const sources = value.sources ?? [];
  return <aside className="reason-box" aria-label="生成依据">
    <p><strong>{model ? '模型生成建议' : '离线规则建议'}</strong> · {reasons[value.fallback_reason ?? ''] ?? '请核对建议与实际要求'}</p>
    <p>参考检索：{retrieval[value.retrieval_status ?? ''] ?? '未记录'}</p>
    {!model && sources.length > 0 && <p>检索片段供人工核对。离线规则根据活动描述生成草稿。</p>}
    {value.embedding_profile?.startsWith('local_hash') && <p>使用本地哈希向量，仅作开发检索参考。</p>}
    {!!value.pending_fields?.length && <p>生成时待确认：{value.pending_fields.map((field) =>
      field === 'deadline' ? '截止时间' : field === 'event_time' ? '活动时间' : field).join('、')}。</p>}
    {sources.map((source, index) => <div key={`${source.id}:${source.chunk_index ?? index}`} style={{ overflowWrap: 'anywhere', marginTop: 8 }}>
      {source.kind === 'attachment' ? <strong>{source.source}</strong>
        : <Link to={'/knowledge?document=' + encodeURIComponent(source.id)}>{source.source}</Link>}
      {source.version != null && <> · v{source.version}</>}
      {source.chunk_index != null && source.chunk_index >= 0 && <> · 片段 {source.chunk_index + 1}</>}
      {source.excerpt && <p style={{ whiteSpace: 'pre-wrap' }}>{source.excerpt}</p>}
    </div>)}
    {sources.length > 0 && <p>以上片段为生成时的检索快照。</p>}
  </aside>;
}

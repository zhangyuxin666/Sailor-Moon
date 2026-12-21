import { useState } from 'react';
import { activityLabels, activityStatusLabel } from '../../lib/activity-view';

export type Entry = { code: string; label: string; enabled: boolean; version: string };
type Props = {
  entries: Entry[];
  permissions: string[];
  busy: boolean;
  save: (path: string, body?: object, method?: string) => Promise<void>;
  reload: () => void;
};

export function Dictionary({ entries, permissions, busy, save, reload }: Props) {
  const [draft, setDraft] = useState<Entry | null>(null);
  const can = (action: string) => permissions.includes('system:dict:' + action);
  const editing = !!draft?.version;
  const unused = [...activityLabels].filter(([code]) => !entries.some(e => e.code === code));
  return <div className={draft ? 'rbac-columns' : undefined}>
    <section className="ws-panel">
      <div className="ws-panel-title">
        <h2>活动状态 · {entries.length}</h2>
        <div className="rbac-actions">
          <button className="ws-button light" disabled={busy} onClick={reload}>刷新</button>
          {can('add') && <button className="ws-button" disabled={busy}
            onClick={() => setDraft({ code: 'status_' + Date.now().toString(36), label: '', enabled: true, version: '' })}>新增状态</button>}
        </div>
      </div>
      <p>活动状态由本组织共享。活动负责人可在已发布的活动中选择公开状态。停用或删除后，关联活动会恢复默认状态。</p>
      {!entries.length && <p>当前使用系统默认名称。</p>}
      {entries.map(e => <article className="rbac-row" key={e.code}>
        <strong>{e.label} · {e.enabled ? '启用' : '停用'}</strong>
        <small>{activityLabels.has(e.code) ? '系统状态 · ' + activityStatusLabel({ status: e.code, status_label: e.enabled ? e.label : null }) : e.enabled ? '可在活动详情中选择' : '已从活动选项中移除'}</small>
        <div className="rbac-actions">
          {can('edit') && <button className="ws-button light" disabled={busy} onClick={() => setDraft(e)}>编辑</button>}
          {can('remove') && <button className="ws-button light" disabled={busy}
            onClick={() => confirm('删除「' + e.label + '」？关联活动将恢复默认状态。') &&
              void save('/dictionary/' + encodeURIComponent(e.code) + '?version=' + encodeURIComponent(e.version))}>删除</button>}
        </div>
      </article>)}
    </section>
    {draft && <section className="ws-panel">
      <h2>{editing ? '编辑状态' : '新增状态'}</h2>
      <form className="ws-form" onSubmit={event => {
        event.preventDefault();
        if (!can(editing ? 'edit' : 'add')) return;
        void save('/dictionary', { ...draft, label: draft.label.trim(), version: draft.version || undefined }, editing ? 'PUT' : 'POST');
      }}>
        {!editing && unused.length > 0 && <label>用途
          <select value={activityLabels.has(draft.code) ? draft.code : 'custom'}
            onChange={e => setDraft({ ...draft, code: e.target.value === 'custom' ? 'status_' + Date.now().toString(36) : e.target.value })}>
            <option value="custom">添加可选状态，例如「延期」</option>
            {unused.map(([code, label]) => <option key={code} value={code}>修改「{label}」的显示名称</option>)}
          </select>
        </label>}
        <label>显示名称<input required maxLength={60} value={draft.label} placeholder={activityLabels.get(draft.code) || '例如：延期'}
          onChange={e => setDraft({ ...draft, label: e.target.value })} /></label>
        {draft.label && !/\p{Script=Han}/u.test(draft.label) && <small>名称须包含汉字才能在列表中显示。</small>}
        <label className="workspace-check"><input type="checkbox" checked={draft.enabled}
          onChange={e => setDraft({ ...draft, enabled: e.target.checked })} />启用</label>
        <div className="rbac-actions">
          <button className="ws-button" disabled={busy || !/\p{Script=Han}/u.test(draft.label)}>保存状态</button>
          <button type="button" className="ws-button light" onClick={() => setDraft(null)}>取消</button>
        </div>
      </form>
    </section>}
  </div>;
}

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
        <h2>活动状态字典 · {entries.length}</h2>
        <div className="rbac-actions">
          <button className="ws-button light" disabled={busy} onClick={reload}>刷新</button>
          {can('add') && <button className="ws-button" disabled={busy}
            onClick={() => setDraft({ code: '', label: '', enabled: true, version: '' })}>新增字典项</button>}
        </div>
      </div>
      <p>本组织的活动列表使用这里的中文名称。停用或删除后恢复默认显示，活动流程保持不变。</p>
      {!entries.length && <p>当前使用系统默认名称。</p>}
      {entries.map(e => <article className="rbac-row" key={e.code}>
        <strong>{e.label} · {e.enabled ? '启用' : '停用'}</strong>
        <small>{e.code}　列表显示「{activityStatusLabel({ status: e.code, status_label: e.enabled ? e.label : null })}」</small>
        <div className="rbac-actions">
          {can('edit') && <button className="ws-button light" disabled={busy} onClick={() => setDraft(e)}>编辑</button>}
          {can('remove') && <button className="ws-button light" disabled={busy}
            onClick={() => confirm('删除「' + e.code + '」的自定义名称？') &&
              void save('/dictionary/' + encodeURIComponent(e.code) + '?version=' + encodeURIComponent(e.version))}>删除</button>}
        </div>
      </article>)}
    </section>
    {draft && <section className="ws-panel">
      <h2>{editing ? '编辑字典项' : '新增字典项'}</h2>
      <form className="ws-form" onSubmit={event => {
        event.preventDefault();
        if (!can(editing ? 'edit' : 'add')) return;
        void save('/dictionary', { ...draft, label: draft.label.trim(), version: draft.version || undefined }, editing ? 'PUT' : 'POST');
      }}>
        <label>状态码<input required readOnly={editing} list="activity-codes" pattern="[A-Za-z0-9_\-]{1,40}"
          placeholder="选择或输入活动状态码" value={draft.code} onChange={e => setDraft({ ...draft, code: e.target.value })} /></label>
        <datalist id="activity-codes">{unused.map(([code, label]) => <option key={code} value={code}>{label}</option>)}</datalist>
        <label>中文名称<input required maxLength={60} value={draft.label} placeholder={activityLabels.get(draft.code) || '至少包含一个汉字'}
          onChange={e => setDraft({ ...draft, label: e.target.value })} /></label>
        {draft.label && !/\p{Script=Han}/u.test(draft.label) && <small>名称须包含汉字才能在列表中显示。</small>}
        <label className="workspace-check"><input type="checkbox" checked={draft.enabled}
          onChange={e => setDraft({ ...draft, enabled: e.target.checked })} />启用</label>
        <div className="rbac-actions">
          <button className="ws-button" disabled={busy || !/\p{Script=Han}/u.test(draft.label)}>保存字典项</button>
          <button type="button" className="ws-button light" onClick={() => setDraft(null)}>取消</button>
        </div>
      </form>
    </section>}
  </div>;
}

/**
 * 成员管理页 /members（仅管理者）
 * 按班级查看成员、Excel 批量导入、重置密码
 */
import { useRef, useState, type FormEvent } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { api, useApi } from '../../lib/api';
import { useToast } from '../../components/Toast';
import DataState from '../../components/DataState';
import { formatDate } from '../../lib/utils';
import type { DashboardData, ImportResult, MemberListResponse } from '../../types';

export default function Members() {
  const { showToast } = useToast();

  const { data: dashboard, loading: dashboardLoading, error: dashboardError, reload: reloadDashboard } = useApi<DashboardData>(() =>
    api<DashboardData>('/portal/dashboard'),
  );
  const classes = dashboard?.classes ?? [];

  const [params, setParams] = useSearchParams();
  const selectedClass = classes.find((item) => item.id === params.get('class'));
  const classId = selectedClass?.id ?? '';
  const creatingNew = params.get('new') === '1';
  const [className, setClassName] = useState('');
  const [creatingClass, setCreatingClass] = useState(false);
  const [importing, setImporting] = useState(false);
  const [resettingAccount, setResettingAccount] = useState<string | null>(null);
  const fileInputRef = useRef<HTMLInputElement>(null);
  const fileFormRef = useRef<HTMLFormElement>(null);

  const { data: memberData, loading: membersLoading, error: membersError, reload: reloadMembers } = useApi<MemberListResponse>(
    () => (classId ? api<MemberListResponse>(`/classes/${classId}/members`) : Promise.resolve({ members: [] })),
    [classId],
  );

  const members = memberData?.members ?? [];

  async function handleCreateClass(e: FormEvent) {
    e.preventDefault();
    if (creatingClass) return;
    const name = className.trim();
    if (!name) {
      showToast('请填写班级名称', 'error');
      return;
    }
    setCreatingClass(true);
    try {
      const created = await api<{ id: string; name: string }>('/classes', {
        method: 'POST',
        body: JSON.stringify({ name }),
      });
      setClassName('');
      setParams({ class: created.id }, { replace: true });
      await reloadDashboard();
      showToast(`班级“${created.name}”创建成功`);
    } catch (err) {
      showToast(err instanceof Error ? err.message : '创建班级失败', 'error');
    } finally {
      setCreatingClass(false);
    }
  }

  async function handleImport(e: FormEvent) {
    e.preventDefault();
    if (importing) return;
    if (!classId) {
      showToast('请先创建班级，再导入成员', 'error');
      return;
    }
    const file = fileInputRef.current?.files?.[0];
    if (!file) {
      showToast('请先选择填写好的 .xlsx 文件', 'error');
      return;
    }
    const body = new FormData();
    body.append('file', file);
    setImporting(true);
    try {
      const result = await api<ImportResult>(`/classes/${classId}/members/import-excel`, {
        method: 'POST',
        body,
      });
      fileFormRef.current?.reset();
      reloadMembers();
      reloadDashboard();
      showToast(`成功导入 ${result.count} 名成员`);
    } catch (err) {
      showToast(err instanceof Error ? err.message : '导入失败', 'error');
    } finally {
      setImporting(false);
    }
  }

  async function handleResetPassword(accountId: string) {
    if (resettingAccount) return;
    const password = prompt('输入至少 8 位的新临时密码');
    if (!password) return;
    if (password.length < 8) {
      showToast('密码至少 8 位', 'error');
      return;
    }
    setResettingAccount(accountId);
    try {
      await api(`/accounts/${accountId}/reset-password`, {
        method: 'POST',
        body: JSON.stringify({ new_password: password }),
      });
      showToast('密码已重置，成员下次登录必须修改');
    } catch (err) {
      showToast(err instanceof Error ? err.message : '重置失败', 'error');
    } finally {
      setResettingAccount(null);
    }
  }

  if (dashboardLoading || dashboardError || !dashboard) return (
    <div className="workspace-page">
      <header className="ws-header workspace-heading"><h1>班级管理</h1></header>
      <DataState loading={dashboardLoading} error={dashboardError || (!dashboardLoading && !dashboard ? '班级信息未能加载' : null)}
        onRetry={reloadDashboard} loadingText="正在读取班级…" />
    </div>
  );

  if (creatingNew) return <div className="workspace-page workspace-editor">
    <Link className="ws-button light workspace-back" to="/members">‹ 返回班级管理</Link>
    <header className="ws-header workspace-heading"><h1>新建班级</h1></header>
    <form className="ws-panel ws-form" onSubmit={handleCreateClass}>
      <fieldset className="workspace-fields" disabled={creatingClass}>
        <label>班级名称<input value={className} onChange={(event) => setClassName(event.target.value)}
          placeholder="例如：软件工程 1 班" maxLength={80} required /></label>
      </fieldset>
      <div className="workspace-submit"><button className="ws-button" type="submit" disabled={creatingClass}>
        {creatingClass ? '正在创建…' : '创建班级'}
      </button></div>
    </form>
  </div>;

  if (!selectedClass) return <div className="workspace-page">
    <header className="ws-header workspace-heading"><h1>班级管理</h1><Link className="ws-button" to="/members?new=1">＋ 新建班级</Link></header>
    {params.has('class') && <DataState error="未找到该班级" />}
    <section className="ws-panel" aria-label="班级列表">
      {classes.length === 0 ? <div className="ws-empty">创建班级后，即可导入成员。</div> : <div className="ws-list">
        {classes.map((item) => <Link className="ws-list-item workspace-row" key={item.id} to={'/members?class=' + encodeURIComponent(item.id)}>
          <span><strong>{item.name}</strong></span><span>{item.member_count ?? 0} 名成员</span><b aria-hidden="true">›</b>
        </Link>)}
      </div>}
    </section>
  </div>;

  return (
    <div className="workspace-page">
      <Link className="ws-button light workspace-back" to="/members">‹ 返回班级管理</Link>
      <header className="ws-header workspace-heading"><h1>{selectedClass.name}</h1></header>

      <div className="ws-grid">
        <details className="ws-panel workspace-disclosure">
          <summary>导入班级成员</summary>
          <div className="ws-panel-title">
            <div>
              <p>按模板一次创建成员账号</p>
            </div>
            <a href="/classes/member-template.xlsx" className="ws-button light">
              下载模板
            </a>
          </div>
          <form className="ws-form" ref={fileFormRef} onSubmit={handleImport}>
            <label>
              选择填写好的 .xlsx 文件
              <input ref={fileInputRef} type="file" accept=".xlsx" required disabled={importing || !classId} />
            </label>
            <button className="ws-button" type="submit" disabled={importing || !classId}>
              {importing ? '正在导入…' : '导入成员'}
            </button>
          </form>
        </details>
      </div>

      <section className="ws-panel" style={{ marginTop: 13 }}>
        <div className="ws-panel-title">
          <div>
            <h2>成员列表{!membersLoading && !membersError && `（${members.length} 人）`}</h2>
            <p>登录名可直接查看；初始密码请查看导入时使用的 Excel 文件</p>
          </div>
        </div>
        <div className="member-password-notice">
          为保护账号安全，平台只保存密码哈希，管理员和系统都无法查看原密码。
          学生忘记密码时，请点击右侧按钮设置新的临时密码，并将新密码单独告知本人。
        </div>
        <DataState loading={membersLoading} error={membersError} onRetry={reloadMembers}
          loadingText="正在读取成员…" empty={!classId} emptyText="请选择班级" />
        {!membersLoading && !membersError && classId && <div style={{ overflow: 'auto' }}>
          <table className="data-table">
            <thead>
              <tr>
                <th>学号</th>
                <th>姓名</th>
                <th>登录名</th>
                <th>状态</th>
                <th>加入时间</th>
                <th>操作</th>
              </tr>
            </thead>
            <tbody>
              {members.length === 0 && (
                <tr>
                  <td colSpan={6} className="ws-empty">
                    尚未导入成员
                  </td>
                </tr>
              )}
              {members.map((m) => (
                <tr key={m.id}>
                  <td>{m.student_no || '-'}</td>
                  <td>{m.display_name}</td>
                  <td>{m.username}</td>
                  <td>
                    <span className="ws-tag green">{m.status}</span>
                  </td>
                  <td>{formatDate(m.created_at)}</td>
                  <td>
                    <button
                      className="ws-button light"
                      disabled={resettingAccount !== null}
                      onClick={() => handleResetPassword(m.id)}
                    >
                      {resettingAccount === m.id ? '正在重置…' : '设置新临时密码'}
                    </button>
                    {/* 携带所选班级的组织 ID 和目标成员 ID，进入工作台的成员授权页。后端仍要确认操作者有权分配角色。 */}
                    {selectedClass.organization_id && <Link className="ws-button light"
                      to={'/workspace?' + new URLSearchParams({ org: selectedClass.organization_id, tab: 'members', account: m.id })}>
                      分配角色
                    </Link>}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>}
      </section>
    </div>
  );
}

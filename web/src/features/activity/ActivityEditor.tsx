// 新建活动，并在同一个编辑页核对、保存和发布已有草稿。

import { useEffect, useRef, useState, type FormEvent } from 'react';
import { Link, Navigate, useNavigate, useSearchParams } from 'react-router-dom';
import DataState from '../../components/DataState';
import ActivityProgress from './ActivityProgress';
import GenerationInfo from './GenerationInfo';
import { useToast } from '../../components/Toast';
import { api, useApi } from '../../lib/api';
import { registrationQuestions, validateFormFields, visibleOperationalError } from '../../lib/activity-view';
import { isoToLocal, localToISO } from '../../lib/utils';
import type { ClassInfo, DashboardData, DraftDetail, DraftItem, PublicFormField, PublishResult } from '../../types';

type Mode = 'choose' | 'ai' | 'manual';

const draftNames = { activity: '活动', assignment: '作业', survey: '问卷', notice: '班级通知' };

function resultTarget(result: Pick<DraftItem, 'result_type' | 'result_id'>) {
  if (result.result_type === 'todo') return '/assignments';
  if (result.result_type === 'notice') return '/chat';
  return result.result_id ? '/activity/' + encodeURIComponent(result.result_id) : '/activity';
}

export default function ActivityEditor() {
  const [params] = useSearchParams();
  const draftId = params.get('draft');
  return draftId ? <ExistingDraft key={draftId} id={draftId} /> : <NewActivity />;
}

function ExistingDraft({ id }: { id: string }) {
  const { data, loading, error, reload } = useApi(() => api<DraftItem>('/agent/drafts/' + encodeURIComponent(id)), [id]);
  if (!data) return <DataState loading={loading} error={error} onRetry={reload} loadingText="正在读取草稿…" />;
  if (data.status === 'published') return <Navigate to={resultTarget(data)} replace />;
  return <DraftForm draft={data} classId={data.class_id ?? ''} />;
}

function NewActivity() {
  const navigate = useNavigate();
  const { data, loading, error, reload } = useApi(() => api<DashboardData>('/portal/dashboard'));
  const [selectedClass, setSelectedClass] = useState('');
  const [mode, setMode] = useState<Mode>('choose');
  const [prompt, setPrompt] = useState('');
  const [document, setDocument] = useState<File | null>(null);
  const documentInput = useRef<HTMLInputElement>(null);
  const [generating, setGenerating] = useState(false);
  const [generationError, setGenerationError] = useState('');
  const inFlight = useRef(false);
  const mounted = useRef(false);
  useEffect(() => {
    mounted.current = true;
    return () => { mounted.current = false; };
  }, []);
  const classes = data?.classes ?? [];
  const classId = selectedClass || (classes.length === 1 ? classes[0].id : '');

  async function generate(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (inFlight.current || !classId || prompt.trim().length < 2) return;
    inFlight.current = true;
    setGenerating(true);
    setGenerationError('');
    try {
      let body: string | FormData = JSON.stringify({ class_id: classId, text: prompt.trim() });
      if (document) {
        if (!/\.(pdf|docx|txt|md)$/i.test(document.name)) throw new Error('请选择 PDF、DOCX、TXT 或 Markdown 文档');
        if (document.size === 0 || document.size > 5 * 1024 * 1024) throw new Error('请上传大小不超过 5 MB 的非空文档');
        body = new FormData();
        body.append('class_id', classId);
        body.append('text', prompt.trim());
        body.append('document', document);
      }
      const draft = await api<DraftItem>('/agent/drafts/activities/generate', {
        method: 'POST', body,
      });
      if (mounted.current) navigate('/activity/new?draft=' + encodeURIComponent(draft.id), { replace: true });
    } catch (cause) {
      setGenerationError(visibleOperationalError(cause instanceof Error ? cause.message : '', '生成失败，活动描述和所选文档已保留。'));
    } finally {
      inFlight.current = false;
      setGenerating(false);
    }
  }

  if (mode === 'manual') return <DraftForm classes={classes} classId={classId} onBack={() => setMode('choose')} />;

  return <div className="workspace-page workspace-editor">
    <Link className="ws-button light workspace-back" to="/activity">‹ 返回活动管理</Link>
    <header className="ws-header workspace-heading"><h1>{mode === 'ai' ? 'AI 生成活动' : '新建活动'}</h1></header>
    {mode === 'ai' ? <form className="ws-panel ws-form" onSubmit={generate}>
      <label>描述你想举办的活动
        <textarea autoFocus rows={6} required minLength={2} maxLength={4000} disabled={generating} value={prompt}
          placeholder="例如：根据附件生成读书分享会的活动说明和报名表，重点参考时间、地点和报名要求。"
          onChange={(event) => setPrompt(event.target.value)} />
      </label>
      <label>参考文档（可选）
        <input type="file" accept=".pdf,.docx,.txt,.md" ref={documentInput} disabled={generating}
          aria-describedby="activity-reference-help" onChange={(event) => {
            setDocument(event.target.files?.[0] ?? null);
            setGenerationError('');
          }} />
        <small id="activity-reference-help">支持含文字的 PDF、DOCX 和 UTF-8 编码的 TXT、Markdown。限 1 个，最大 5 MB，仅用于本次生成。</small>
      </label>
      {document && <button className="ws-button light" type="button" disabled={generating} onClick={() => {
        if (documentInput.current) documentInput.current.value = '';
        setDocument(null);
        setGenerationError('');
      }}>移除参考文档</button>}
      {generationError && <p className="auth-error" role="alert">{generationError}</p>}
      <div className="workspace-submit">
        <button className="ws-button light" type="button" disabled={generating} onClick={() => {
          setDocument(null);
          setGenerationError('');
          setMode('choose');
        }}>返回</button>
        <button className="ws-button" type="submit" disabled={generating || prompt.trim().length < 2}>{generating ? '正在生成…' : '生成活动表单'}</button>
      </div>
    </form> : <section className="ws-panel ws-form">
      <DataState loading={loading} error={error} onRetry={reload} loadingText="正在读取班级…" />
      {!loading && !error && (classes.length ? <>
        <ClassSelect classes={classes} value={classId} onChange={setSelectedClass} />
        <div className="workspace-choices">
          <button className="ws-button light workspace-choice" type="button" disabled={!classId} onClick={() => setMode('ai')}>
            <strong>AI 生成活动</strong><small>描述活动，生成可编辑的活动和报名表单</small>
          </button>
          <button className="ws-button light workspace-choice" type="button" onClick={() => setMode('manual')}>
            <strong>人工手写</strong><small>直接填写活动信息</small>
          </button>
        </div>
      </> : <div className="ws-actions"><p>请先在班级管理中创建班级。</p><Link className="ws-button" to="/members">班级管理</Link></div>)}
    </section>}
  </div>;
}

function ClassSelect({ classes, value, onChange }: { classes: ClassInfo[]; value: string; onChange: (value: string) => void }) {
  return <label>活动班级
    <select value={value} onChange={(event) => onChange(event.target.value)} required>
      <option value="">请选择班级</option>
      {classes.map((item) => <option key={item.id} value={item.id}>{item.name}{item.member_count != null ? '（' + item.member_count + ' 人）' : ''}</option>)}
    </select>
  </label>;
}

function DraftForm({ draft, classId, classes, onBack }: {
  draft?: DraftItem; classId: string; classes?: ClassInfo[]; onBack?: () => void;
}) {
  const navigate = useNavigate();
  const { showToast } = useToast();
  // 手写或 AI 生成的始终是活动。应用模板和继续编辑时以服务端的草稿类型为准。
  const intent = draft?.draft.intent_type ?? 'activity';
  const name = draftNames[intent];
  const isActivity = intent === 'activity';
  const isAssignment = intent === 'assignment';
  const isSurvey = intent === 'survey';
  const [saved, setSaved] = useState(draft);
  const [targetClass, setTargetClass] = useState(classId);
  const [title, setTitle] = useState(draft?.draft.title ?? '');
  const [description, setDescription] = useState(draft?.draft.description || draft?.draft.summary || '');
  const [time, setTime] = useState(isoToLocal(isAssignment ? draft?.draft.deadline : draft?.draft.event_time));
  const [workflow, setWorkflow] = useState(draft?.draft.workflow ?? { publish_message: true });
  const notifyClass = workflow.publish_message ?? (isActivity || intent === 'notice');
  const createForm = isSurvey || (isActivity && !!workflow.create_form);
  const [fields, setFields] = useState<PublicFormField[]>(registrationQuestions(draft?.draft.form_fields ?? []));
  const initialAnswers = draft?.draft.input as { answers?: Record<string, string> } | undefined;
  const [answers, setAnswers] = useState(initialAnswers?.answers ?? {});
  const [action, setAction] = useState('');
  const [error, setError] = useState('');
  const inFlight = useRef(false);
  const mounted = useRef(false);
  useEffect(() => {
    mounted.current = true;
    return () => { mounted.current = false; };
  }, []);
  const savedPayload = useRef('');
  const questions = isActivity || isSurvey ? [...new Set(draft?.draft.missing_information ?? [])]
    .filter((question) => !/活动时间|活动日期|开始时间|event_time/.test(question)) : [];
  const tasks = draft?.draft.execution_plan?.tasks ?? [];
  const materials = draft?.draft.execution_plan?.materials ?? [];
  const generation = draft?.draft.execution_plan?.generation ?? draft?.draft.generation;

  function updateField(name: string, changes: Partial<PublicFormField>) {
    setFields((items) => items.map((item) => item.name === name ? { ...item, ...changes } : item));
  }

  function addQuestion() {
    let index = 1;
    while (fields.some((field) => field.name === 'question_' + index)) index += 1;
    setFields([...fields, { name: 'question_' + index, label: '', type: 'text', required: false }]);
  }

  async function save(publish: boolean) {
    if (inFlight.current) return;
    inFlight.current = true;
    setAction(publish ? 'publish' : 'save');
    setError('');
    try {
      if (!targetClass || !title.trim()) throw new Error('请选择班级并填写' + name + '标题');
      if (publish && isActivity && !time) throw new Error('请填写活动时间');
      if (publish && isAssignment && !time) throw new Error('请填写作业截止时间');
      if (publish && intent === 'notice' && !notifyClass) throw new Error('请确认将通知发送到班级群聊');
      // 关闭报名时保留已保存的题目，是否生成公开表单由工作流控制。
      const formFields = createForm ? validateFormFields(fields) : saved?.draft.form_fields ?? [];
      const payload: DraftDetail = {
        ...draft?.draft,
        intent_type: intent,
        complexity: draft?.draft.complexity ?? 'simple',
        title: title.trim(),
        description: description.trim(),
        ...(isActivity && { event_time: localToISO(time) }),
        ...(isAssignment && { deadline: localToISO(time) }),
        workflow: {
          ...workflow,
          ...(!isActivity && { assign_tasks: false, create_calendar: false, schedule_reminder: false }),
          publish_message: notifyClass,
          create_form: createForm,
        },
        form_fields: formFields,
        input: { ...(draft?.draft.input as object), answers: Object.fromEntries(Object.entries(answers).filter(([, value]) => value.trim())) },
      };
      const fingerprint = JSON.stringify(payload);
      let item = saved;
      if (!item || savedPayload.current !== fingerprint) {
        item = await (item ? api<DraftItem>('/agent/drafts/' + encodeURIComponent(item.id), {
          method: 'PUT', body: JSON.stringify({ draft: payload }),
        }) : api<DraftItem>('/agent/drafts/activities', {
          method: 'POST', body: JSON.stringify({ class_id: targetClass, draft: payload }),
        }));
        savedPayload.current = fingerprint;
        setSaved(item);
      }
      if (!publish) {
        showToast('草稿已保存');
        if (!draft && mounted.current) navigate('/activity/new?draft=' + encodeURIComponent(item.id), { replace: true });
        return;
      }
      const result = await api<PublishResult>('/agent/drafts/' + encodeURIComponent(item.id) + '/publish', { method: 'POST' });
      showToast(name + '已提交');
      if (mounted.current) navigate(resultTarget(result), { replace: true });
    } catch (cause) {
      setError(visibleOperationalError(cause instanceof Error ? cause.message : '', '操作未完成，已填写内容仍在表单中。'));
    } finally {
      inFlight.current = false;
      setAction('');
    }
  }

  return <div className="workspace-page workspace-editor">
    {onBack ? <button className="ws-button light workspace-back" type="button" disabled={!!action} onClick={onBack}>‹ 返回创建方式</button>
      : <Link className="ws-button light workspace-back" to="/activity">‹ 返回活动管理</Link>}
    <header className="ws-header workspace-heading">
      <h1>{draft ? '编辑' + name : '人工手写活动'}</h1>
      {saved && <span className="ws-tag amber">编辑中</span>}
    </header>
    {saved && isActivity && <ActivityProgress completed={0}><p>发布并签到后更新进度。</p></ActivityProgress>}
    {generation && <details className="ws-panel"><summary>查看生成依据</summary><GenerationInfo value={generation} /></details>}
    <form className="ws-panel ws-form" onSubmit={(event) => { event.preventDefault(); void save(true); }}>
      <fieldset className="workspace-fields" disabled={!!action}>
        {saved ? <p>所属班级 <strong>{saved.class_name}</strong></p>
          : <ClassSelect classes={classes ?? []} value={targetClass} onChange={setTargetClass} />}
        <label>{name}标题<input required maxLength={255} value={title} onChange={(event) => setTitle(event.target.value)} /></label>
        {(isActivity || isAssignment) && <label>{isAssignment ? '作业截止时间' : '活动时间'}
          <input type="datetime-local" step="any" required value={time} onChange={(event) => setTime(event.target.value)} />
        </label>}
        <label>{name}说明<textarea rows={5} value={description} onChange={(event) => setDescription(event.target.value)} /></label>
        {questions.map((question) => <label key={question}>{question}
          <input maxLength={5000} value={answers[question] ?? ''} onChange={(event) => setAnswers({ ...answers, [question]: event.target.value })} />
        </label>)}
        {isActivity && <label className="workspace-check"><input type="checkbox" checked={createForm}
          onChange={event => setWorkflow({ ...workflow, create_form: event.target.checked })} /> 开放报名表单</label>}
        <label className="workspace-check"><input type="checkbox" checked={notifyClass} required={intent === 'notice'}
          onChange={event => setWorkflow({ ...workflow, publish_message: event.target.checked })} /> 发布时通知班级群聊</label>
        {createForm && <section className="workspace-questions" aria-label={isSurvey ? '问卷题目' : '报名表单'}>
          <h2>{isSurvey ? '问卷题目' : '报名表单'}</h2>
          <p>默认必填：{fields.filter((field) => field.name === 'name' || field.name === 'contact').map((field) => field.label).join('、')}</p>
          {fields.filter((field) => field.name !== 'name' && field.name !== 'contact').map((field, index) => <div className="workspace-question" key={field.name}>
            <label>题目 {index + 1}<input required maxLength={255} value={field.label} onChange={(event) => updateField(field.name, { label: event.target.value })} /></label>
            <div className="ws-form-row">
              <label>题型<select value={field.type} onChange={(event) => updateField(field.name, { type: event.target.value })}>
                <option value="text">文字回答</option><option value="select">单选</option>
              </select></label>
              <label className="workspace-check"><input type="checkbox" checked={!!field.required}
                onChange={(event) => updateField(field.name, { required: event.target.checked })} /> 必填</label>
            </div>
            {field.type === 'select' && <label>选项（每行一个）<textarea rows={3} required value={(field.options ?? []).join('\n')}
              onChange={(event) => updateField(field.name, { options: event.target.value.split('\n') })} /></label>}
            <button className="ws-button light" type="button" onClick={() => setFields(fields.filter((item) => item.name !== field.name))}>删除此题</button>
          </div>)}
          <button className="ws-button light" type="button" disabled={fields.length >= 100} onClick={addQuestion}>添加题目</button>
        </section>}
        {isActivity && draft?.draft.generation && <details>
          <summary>更多发布选项</summary>
          <label className="workspace-check"><input type="checkbox" checked={!!workflow.create_calendar}
            onChange={event => setWorkflow({ ...workflow, create_calendar: event.target.checked })} /> 生成日历文件</label>
          <label className="workspace-check"><input type="checkbox" checked={!!workflow.schedule_reminder}
            onChange={event => setWorkflow({ ...workflow, schedule_reminder: event.target.checked })} /> 安排活动提醒</label>
          {!!tasks.length && <label className="workspace-check"><input type="checkbox" checked={!!workflow.assign_tasks}
            onChange={event => setWorkflow({ ...workflow, assign_tasks: event.target.checked })} /> 创建分工任务</label>}
        </details>}
        {isActivity && !!tasks.length && <details><summary>查看活动分工（{tasks.length} 项）</summary>
          <ul>{tasks.map((task, index) => <li key={index}>{task.title} · {task.assignee || '待分配'}</li>)}</ul>
        </details>}
        {isActivity && !!materials.length && <details><summary>物料清单（{materials.length} 项）</summary>
          <ul>{materials.map((material, index) => <li key={index}>{material}</li>)}</ul>
        </details>}
      </fieldset>
      {error && <p className="auth-error" role="alert">{error}</p>}
      <div className="workspace-submit">
        <button className="ws-button light" type="button" disabled={!!action} onClick={() => void save(false)}>{action === 'save' ? '正在保存…' : '保存草稿'}</button>
        <button className="ws-button" type="submit" disabled={!!action}>{action === 'publish' ? '正在发布…' : '发布' + name}</button>
      </div>
    </form>
  </div>;
}

import { useRef, type KeyboardEvent } from 'react';
import { useSearchParams } from 'react-router-dom';
import Assignments from './Assignments';
import ParticipantTasks from './ParticipantTasks';
import '../../styles/my-tasks.css';

const tabs = [{ id: 'assignments', label: '作业提交' }, { id: 'activities', label: '活动分工' }] as const;

export default function MyTasks() {
  const [params, setParams] = useSearchParams();
  const active = params.get('tab') === 'activities' ? 'activities' : 'assignments';
  const tabList = useRef<HTMLDivElement>(null);
  function select(id: string) {
    const next = new URLSearchParams(params); next.set('tab', id); setParams(next);
  }
  function navigateTabs(event: KeyboardEvent<HTMLDivElement>) {
    const index = tabs.findIndex(t => t.id === active);
    const nextIndex = event.key === 'Home' ? 0 : event.key === 'End' ? tabs.length - 1
      : event.key === 'ArrowRight' ? (index + 1) % tabs.length : event.key === 'ArrowLeft' ? (index + tabs.length - 1) % tabs.length : null;
    if (nextIndex === null) return;
    event.preventDefault(); select(tabs[nextIndex].id);
    tabList.current?.querySelectorAll<HTMLButtonElement>('[role="tab"]')[nextIndex]?.focus();
  }
  return <div className="workspace-page">
    <header className="ws-header"><div><p className="ws-kicker">MY TASKS</p><h1>我的任务</h1><p>提交班级作业，完成活动分工。</p></div></header>
    <div className="my-task-tabs" role="tablist" aria-label="任务类型" ref={tabList} onKeyDown={navigateTabs}>
      {tabs.map(tab => <button type="button" className="ws-button light" role="tab" key={tab.id} id={`task-tab-${tab.id}`}
        aria-selected={active === tab.id} aria-controls={`task-panel-${tab.id}`} tabIndex={active === tab.id ? 0 : -1}
        onClick={() => select(tab.id)}>{tab.label}</button>)}
    </div>
    {/* 两个面板保持挂载，切换时保留作业草稿、上传状态和活动分工筛选。 */}
    <section className="my-task-panel" role="tabpanel" id="task-panel-assignments" aria-labelledby="task-tab-assignments" hidden={active !== 'assignments'}>
      <Assignments embedded />
    </section>
    <section className="my-task-panel" role="tabpanel" id="task-panel-activities" aria-labelledby="task-tab-activities" hidden={active !== 'activities'}>
      <ParticipantTasks embedded />
    </section>
  </div>;
}

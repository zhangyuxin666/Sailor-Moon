// 渲染活动进度条及已完成和总步骤数量。

import type { ReactNode } from 'react';

export default function ActivityProgress({ completed, total, children }: {
  completed?: number; total?: number; children?: ReactNode;
}) {
  const percentage = completed === undefined ? null : total ? Math.round(completed / total * 100) : 0;

  return <section className="ws-panel workspace-progress" aria-labelledby="activity-progress-title">
    <div className="workspace-heading">
      <h2 id="activity-progress-title">活动进度</h2>
      {percentage !== null && <strong>{percentage}%</strong>}
    </div>
    {percentage !== null && <progress aria-labelledby="activity-progress-title" value={percentage} max={100} />}
    {completed !== undefined && total !== undefined && <p>{completed} / {total} 人已签到</p>}
    {children}
  </section>;
}

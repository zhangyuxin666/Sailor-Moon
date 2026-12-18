// 发送活动浏览、停留和分享等行为事件。

import { useEffect } from 'react';

// 通用埋点入口：事件 UUID 用于去重，用户身份取自登录会话。
// 离开页面时继续发送；失败被忽略，当前没有持久化补发。
export function trackActivity(activityId: string, eventType: 'view' | 'click' | 'dwell' | 'share_clicked', durationMs?: number) {
  void fetch('/behavior/events', {
    method: 'POST',
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/json' },
    keepalive: true,
    body: JSON.stringify({
      event_id: crypto.randomUUID(), activity_id: activityId, event_type: eventType, duration_ms: durationMs,
    }),
  }).catch(() => {});
}

export function useActivityBehavior(activityId?: string) {
  useEffect(() => {
    if (!activityId) return;
    const id = activityId;
    const viewTimer = window.setTimeout(() => trackActivity(id, 'view'), 0);
    // 进入详情后的第一次真实点击记一次 click：衡量"看了但没点"和"点进去进一步了解"的转化
    function firstClick() {
      document.removeEventListener('pointerdown', firstClick);
      trackActivity(id, 'click');
    }
    document.addEventListener('pointerdown', firstClick, { once: true });
    let started = document.visibilityState === 'visible' ? performance.now() : null;

    // 结算可见期间停留，不足一秒忽略，单段最多五分钟。
    function flush() {
      if (started === null || !activityId) return;
      const duration = Math.min(300_000, Math.round(performance.now() - started));
      started = null;
      if (duration >= 1_000) trackActivity(activityId, 'dwell', duration);
    }

    function visibilityChanged() {
      if (document.visibilityState === 'hidden') flush();
      else started ??= performance.now();
    }

    document.addEventListener('visibilitychange', visibilityChanged);
    window.addEventListener('pagehide', flush);
    return () => {
      window.clearTimeout(viewTimer);
      document.removeEventListener('pointerdown', firstClick);
      flush();
      document.removeEventListener('visibilitychange', visibilityChanged);
      window.removeEventListener('pagehide', flush);
    };
  }, [activityId]);
}

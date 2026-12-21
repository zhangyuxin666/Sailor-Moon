export type Menu = { to: string; label: string; icon: string };
export type Section = { title: string; entries: Menu[]; selected: boolean };

// 同一组内保留各页的 URL，让群聊、收藏和浏览器返回键仍能直达原页面。
export function journalSections(menus: Menu[], pathname: string, manager: boolean): Section[] {
  const allowed = new Map(menus.map(item => [item.to, item]));
  const route = '/' + pathname.split('/')[1];
  const sections: Section[] = [];
  const group = (title: string, paths: [string, string][], aliases: string[] = []) => {
    const entries: Menu[] = [];
    for (const [path, label] of paths) {
      const item = allowed.get(path);
      if (item) entries.push({ ...item, label });
      allowed.delete(path);
    }
    if (entries.length) sections.push({
      title, entries, selected: entries.some(item => item.to === route) || aliases.includes(route),
    });
  };
  allowed.delete('/search');
  // 旧节点仍可能返回已下线的独立创建入口。
  allowed.delete('/agent');
  // 旧版服务端用 /analytics 表示管理者首页。
  if (manager && allowed.delete('/analytics') && !allowed.has('/portal')) {
    allowed.set('/portal', { to: '/portal', label: '首页', icon: '◈' });
  }
  group('首页', [['/portal', '首页']]);
  if (manager) {
    group('活动管理', [['/activity', '活动列表'], ['/assignments', '作业管理']],
      ['/knowledge', '/templates']);
  } else {
    group('我的任务', [['/my-tasks', '我的任务'], ['/assignments', '作业提交'], ['/activity-tasks', '活动分工']]);
    group('发现活动', [['/discover', '活动广场'], ['/participation', '签到与反馈'], ['/favorites', '我的收藏']]);
  }
  if (allowed.has('/workspace')) allowed.delete('/members');
  group('班级管理', [['/workspace', '班级管理'], ['/members', '班级管理']], ['/members']);
  group('消息中心', [['/chat', '班级群聊'], ['/my-notifications', '消息通知']]);
  group('设置', [['/settings', '个人设置'], ['/logs', '系统记录']], ['/my-files']);
  for (const item of allowed.values()) group(item.label, [[item.to, item.label]]);
  return sections;
}

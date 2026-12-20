// 判断会话失效等情况及前端处理策略。

// 判断当前失败是否需要中断操作并重新登录。普通的权限拒绝应由业务页面展示。
export function sessionRequired(path: string, status: number, code?: string, detail?: string): boolean {
  // 登录失败、首次匿名检查、初始化和退出由各自页面处理，避免递归打开登录框。
  if (['/auth/login', '/auth/bootstrap', '/auth/logout', '/auth/status'].includes(path.split('?')[0])) return false;
  // 强制改密有独立的页面引导，重复登录不会解除这个标记。
  if (code === 'password_change_required') return false;
  // 兼容后端专用错误码、401 以及旧接口的登录提示。不能把所有 403 都当成会话过期。
  return code === 'authentication_required' || status === 401 || (status === 403 && detail === '请先登录');
}

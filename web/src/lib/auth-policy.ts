// 定义登录后跳转、角色访问及改密相关的前端规则。

import type { Account } from '../types';

// 初始密码或管理员重置的临时密码需要先修改。用 Number 兼容接口返回的数字或数字字符串。
export function passwordChangeRequired(account: Account | null | undefined): boolean {
  return Number(account?.force_password_change ?? 0) > 0;
}

// 登录路由和管理员路由共用的判断顺序为身份、强制改密、基础角色。返回 null 表示无需跳转。
export function protectedRedirect(
  account: Account | null,
  pathname: string,
  managerOnly = false,
): string | null {
  if (!account) return '/login';
  // 改密页自身要排除在重定向之外，否则会反复跳回同一路径。
  if (passwordChangeRequired(account) && pathname !== '/settings') return '/settings';
  // 普通参与者即使有班委权限也不自动取得原管理者页面的访问资格。
  if (managerOnly && account.role !== 'manager') return '/portal';
  return null;
}

// 只接收路由守卫记录的站内路径。班级邀请码始终放在片段中。
export function loginDestination(from?: Partial<Location>, invite = ''): string {
  if (/^#join=[a-f0-9]{12}$/i.test(invite)) return '/portal' + invite;
  const path = from?.pathname;
  if (!path || !/^\/[a-z][a-z0-9_/-]*$/i.test(path) || /^\/login\/?$/i.test(path)) return '/portal';
  return path + (from.search?.startsWith('?') ? from.search : '') + (from.hash?.startsWith('#') ? from.hash : '');
}

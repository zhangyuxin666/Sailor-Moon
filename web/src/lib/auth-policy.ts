import type { Account } from '../types';

/** Initial or reset passwords only grant access to the password change screen. */
export function passwordChangeRequired(account: Account | null | undefined): boolean {
  return Number(account?.force_password_change ?? 0) > 0;
}

/** Shared by both route guards; password changes take precedence over role routing. */
export function protectedRedirect(
  account: Account | null,
  pathname: string,
  managerOnly = false,
): string | null {
  if (!account) return '/login';
  if (passwordChangeRequired(account) && pathname !== '/settings') return '/settings';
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

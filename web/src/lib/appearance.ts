import type { Account } from '../types';

// 素材编号与数据库中保存的编号一一对应。以后增加造型时从末尾追加。
export const LOOK_NAMES = [
  '薄荷背带', '紫发冒险', '莓果黑衫',
  '黑色马甲', '红发礼服', '丁香蔷薇',
  '银灰毛衣', '青柠礼裙', '森林背带',
] as const;

export type SavedAppearance = Pick<Account, 'id' | 'appearance_index' | 'appearance_version'>;

// 旧编辑器用 hair 选择整套立绘。只迁移本账号的记录，不读匿名草稿。
export function legacyAppearance(account: Account): number | null {
  if (account.appearance_index != null || account.appearance_version !== 0 || account.force_password_change) return null;
  try {
    const raw = localStorage.getItem('valley-character:' + account.username);
    const index = raw && JSON.parse(raw)?.hair;
    return Number.isInteger(index) && index >= 0 && index < LOOK_NAMES.length ? index : null;
  } catch {
    return null;
  }
}

// 轮询可能比保存更晚返回，不能让过期结果把新造型改回去。
export function mergeAppearance(current: Account | null, next: SavedAppearance) {
  if (!current || current.id !== next.id || current.appearance_version >= next.appearance_version) return current;
  return { ...current, appearance_index: next.appearance_index, appearance_version: next.appearance_version };
}

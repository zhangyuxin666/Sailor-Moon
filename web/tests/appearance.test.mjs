import assert from 'node:assert/strict';
import test from 'node:test';
import { loadTypeScript } from './load-typescript.mjs';

const { legacyAppearance, mergeAppearance } = await loadTypeScript('../src/lib/appearance.ts');
const original = { id: 'user1', username: 'aloe', appearance_index: null, appearance_version: 0 };

test('旧账号只能导入自己浏览器中有效的整套造型', () => {
  let raw;
  globalThis.localStorage = { getItem(key) {
    assert.equal(key, 'valley-character:aloe');
    return raw;
  } };
  try {
    for (const value of [null, 'bad json', '{}', '{"hair":-1}', '{"hair":9}', '{"hair":1.5}', '{"hair":"2"}']) {
      raw = value;
      assert.equal(legacyAppearance(original), null);
    }
    raw = '{"hair":8,"shirt":1}';
    assert.equal(legacyAppearance(original), 8);
    assert.equal(legacyAppearance({ ...original, appearance_index: 0 }), null);
    assert.equal(legacyAppearance({ ...original, appearance_version: 2 }), null);
    assert.equal(legacyAppearance({ ...original, force_password_change: 1 }), null);
    raw = '{"hair":0}';
    assert.equal(legacyAppearance(original), 0);
  } finally { delete globalThis.localStorage; }
});

test('不同账号、旧版本和退出后的迟到响应均不能覆盖当前装扮', () => {
  const update = { id: 'user1', appearance_index: 5, appearance_version: 2 };
  const saved = mergeAppearance(original, update);
  assert.deepEqual(saved, { ...original, ...update });
  assert.equal(mergeAppearance(saved, original), saved);
  assert.equal(mergeAppearance(saved, update), saved);
  assert.equal(mergeAppearance(saved, { ...update, id: 'user2', appearance_version: 4 }), saved);
  assert.equal(mergeAppearance(null, update), null);
});

import assert from 'node:assert/strict';
import test from 'node:test';
import { loadTypeScript } from './load-typescript.mjs';

const { roleTemplates, classPreview } = await loadTypeScript('../src/lib/role-options.ts');

test('四种模板的操作与管理范围', () => {
  const [leader, teacher, staff, editor] = roleTemplates;
  assert.equal(leader.scope, 'MEMBER');
  assert.deepEqual(leader.permissions, ['school:activity:list', 'school:attendance:manage', 'school:notice:publish']);
  assert.equal(teacher.scope, 'CUSTOM');
  assert.equal(new Set(teacher.permissions).size, 11);
  assert.ok(teacher.permissions.every(code => code.startsWith('school:')));
  assert.equal(staff.scope, 'ALL');
  assert.deepEqual(staff.permissions, ['school:class:list', 'school:activity:list', 'school:analytics:view',
    'school:member:manage', 'school:notice:publish']);
  assert.deepEqual(editor.permissions, ['system:dict:list', 'system:dict:add', 'system:dict:edit']);
});

test('同一操作合并班级并去重，空范围不会变成全部班级', () => {
  const classes = [{ id: 'A', name: '一班' }, { id: 'B', name: '二班' }];
  const own = { data_scope: 'MEMBER', class_ids: '' };
  const assigned = { data_scope: 'CUSTOM', class_ids: 'B' };
  assert.equal(classPreview([own], '', classes), '当前没有适用班级');
  assert.equal(classPreview([assigned], 'A', classes), '二班');
  assert.equal(classPreview([own, assigned], 'A,B', classes), '一班、二班');
  assert.equal(classPreview([own, { data_scope: 'ALL' }], '', classes), '本组织全部班级');
});

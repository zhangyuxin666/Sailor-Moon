import assert from 'node:assert/strict';
import test from 'node:test';
import { loadTypeScript } from './load-typescript.mjs';

const { journalSections } = await loadTypeScript('../src/lib/journal-nav.ts');
const menus = (...paths) => paths.map(to => ({ to, label: to, icon: '' }));

test('管理者的活动和班级各有一个主入口，原始菜单不变', () => {
  const input = menus('/portal', '/analytics', '/assignments', '/activity', '/workspace', '/members', '/chat', '/my-notifications', '/settings', '/logs', '/search');
  const groups = journalSections(input, '/members/42', true);
  assert.deepEqual(groups.map(g => g.title), ['首页', '活动管理', '班级管理', '消息中心', '设置']);
  assert.deepEqual(groups[1].entries.map(e => e.to), ['/activity', '/assignments']);
  assert.equal(groups.find(g => g.selected).title, '班级管理');
  assert.equal(input[2].label, '/assignments');
});

test('参与者可从任务提交作业，只有被授权时才显示班级管理', () => {
  const input = menus('/portal', '/my-tasks', '/assignments', '/discover', '/favorites', '/settings');
  const groups = journalSections(input, '/assignments/1', false);
  assert.deepEqual(groups.map(g => g.title), ['首页', '我的任务', '发现活动', '设置']);
  assert.equal(groups.find(g => g.selected).title, '我的任务');
  assert.equal(journalSections(input.concat(menus('/members')), '/members', false).find(g => g.selected).title, '班级管理');
});

test('仅保留改密权限时不会出现其他入口', () => {
  const groups = journalSections(menus('/settings'), '/settings', true);
  assert.equal(groups.length, 1);
  assert.equal(groups[0].entries.length, 1);
});

test('管理者旧版统计入口归到首页，活动管理只保留活动和作业', () => {
  const groups = journalSections(menus('/analytics', '/activity', '/agent', '/assignments'), '/portal', true);
  assert.deepEqual(groups.map(g => g.title), ['首页', '活动管理']);
  assert.equal(groups[0].selected, true);
  assert.deepEqual(groups.flatMap(g => g.entries.map(e => e.to)), ['/portal', '/activity', '/assignments']);
});

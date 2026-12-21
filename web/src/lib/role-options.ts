// 模板只填写表单。保留明确的权限清单，新增功能不会自动进入已有岗位。
export const roleTemplates = [
  { name: '班委', scope: 'MEMBER', permissions: [
    'school:activity:list', 'school:attendance:manage', 'school:notice:publish',
  ] },
  { name: '班主任', scope: 'CUSTOM', permissions: [
    'school:class:list', 'school:member:manage', 'school:notice:publish', 'school:analytics:view',
    'school:activity:list', 'school:activity:publish', 'school:activity:edit',
    'school:attendance:manage', 'school:feedback:view', 'school:assignment:publish', 'school:assignment:review',
  ] },
  { name: '教务员', scope: 'ALL', permissions: [
    'school:class:list', 'school:activity:list', 'school:analytics:view', 'school:member:manage', 'school:notice:publish',
  ] },
  { name: '活动状态管理员', scope: 'MEMBER', permissions: [
    'system:dict:list', 'system:dict:add', 'system:dict:edit',
  ] },
] as const;

type ScopeRole = { data_scope: string; class_ids: string };
type Classroom = { id: string; name: string };

// 在每项操作上单独合并班级。成员筛选框只影响人员列表，不影响实际授权。
export function classPreview(roles: ScopeRole[], membership: string, classes: Classroom[]) {
  if (roles.some(r => r.data_scope === 'ALL')) return '本组织全部班级';
  const ids = new Set(roles.flatMap(r => (r.data_scope === 'MEMBER' ? membership : r.class_ids).split(',')));
  return classes.filter(c => ids.has(c.id)).map(c => c.name).join('、') || '当前没有适用班级';
}

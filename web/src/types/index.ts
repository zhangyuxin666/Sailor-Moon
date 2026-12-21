/**
 * 全局 TypeScript 类型定义
 * 对照后端 Spring Boot API 返回形状，确保前端调用时类型安全。
 */
import type { Generation } from './generation';

/** 登录账号信息 */
export interface Account {
  id: string;
  username: string;
  display_name: string;
  role: 'manager' | 'participant';
  force_password_change?: number;
  appearance_index: number | null;
  appearance_version: number;
  [key: string]: unknown;
}

/** /auth/status 返回 */
export interface AuthStatus {
  account: Account | null;
  initialized: boolean;
}

/** 班级信息 */
export interface ClassInfo {
  organization_id?: string;
  id: string;
  name: string;
  member_count?: number;
}

/** 待办/作业摘要（出现在 /portal/dashboard 的 todos 列表中） */
export interface TodoSummary {
  id: string;
  title: string;
  class_name: string;
  deadline: string;
  /** 管理者视角：总人数 */
  total_count?: number;
  /** 管理者视角：已完成人数 */
  done_count?: number;
  /** 参与者视角：我的提交状态 */
  my_status?: 'done' | 'pending';
}

/** /portal/dashboard 返回 */
export interface DashboardData {
  classes?: ClassInfo[];
  todos?: TodoSummary[];
  activity_tasks?: ActivityTask[];
}

/** Agent 草案的 workflow 各步骤 */
export interface DraftWorkflow {
  create_plan?: boolean;
  create_form?: boolean;
  assign_tasks?: boolean;
  create_calendar?: boolean;
  schedule_reminder?: boolean;
  publish_message?: boolean;
  collect_submission?: boolean;
  [key: string]: boolean | undefined;
}

/** Agent 草案详情 */
export interface DraftDetail {
  intent_type: 'assignment' | 'activity' | 'survey' | 'notice';
  complexity: 'simple' | 'standard' | 'complex';
  title: string;
  description?: string;
  summary?: string;
  deadline?: string;
  event_time?: string;
  missing_information?: string[];
  reasoning?: string;
  workflow: DraftWorkflow;
  generation?: Generation;
  form_fields?: PublicFormField[];
  execution_plan?: DraftExecutionPlan;
  [key: string]: unknown;
}

/** Agent 草案列表项 */
export interface DraftItem {
  id: string;
  intent_type?: DraftDetail['intent_type'];
  updated_at?: string;
  raw_input?: string;
  class_id?: string;
  title: string;
  summary: string;
  class_name: string;
  status: 'draft' | 'published';
  draft: DraftDetail;
  result_type?: string;
  result_id?: string;
  run_id?: string;
}

/** /agent/drafts 返回 */
export interface DraftListResponse {
  drafts: DraftItem[];
}

/** 发布草案返回 */
export interface PublishResult {
  status?: 'published' | string;
  result_type: 'todo' | 'activity' | 'notice' | string;
  result_id?: string;
  run_id?: string;
  run_status?: string;
  missing_information?: string[];
}

/** 作业/待办详情中的参与者 */
export interface TodoParticipant {
  account_id: string;
  student_no?: string;
  display_name: string;
  status: 'done' | 'pending';
  submitted_at?: string;
  original_filename?: string;
}

/** 作业/待办详情 */
export interface TodoDetail {
  todo: {
    id: string;
    title: string;
    description?: string;
    deadline?: string;
  };
  participants: TodoParticipant[];
  /** 参与者视角：我的提交记录 */
  assignment?: {
    status?: 'pending' | 'done';
    submitted_at?: string | null;
    original_filename?: string;
    note?: string;
    file_url?: string;
  };
}

/** 班级成员 */
export interface Member {
  id: string;
  student_no?: string;
  display_name: string;
  username: string;
  status: string;
  created_at: string;
}

/** /classes/{id}/members 返回 */
export interface MemberListResponse {
  members: Member[];
}

/** Excel 导入结果 */
export interface ImportResult {
  count: number;
}

/** 审计日志 */
export interface AuditLog {
  detail_json?: string;
  id?: string;
  action: string;
  resource_type?: string;
  resource_id?: string;
  created_at: string;
}

/** /audit-logs 返回 */
export interface AuditLogResponse {
  logs: AuditLog[];
}

/** 活动列表项 */
export interface ActivityItem {
  status_label?: string;
  id: string;
  title: string;
  status: 'queued' | 'running' | 'ready' | 'failed' | 'finished' | string;
  raw_input?: string;
  created_at: string;
}

/** /portal/activities 返回 */
export interface ActivityListResponse {
  activities: ActivityItem[];
}

/** 活动策划 */
export interface ActivityPlan {
  generation?: Generation;
  analysis_generation?: Generation;
  title?: string;
  description?: string;
  event_time?: string;
  materials?: string[];
}

/** Confirmed plan data is separate from persisted task rows. */
export interface DraftExecutionPlan extends ActivityPlan {
  tasks?: Array<{ title: string; account_id: string; assignee: string }>;
  form_fields?: PublicFormField[];
  remind_minutes_before?: number;
  tool_intents?: Array<{ tool: string; arguments?: Record<string, unknown> }>;
}

/** 活动任务 */
export interface ActivityTask {
  id: string;
  title: string;
  assignee: string;
  account_id?: string;
  activity_id?: string;
  activity_title?: string;
  activity_status?: string;
  description?: string;
  deadline?: string | null;
  priority?: string;
  version?: number;
  unassigned_reason?: string | null;
  depends_on?: string[];
  status: 'done' | 'pending';
}

/** 活动表单 */
export interface ActivityForm {
  id: string;
  [key: string]: unknown;
}

/** 活动提醒 */
export interface ActivityReminder {
  error?: string | null;
  id: string;
  remind_at: string;
  message: string;
  status: 'scheduled' | 'sent' | 'cancelled' | string;
}

/** 活动执行步骤 */
export interface ActivityStep {
  id?: string | number;
  step: string;
  detail?: string;
  status?: string;
  phase?: string;
  error?: string | null;
  attempts?: number;
}

/** 通知记录 */
export interface ActivityDelivery {
  id: string;
  logical_key?: string;
  kind: 'announcement' | 'reminder' | 'manual' | string;
  content: string;
  status: 'sent' | 'failed' | string;
}

/** 活动详情 */
export interface ActivityDetail {
  public_status?: { revision: string; public_code?: string; default_label?: string };
  status_options?: { code: string; label: string; version: string }[];
  run_id?: string | null;
  class_chat_available?: boolean;
  activity: {
    id: string;
    title?: string;
    status: string;
    status_label?: string;
    raw_input?: string;
    version?: number;
    cancel_reason?: string;
    created_at: string;
  };
  plan?: ActivityPlan;
  tasks?: ActivityTask[];
  forms?: ActivityForm[];
  reminders?: ActivityReminder[];
  steps?: ActivityStep[];
  deliveries?: ActivityDelivery[];
}

/** 报名统计 */
export interface FormStats {
  form_id?: string;
  title?: string;
  count: number;
  fields?: PublicFormField[];
  settings?: RegistrationSettings;
  registrations: Array<{
    name: string;
    contact: string;
    created_at: string;
    extra?: Record<string, unknown>;
    id?: number;
    status?: string;
    cancelled_at?: string | null;
  }>;
}

export interface RunDetails {
  id?: string;
  status: string;
  error?: string | null;
  attempts?: number;
  agent_run?: { id?: string; status: string; phase?: string; error?: string | null };
  result?: {
    status?: string;
    data?: { missing_information?: string[]; [key: string]: unknown };
    error?: string | null;
  } | null;
  input?: Record<string, unknown> | null;
  plan?: DraftExecutionPlan | null;
  next_actions?: string[];
}

/** 公开报名表单字段 */
export interface PublicFormField {
  name: string;
  label: string;
  type: 'text' | 'select' | string;
  required?: boolean;
  options?: string[];
}

/** /public/forms/{id} 返回 */
export interface RegistrationSettings {
  id: string;
  capacity: number | null;
  registration_deadline?: string | null;
  registration_status: string;
  version: number;
  registration_count?: number;
  remaining?: number | null;
  accepting_registrations?: boolean;
  closed_reason?: string | null;
}

export interface PublicFormData extends Partial<RegistrationSettings> {
  activity_title: string;
  description: string;
  event_time?: string;
  fields: PublicFormField[];
}

/** 复盘结果 */
export interface RecapResult {
  recap: string;
}

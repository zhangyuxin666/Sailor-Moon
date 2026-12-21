"""模型输出与用户明确要求冲突时，验证最终保存的字段。"""

import pytest

from ai_service.draft_output import (
    apply_step_preferences, form_fields, normalize_task, reminder_minutes, requests_task_assignment,
)


@pytest.mark.parametrize(("request_text", "model", "minutes"), [
    ("提前半个小时在班级群里提醒", 120, 30),
    ("提前２天站内提醒", "一小时", 2880),
    ("提前0分钟提醒", 60, 0),
    ("提前365天提醒", 30, 525600),
    ("", " 15 ", 15),
    ("", "两小时", 120),
    ("", True, 60),
    ("", -1, 60),
    ("", 525601, 60),
    ("", "999999天", 60),
])
def test_reminder_precedence_and_bounds(request_text, model, minutes):
    assert reminder_minutes(request_text, model) == minutes


def test_workflow_opt_out_preserves_unrelated_steps():
    workflow = dict.fromkeys(["create_form", "assign_tasks", "create_calendar",
                              "schedule_reminder", "publish_message"], True)
    text = "不要自动创建报名表，不需要分工，只在站内提醒。"
    assert apply_step_preferences(workflow, text) == {
        "create_form": False, "assign_tasks": False, "create_calendar": True,
        "schedule_reminder": True, "publish_message": False,
    }
    assert not requests_task_assignment(text)
    assert requests_task_assignment("安排小王负责签到，不用创建日历。")


def test_form_repair_handles_collisions_in_generated_names():
    fields = form_fields([
        {"name": "field_2", "label": " 原题 "},
        {"name": "不是标识符", "type": "单选题", "options": " 大巴、步行，大巴"},
        {"name": "field_3", "type": "radio", "options": [" ", None], "required": "否"},
    ])
    assert len({field["name"] for field in fields}) == 3
    assert fields[0]["label"] == "原题"
    assert fields[1]["type"] == "select"
    assert fields[1]["options"] == ["大巴", "步行"]
    assert fields[2]["type"] == "text"
    assert fields[2]["required"] is False
    assert form_fields(fields) == fields


def test_question_and_option_storage_limits():
    options = ["长" * 1001, "边" * 1000] + [str(i) for i in range(101)]
    fields = form_fields([{"type": "select", "options": options, "label": "题" * 256}] + ["备注"] * 100)
    assert len(fields) == 100
    assert len(fields[0]["label"]) == 255
    assert fields[0]["options"] == options[1:101]


def test_normalizing_task_twice_keeps_dependencies_and_deadline():
    task = {"key": "send", "depends_on": " check、prepare,check ", "priority": "紧急",
            "account_id": None, "deadline": "2027-01-01T00:05Z"}
    normalize_task(task)
    assert task["depends_on"] == ["check", "prepare"]
    assert task["account_id"] == ""
    assert task["priority"] == "urgent"
    assert task["deadline"] == "2027-01-01T00:05:00+00:00"
    saved = task.copy()
    normalize_task(task)
    assert task == saved

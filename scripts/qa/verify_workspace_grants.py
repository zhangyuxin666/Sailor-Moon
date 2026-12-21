"""用真实账号验收角色、各项权限及数据范围。只允许已初始化的 compose.test.yml 单节点。

运行 python -X utf8 -u scripts/qa/verify_workspace_grants.py
依赖 requests 与现有浏览器验收环境。测试只用本轮创建的组织和账号。
"""

from copy import copy
from datetime import datetime, timedelta, timezone
import secrets
import time
from uuid import uuid4

import requests

from verify_role_flows import isolated_base


WORKSPACE = "/auth/workspace"
ACTIVITIES = "school:activity:list"
CLASSES = "school:class:list"
PUBLISH = "school:activity:publish"
EDIT = "school:activity:edit"
ATTENDANCE = "school:attendance:manage"
FEEDBACK = "school:feedback:view"
ASSIGN = "school:assignment:publish"
REVIEW = "school:assignment:review"
MEMBERS = "school:member:manage"
NOTICE = "school:notice:publish"
STATS = "school:analytics:view"
PAGES = {
    ACTIVITIES: "activities", CLASSES: "classes", PUBLISH: "publish_activity",
    EDIT: "edit_activity", ATTENDANCE: "attendance", FEEDBACK: "feedback",
    ASSIGN: "publish_assignment", REVIEW: "review_assignment", MEMBERS: "roster",
    NOTICE: "notice", STATS: "statistics", "system:dict:list": "dictionary",
}
SCHOOL = {key for key in PAGES if key.startswith("school:")}
DICTIONARY = {"system:dict:list", "system:dict:add", "system:dict:edit"}


def request_id():
    return str(uuid4())


class User:
    def __init__(self, base, name, manager=False):
        self.base = base
        self.session = requests.Session()
        self.session.trust_env = False
        self.credentials = dict(username="qa_" + secrets.token_hex(8),
                                password=secrets.token_urlsafe(18) + "Aa8")
        self.id = self.call("/auth/register", {
            **self.credentials, "display_name": name, "accept_privacy": True,
            "role": "manager" if manager else "participant",
        })["id"]

    def call(self, path, body=None, *, method=None, status=200, upload=None, download=False):
        verb = method or ("GET" if body is None else "POST")
        r = self.session.request(
            verb, self.base + path, headers={"Origin": self.base}, timeout=30,
            allow_redirects=False, json=body if upload is None else None,
            data=body if upload else None, files=upload,
        )
        assert r.status_code == status, (verb, path, status, r.status_code, r.text[:200])
        if download:
            return r.content
        return r.json() if r.content else None

    def another_device(self):
        other = copy(self)
        other.session = requests.Session()
        other.session.trust_env = False
        account = other.call("/auth/login", self.credentials)
        assert account["id"] == self.id and account["role"] == "participant"
        return other

    def session_id(self):
        return self.session.cookies.get("activity_session")


def ids(rows):
    return {r["id"] for r in rows}


class RoleChecks:
    def __init__(self, base, *, second_session=False):
        self.admin = User(base, "本校老师", manager=True)
        outsider = User(base, "外校老师", manager=True)
        self.actor = User(base, "受权成员")
        self.peer = User(base, "提交作业的同学")
        self.second = User(base, "提交反馈的同学")
        self.org = self.admin.call(WORKSPACE)["scopes"][0]["id"]
        self.root = f"{WORKSPACE}/{self.org}"
        self.external_root = WORKSPACE + "/" + outsider.call(WORKSPACE)["scopes"][0]["id"]
        self.own = self.admin.call("/classes", {"name": "一班"})["id"]
        self.other = self.admin.call("/classes", {"name": "二班"})["id"]
        self.foreign = outsider.call("/classes", {"name": "外校班级"})["id"]
        self.school = {self.own, self.other}
        self.path = self.class_path(self.other)
        for cid, classmates in [(self.own, [self.actor]), (self.other, [self.peer, self.second])]:
            invite = self.admin.call(f"/classes/{cid}/invite?enabled=true", {})
            for student in classmates:
                student.call("/classes/join", {"class_id": cid, "code": invite["code"]})
        self.future = (datetime.now(timezone.utc) + timedelta(days=7)).replace(microsecond=0).isoformat()
        self.event = dict(title="读书分享会", description="一起交流阅读心得", event_time=self.future)
        self.work = dict(title="读书笔记", deadline=self.future, description="阅读一篇文章",
                         kind="homework", notify_class=False)
        self.notice = dict(title="班会通知", content="明天请带好读书笔记")
        # 角色测试开始前建立第二台设备的会话。浏览器验收使用自己的独立上下文。
        self.devices = [self.actor]
        if second_session:
            self.devices.append(self.actor.another_device())
        self.sessions = [device.session_id() for device in self.devices]
        assert all(self.sessions) and len(set(self.sessions)) == len(self.devices)

    def class_path(self, cid):
        return self.root + "/classes/" + cid

    def role(self, name, codes, *, scope="MEMBER", selected=(), key=None):
        body = dict(name=name, role_key=key, enabled=True, data_scope=scope,
                    class_ids=list(selected), permissions=sorted(codes))
        self.admin.call(self.root + "/roles", body)
        role = next(r for r in self.admin.call(self.root + "/roles")["roles"] if r["name"] == name)
        expected = set(codes)
        if any(code.startswith("system:dict:") for code in codes):
            expected.add("system:dict:list")
        assert role["role_key"] and set(role["permissions"].split(",")) == expected
        return role["id"]

    def grant(self, *roles):
        self.admin.call(self.root + "/grant", dict(account=self.actor.id, role_ids=list(roles)))

    def menu(self, codes):
        version = None
        for device, original in zip(self.devices, self.sessions):
            nav = device.call(WORKSPACE)
            assert device.session_id() == original, "授权变更替换了登录会话"
            links = {v["to"] for v in nav["menus"]}
            assert nav["role"] == "participant" and "/my-tasks" in links
            assert not links.intersection({"/activity", "/members", "/analytics"})
            assert ("/workspace" in links) == bool(codes)
            assert len(nav["scopes"]) == int(bool(codes))
            if codes:
                scope = nav["scopes"][0]
                assert scope["id"] == self.org and set(scope["permissions"]) == set(codes), scope
                assert ids(scope["pages"]) == {PAGES[c] for c in codes if c in PAGES}
                if version is not None:
                    assert scope["workspace_version"] == version
                version = scope["workspace_version"]
        self.actor.call(self.root + "/roles", status=403)
        self.actor.call("/analytics/overview", status=403)
        self.actor.call(f"/classes/{self.other}/members", status=403)
        for permission, route in [(ACTIVITIES, "/activities"), (CLASSES, "/classes"),
                                  ("system:dict:list", "/dictionary")]:
            if permission not in codes:
                self.actor.call(self.root + route, status=403)
        return version

    def check_scope(self, code, allowed):
        if code == ACTIVITIES:
            path = "/activity-classes"
        elif code == CLASSES:
            path = "/classes"
        else:
            path = "/action-classes?permission=" + code
        for device in self.devices:
            assert ids(device.call(self.root + path)) == allowed, (code, allowed)
        self.actor.call(self.external_root + path, status=403)

    def single(self, code):
        """仅授予一项操作，指定的二班并非受权人所在的一班。"""
        role = self.role(PAGES[code], [code], scope="CUSTOM", selected=[self.other])
        self.grant(role)
        self.menu({code})
        self.check_scope(code, {self.other})
        for missing in SCHOOL - {ACTIVITIES, CLASSES, code}:
            self.actor.call(self.root + "/action-classes?permission=" + missing, status=403)
        return role

    def deny_actions(self, path):
        for suffix, body in [
            ("/events", self.event), ("/events?permission=" + EDIT, None),
            ("/events?permission=" + ATTENDANCE, None), ("/events?permission=" + FEEDBACK, None),
            ("/todos", self.work), ("/todos", None), ("/members", None),
            ("/notices", self.notice), ("/analytics?days=30", None),
        ]:
            self.actor.call(path + suffix, body, status=403)

    def presets(self):
        catalog = self.admin.call(self.root + "/roles")["tree"]
        assert SCHOOL <= {n.get("permission") for n in catalog}
        self.menu(set())
        self.deny_actions(self.path)
        self.admin.call(self.root + "/roles", dict(name="越范围", data_scope="CUSTOM",
                        class_ids=[self.foreign], permissions=[STATS]), status=403)
        self.admin.call(self.root + "/roles", dict(name="禁止下放", permissions=["system:role:auth"]), status=400)
        self.actor.call(self.root + "/grant", dict(account=self.actor.id, role_ids=[]), status=403)
        previous = self.role("原有活动查阅", [ACTIVITIES], key="class_leader")
        leader = self.role("班委", [ACTIVITIES, ATTENDANCE, NOTICE])
        teacher = self.role("班主任", SCHOOL, scope="CUSTOM", selected=[self.other])
        staff_codes = {ACTIVITIES, CLASSES, STATS, MEMBERS, NOTICE}
        staff = self.role("教务员", staff_codes, scope="ALL")
        editor = self.role("活动状态管理员", DICTIONARY)
        self.menu(set())  # 创建角色并不授予任何人权限。
        self.grant(previous)
        self.menu({ACTIVITIES})
        self.deny_actions(self.class_path(self.own))
        print("PASS 普通参与者、历史只读角色与禁止下放的系统权限")

        self.grant(leader)
        leader_version = self.menu({ACTIVITIES, ATTENDANCE, NOTICE})
        for code in [ACTIVITIES, ATTENDANCE, NOTICE]:
            self.check_scope(code, {self.own})
        self.actor.call(self.root + "/activities?classId=" + self.other, status=403)
        self.actor.call(self.class_path(self.own) + "/members", status=403)
        self.actor.call(self.class_path(self.own) + "/notices", self.notice)
        self.deny_actions(self.path)
        self.grant(leader)
        assert self.menu({ACTIVITIES, ATTENDANCE, NOTICE}) == leader_version
        print("PASS 班委限本人所在班级，重复保存相同授权不影响会话")

        self.grant(teacher)
        self.menu(SCHOOL)
        for code in SCHOOL:
            self.check_scope(code, {self.other})
        assert ids(self.actor.call(self.path + "/members")["members"]) == {self.peer.id, self.second.id}
        assert not self.actor.call(self.path + "/todos")["todos"]
        assert self.actor.call(self.path + "/todos/publish-options")["can_notify"] is True
        assert self.actor.call(self.path + "/analytics")["summary"]["members"] == 2
        for cid in [self.own, self.foreign]:
            self.deny_actions(self.class_path(cid))
        self.deny_actions(self.external_root + "/classes/" + self.foreign)
        self.actor.call(self.root + "/grant", dict(account=self.actor.id, role_ids=[teacher]), status=403)
        print("PASS 班主任仅可管理指定班级，不可授权他人或跨组织操作")

        self.grant(staff)
        self.menu(staff_codes)
        for code in staff_codes:
            self.check_scope(code, self.school)
        for cid, count in [(self.own, 1), (self.other, 2)]:
            assert len(self.actor.call(self.class_path(cid) + "/members")["members"]) == count
            assert self.actor.call(self.class_path(cid) + "/analytics")["summary"]["members"] == count
        self.actor.call(self.path + "/todos", self.work, status=403)
        self.actor.call(self.class_path(self.own) + "/events", self.event, status=403)
        self.actor.call(self.class_path(self.foreign) + "/members", status=403)
        print("PASS 教务员查看本组织全部班级，未获授权的操作仍被拒绝")

        self.grant(editor)
        self.menu(DICTIONARY)
        self.deny_actions(self.class_path(self.own))
        path = self.root + "/dictionary"
        self.actor.call(path, dict(code="check", label="待审核", enabled=True))
        entry = next(r for r in self.actor.call(path) if r["code"] == "check")
        self.actor.call(path, {**entry, "label": "已审核"}, method="PUT")
        entry = next(r for r in self.actor.call(path) if r["code"] == "check")
        assert entry["label"] == "已审核"
        self.actor.call(path + "/check?version=" + entry["version"], method="DELETE", status=403)
        print("PASS 活动状态管理员可新增和修改，默认无删除权限")

        for action in ["list", "add", "edit", "remove"]:
            code = "system:dict:" + action
            self.grant(self.role("单项状态权限 " + action, [code]))
            self.menu({"system:dict:list", code})
            self.actor.call(self.external_root + "/dictionary", status=403)
            create = dict(code="new", label="待签到", enabled=True)
            self.actor.call(path, create, status=200 if action == "add" else 403)
            entry = next(r for r in self.actor.call(path) if r["code"] == "check")
            self.actor.call(path, {**entry, "label": "签到中"}, method="PUT", status=200 if action == "edit" else 403)
            self.actor.call(path + "/check?version=" + entry["version"], method="DELETE",
                            status=200 if action == "remove" else 403)
        remaining = {r["code"] for r in self.admin.call(path)}
        assert "new" in remaining and "check" not in remaining
        print("PASS 活动状态查看、新增、修改、删除可独立授权，写入权限自动补齐查看权限")

    def classroom(self):
        self.single(MEMBERS)
        direct = f"/classes/{self.other}"
        members = self.path + "/members"
        self.actor.call(direct + "/members", status=403)
        self.actor.call(self.path + "/notices", self.notice, status=403)
        assert ids(self.actor.call(members)["members"]) == {self.peer.id, self.second.id}
        student = dict(username="qa_" + secrets.token_hex(8), display_name="新同学",
                       student_no="1001", password=secrets.token_urlsafe(18) + "Aa8")
        self.actor.call(self.class_path(self.own) + "/students", student, status=403)
        self.actor.call(self.path + "/students", student)
        roster = self.actor.call(members)["members"]
        assert len(roster) == 3 and any(r["username"] == student["username"] for r in roster)
        assert ids(roster) == ids(self.admin.call(direct + "/members")["members"])
        invite = self.path + "/invite"
        code = self.actor.call(invite + "?enabled=true", {})["code"]
        assert code == self.admin.call(direct + "/invite")["code"] == self.actor.call(invite)["code"]
        self.actor.call(invite + "?enabled=false", {})
        assert not self.admin.call(direct + "/invite").get("code")
        print("PASS 单独管理成员，新增成员和开关邀请码同步至原班级")

        self.assign = self.single(ASSIGN)
        self.actor.call(members, status=403)
        self.actor.call(invite + "?enabled=true", {}, status=403)
        todos = self.path + "/todos"
        assert self.actor.call(todos + "/publish-options") == {"member_count": len(roster), "can_notify": False}
        self.actor.call(todos, {**self.work, "notify_class": True}, status=403)
        self.actor.call(todos, status=403)
        posted = self.actor.call(todos, self.work)
        tid = posted["id"]
        assert posted["assigned_count"] == len(roster)
        detail = "/todos/" + tid
        attachment = detail + "/submissions/" + self.peer.id + "/file"
        messages = f"/api/chat/rooms/{self.other}/messages"
        assert not self.peer.call(messages)["messages"]
        payload = "阅读笔记附件".encode()
        self.peer.call(detail + "/submit", {"note": "我的读书笔记"},
                       upload={"file": ("note.txt", payload, "text/plain")})
        for path in [detail, attachment, self.path + detail, self.path + attachment]:
            self.actor.call(path, status=403)
        print("PASS 只发布作业时无权查看提交、代发通知或下载附件")

        self.single(REVIEW)
        self.actor.call(todos, self.work, status=403)
        assert ids(self.actor.call(todos)["todos"]) == {tid}
        other_tid = self.admin.call(f"/classes/{self.own}/todos", self.work)["id"]
        self.actor.call(todos + "/" + other_tid, status=404)
        self.actor.call(f"{todos}/{other_tid}/submissions/{self.peer.id}/file", status=404)
        self.actor.call(self.class_path(self.own) + detail, status=403)
        result = self.actor.call(self.path + detail)
        assert result["todo"]["title"] == self.work["title"]
        for view in [result, self.admin.call(detail)]:
            assert {r["account_id"] for r in view["participants"]} == ids(roster)
            answer = next(r for r in view["participants"] if r["account_id"] == self.peer.id)
            assert answer["note"] == "我的读书笔记" and answer["status"] == "done"
            assert answer["original_filename"] == "note.txt"
        assert self.actor.call(self.path + attachment, download=True) == payload
        assert self.admin.call(attachment, download=True) == payload
        print("PASS 查收作业可见真实提交和原始附件，不可借用其他班作业编号")

        self.notice_role = self.single(NOTICE)
        self.actor.call(self.path + attachment, status=403)
        self.actor.call(todos, self.work, status=403)
        self.actor.call(self.path + "/notices", self.notice)
        for viewer in [self.admin, self.peer]:
            received = viewer.call(messages)["messages"]
            assert len(received) == 1 and self.notice["content"] in received[0]["body"]
            assert received[0]["is_notice"] is True
        copied = self.peer.call(messages, dict(client_message_id=request_id(), body=received[0]["body"]))
        assert copied["is_notice"] is False
        self.peer.call(messages, dict(client_message_id="notice:" + request_id(), body="普通消息"), status=422)
        print("PASS 同样的正文由普通成员发送时仍按普通消息展示")
        self.grant(self.assign, self.notice_role)
        self.menu({ASSIGN, NOTICE})
        assert self.actor.call(todos + "/publish-options")["can_notify"] is True
        combined = self.actor.call(todos, {**self.work, "notify_class": True})["id"]
        assert any(m.get("todo_id") == combined for m in self.peer.call(messages)["messages"])
        print("PASS 单独发布班级通知，以及叠加两项权限后随作业通知同班同学")

    def events(self):
        events = self.path + "/events"
        self.single(PUBLISH)
        self.actor.call(events + "?permission=" + EDIT, status=403)
        self.actor.call("/activities", dict(class_id=self.other, text="不能绕过工作台发布活动。",
                                            notify_class=False), status=403)
        queued = self.actor.call(events, self.event)
        aid = queued["activity_id"]
        event = events + "/" + aid
        source = "/activities/" + aid
        self.actor.call(event, self.event, method="PATCH", status=403)
        different = self.admin.call("/activities", dict(class_id=self.own, text="阅读交流会，时间待确认。",
                                                       notify_class=False), status=202)["activity_id"]
        wrong = events + "/" + different
        timeout = time.monotonic() + 90
        while True:
            saved = self.admin.call(source)["activity"]
            if saved["status"] == "ready":
                break
            assert saved["status"] != "failed" and time.monotonic() < timeout, (aid, saved["status"])
            time.sleep(0.5)
        assert saved["title"] == self.event["title"]
        print("PASS 单独发布活动，异步处理后组织负责人可见")

        self.single(EDIT)
        self.actor.call(events, self.event, status=403)
        items = self.actor.call(events + "?permission=" + EDIT)["items"]
        assert ids(items) == {aid}
        changes = {**self.event, "title": "读书交流日", "expected_version": items[0]["version"]}
        self.actor.call(wrong, changes, method="PATCH", status=404)
        self.actor.call(event, changes, method="PATCH")
        self.actor.call(event, changes, method="PATCH", status=409)
        assert self.admin.call(source)["activity"]["title"] == changes["title"]
        self.actor.call(event + "/check-ins", status=403)
        self.single(ACTIVITIES)
        visible = self.actor.call(self.root + "/activities")
        assert ids(visible) == {aid} and visible[0]["title"] == changes["title"]
        self.actor.call(event, changes, method="PATCH", status=403)
        print("PASS 编辑活动仅限指定班级，并拒绝过期版本覆盖")

        for student in [self.peer, self.second]:
            enrollment = f"/discovery/activities/{aid}/enrollment"
            registration = dict(name=student.call(enrollment)["name"], extra={}, request_id=request_id(),
                                contact=student.credentials["username"] + "@example.org")
            assert student.call(enrollment, registration)["status"] == "active"
        self.single(ATTENDANCE)
        self.actor.call(event + "/feedback", status=403)
        self.actor.call(event, changes, method="PATCH", status=403)
        self.actor.call(wrong + "/check-ins", status=404)
        check_ins = event + "/check-ins"
        check = dict(account_id=self.peer.id, request_id=request_id())
        self.actor.call(check_ins, check, status=400)
        participation = source + "/participation"
        settings = dict(expected_version=self.admin.call(participation)["version"], request_id=request_id(),
                        attendance_open=True, feedback_open=True)
        self.actor.call(participation + "/settings", settings, method="PUT", status=403)
        self.admin.call(participation + "/settings", settings, method="PUT")
        assert self.actor.call(events + "?permission=" + ATTENDANCE)["items"][0]["attendance_open"]
        self.actor.call(check_ins, dict(account_id=self.actor.id, request_id=request_id()), status=403)
        roster = self.actor.call(check_ins)["items"]
        assert {r["account_id"] for r in roster} == {self.peer.id, self.second.id}
        assert not any(r["checked_in"] for r in roster)
        self.actor.call(check_ins, check)
        self.actor.call(check_ins, check)
        assert self.peer.call(participation + "/me")["checked_in"] is True
        self.second.call(source + "/check-ins", dict(request_id=request_id()))
        checked = {r["account_id"] for r in self.actor.call(check_ins)["items"] if r["checked_in"]}
        assert checked == {self.peer.id, self.second.id}
        print("PASS 协助签到仅对开放活动和本班成员有效，重复请求不重复计数")

        share = "下次还想参加"
        private = "这条反馈只给负责人"
        self.peer.call(source + "/feedback", dict(request_id=request_id(), expected_version=0,
                                                rating=5, comment=share, share_with_delegates=True))
        self.second.call(source + "/feedback", dict(request_id=request_id(), expected_version=0,
                                                  rating=3, comment=private))
        self.single(FEEDBACK)
        self.actor.call(check_ins, status=403)
        self.actor.call(check_ins, check, status=403)
        self.actor.call(participation, status=403)
        self.actor.call(wrong + "/feedback", status=404)
        assert ids(self.actor.call(events + "?permission=" + FEEDBACK)["items"]) == {aid}
        feedback = self.actor.call(event + "/feedback")
        assert feedback == {"count": 2, "average_rating": 4, "comments": [share],
                            "ratings": {"1": 0, "2": 0, "3": 1, "4": 0, "5": 1}}
        owner = self.admin.call(participation)
        assert owner["summary"]["checked_in"] == owner["summary"]["feedback_count"] == 2
        assert {r["comment"] for r in owner["feedback"]} == {share, private}
        print("PASS 查看反馈仅含统计和同意分享的文字，原负责人仍可核对完整记录")
        self.admin.call(participation + "/settings", dict(request_id=request_id(), expected_version=owner["version"],
                                                         attendance_open=False, feedback_open=False), method="PUT")
        revoke = source + "/feedback/stop-sharing"
        request = dict(request_id=request_id(), expected_version=1)
        self.actor.call(revoke, request, status=403)
        assert self.peer.call(revoke, request)["share_with_delegates"] is False
        assert self.peer.call(revoke, request)["version"] == 2
        self.peer.call(revoke, dict(request_id=request_id(), expected_version=1), status=409)
        assert self.actor.call(event + "/feedback") == {**feedback, "comments": []}
        assert self.peer.call(participation + "/me")["feedback"]["comment"] == share
        print("PASS 关闭反馈后本人仍可撤回分享，保留原评价和汇总统计")

    def scopes_and_revocation(self):
        self.single(CLASSES)
        assert self.actor.call(self.root + "/classes")[0]["member_count"] == 3
        self.actor.call(self.path + "/members", status=403)
        self.actor.call(self.path + "/analytics", status=403)
        stats = self.single(STATS)
        own = self.class_path(self.own)
        self.actor.call(own + "/analytics", status=403)
        self.actor.call(self.path + "/analytics?days=1", status=400)
        for days in [7, 30, 90]:
            delegated = self.actor.call(self.path + f"/analytics?days={days}")
            overview = self.admin.call(f"/analytics/overview?days={days}&class_id={self.other}")
            assert ids(delegated["classes"]) == {self.other} and ids(overview["classes"]) == self.school
            assert delegated["summary"] == overview["summary"]
            assert delegated["summary"]["members"] == 3 and delegated["summary"]["activities"] == 1
        print("PASS 统计仅含指定班级，三个周期均与管理者对应班级数据一致")

        first = self.role("一班通知", [NOTICE])
        self.grant(stats, first, self.assign)
        self.menu({NOTICE, STATS, ASSIGN})
        for code in [STATS, ASSIGN]:
            self.check_scope(code, {self.other})
        self.check_scope(NOTICE, {self.own})
        self.actor.call(own + "/notices", self.notice)
        self.actor.call(self.path + "/notices", self.notice, status=403)
        self.actor.call(own + "/analytics", status=403)
        self.actor.call(own + "/todos", self.work, status=403)
        assert self.actor.call(self.path + "/todos/publish-options")["can_notify"] is False
        self.actor.call(self.path + "/todos", {**self.work, "notify_class": True}, status=403)
        self.grant(first, self.notice_role)
        original_version = self.menu({NOTICE})
        self.check_scope(NOTICE, self.school)
        self.actor.call(self.path + "/analytics", status=403)
        print("PASS 多角色叠加时同项权限合并范围，不同项各自受限")

        roles = self.root + "/roles"
        update = dict(id=first, name="调整后的权限", data_scope="CUSTOM",
                      class_ids=[self.own], permissions=[STATS], enabled=True)

        # 不依赖客户端先取得新菜单。直接用原来的两个会话访问业务接口。
        self.admin.call(roles, {**update, "class_ids": [self.foreign]}, status=403)
        self.check_scope(NOTICE, self.school)
        assert self.menu({NOTICE}) == original_version
        self.admin.call(roles, update)
        for device in self.devices:
            device.call(own + "/notices", self.notice, status=403)
            assert device.call(own + "/analytics")["summary"]["members"] == 1
        edited_version = self.menu({STATS, NOTICE})
        assert edited_version > original_version
        self.check_scope(STATS, {self.own})
        self.check_scope(NOTICE, {self.other})
        print("PASS 修改角色后原会话直接执行新操作，旧操作被拒绝，越权编辑回滚")

        # 角色名、权限码、范围类型完全不变，只更换所选班级。
        update["class_ids"] = [self.other]
        self.admin.call(roles, update)
        for device in self.devices:
            device.call(own + "/analytics", status=403)
            assert device.call(self.path + "/analytics")["summary"]["members"] == 3
        assert self.menu({STATS, NOTICE}) > edited_version
        self.check_scope(STATS, {self.other})
        print("PASS 仅换班级时两个原会话立即失去一班权限并获得二班权限")

        self.admin.call(roles, {**update, "enabled": False})
        for device in self.devices:
            device.call(self.path + "/analytics", status=403)
        self.menu({NOTICE})
        self.admin.call(self.root + "/grant", dict(account=self.peer.id, role_ids=[first]), status=400)
        self.admin.call(roles, update)
        for device in self.devices:
            device.call(self.path + "/analytics")
        self.menu({NOTICE, STATS})
        self.admin.call(roles + "/" + self.notice_role, method="DELETE")
        for device in self.devices:
            device.call(self.path + "/notices", self.notice, status=403)
            device.call(self.path + "/analytics")
        self.menu({STATS})
        self.admin.call(roles + "/" + first, method="DELETE")
        self.menu(set())
        print("PASS 停用、重新启用和删除角色即时同步，仅移除对应权限")

        self.grant(stats)
        for device in self.devices:
            device.call(self.path + "/analytics")
        self.grant()
        for device in self.devices:
            device.call(self.path + "/analytics", status=403)
            account = device.call("/auth/status")["account"]
            assert account["id"] == self.actor.id and account["role"] == "participant"
            device.call("/portal/dashboard")
        self.menu(set())
        self.deny_actions(self.path)
        assert self.admin.call(WORKSPACE)["role"] == "manager"
        print("PASS 撤销全部权限后两个原会话仍可正常使用参与者功能，未重新登录")


if __name__ == "__main__":
    if not __debug__:
        raise RuntimeError("请启用 Python 断言后运行")
    base = isolated_base()
    with requests.Session() as probe:
        probe.trust_env = False
        status = probe.get(base + "/auth/status", allow_redirects=False, timeout=10)
        assert status.status_code == 200 and status.json()["initialized"], "请先初始化独立测试数据库"
    checks = RoleChecks(base, second_session=True)
    checks.presets()
    checks.classroom()
    checks.events()
    checks.scopes_and_revocation()

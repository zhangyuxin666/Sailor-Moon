"""使用共享 PostgreSQL、Redis 和密钥的两个本地测试节点验证工作台，请勿对业务环境运行。"""
import base64
import json
import secrets
import sys
import requests
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import padding


def stream_events(response):
    """按空行读取完整 SSE 事件，忽略心跳。"""
    event = None
    data = []
    for line in response.iter_lines(chunk_size=1):
        if line.startswith(b"event:"):
            event = line[6:].strip()
        elif line.startswith(b"data:"):
            data.append(line[5:].strip())
        elif not line and data:
            if event:
                yield event, b"\n".join(data)
            event, data = None, []
    raise AssertionError("通知流提前关闭")


# 只在可丢弃的本机双节点环境运行。两个端口须使用同一数据库、Redis 和密钥。本脚本会创建真实测试数据。
def check(port1, port2):
    nodes = [f"http://127.0.0.1:{int(p)}" for p in (port1, port2)]
    # 两个 Session 分别保管管理者和参与者的 Cookie。切换端口时保留同一身份，模拟请求被分配到不同节点。
    admin, student = requests.Session(), requests.Session()
    admin.trust_env = student.trust_env = False
    root = "/auth/workspace"

    # 将请求方式、目标节点、预期状态码集中处理。部分写接口成功时没有响应体，不能强行解析 JSON。
    def call(client, path, body=None, expected=200, node=0, method=None):
        response = client.request(method or ("GET" if body is None else "POST"),
                                  nodes[node] + path, json=body, timeout=20)
        assert response.status_code == expected, (path, response.status_code, response.text[:180])
        return response.json() if response.content else None

    # 每次生成独立账号和随机密码，避免与上一次演示的成员或限流计数混淆。
    suffix = secrets.token_hex(5)
    pwd = secrets.token_urlsafe(16)
    user = dict(username="mgr" + suffix, display_name="Manager", password=pwd,
                accept_privacy=True, organization_name="QA", role="manager")
    # 空库走首次初始化，已有数据时普通注册一个新的组织管理者。
    if not call(admin, "/auth/status")["initialized"]:
        call(admin, "/auth/bootstrap", {k: v for k, v in user.items() if k != "role"})
    else:
        call(admin, "/auth/register", user)
    # 先检查 JWT 的三段式结构，再用同一 Cookie 访问另一节点，验证实际验签与共享会话。
    token = admin.cookies["activity_session"]
    assert token.count(".") == 2
    org = call(admin, root, node=1)["scopes"][0]["id"]
    base = root + "/" + org
    # 管理者建班并导入成员，由服务器生成账号、班级和组织成员关系。
    cid = call(admin, "/classes", {"name": "QA"})["id"]
    login = dict(username="stu" + suffix, password=pwd)
    member = call(admin, f"/classes/{cid}/members", {
        "members": [dict(**login, display_name="Student", student_no="001")]
    })["members"][0]["id"]
    # 未登录调用受保护接口应失败，随后尝试初始密码登录。
    call(student, root, expected=403)
    signed = call(student, "/auth/login", login)
    # 若组织要求修改临时密码，先走正式改密流程，再用新凭证获取会话。
    if signed["force_password_change"]:
        login["password"] = secrets.token_urlsafe(16)
        call(student, "/auth/change-password", dict(current_password=pwd, new_password=login["password"]))
        call(student, "/auth/login", login)
    original_session = student.cookies["activity_session"]

    def change_access(path, body=None, method=None):
        # 先在节点二建立连接，等服务端就绪后从节点一修改授权。每轮单独订阅，防止上次的消息干扰判断。
        with student.get(nodes[1] + "/notifications/stream", stream=True, timeout=(5, 10),
                         headers={"Accept": "text/event-stream"}) as response:
            assert response.status_code == 200, response.status_code
            events = stream_events(response)
            assert next(events)[0] == b"ready"
            call(admin, base + path, body, method=method)
            event, payload = next(events)
            assert event == b"workspace", event
            assert json.loads(payload) == {}, "推送只应提示更新，不传送权限详情"
        nav = call(student, root, node=1)
        assert student.cookies["activity_session"] == original_session
        return nav

    # 登录成功但没有附加角色时，工作台范围为空，直接请求活动数据也应被拒绝。
    assert not call(student, root)["scopes"]
    call(student, base + "/activities", expected=403)
    # 用旧权限名创建角色，验证服务端能将它转换成新的冒号权限码。
    call(admin, base + "/roles", dict(name="Reader", permissions=["activity.read"]))
    role = call(admin, base + "/roles")["roles"][0]["id"]
    nav = change_access("/grant", dict(account=member, role=role))
    assert nav["scopes"][0]["permissions"] == ["school:activity:list"]
    # 正向验证活动读取，反向验证不能管理角色、跨组织查询或越权新增字典。
    call(student, base + "/activities", node=1)
    call(student, base + "/roles", expected=403)
    call(student, root + "/foreign/activities", expected=403)
    entry = dict(code="queued", label="Waiting", enabled=True)
    call(student, base + "/dictionary", entry, 403)
    # 节点一写入字典，节点二读取行版本，再回到节点一核对同一条记录。
    call(admin, base + "/dictionary", entry)
    first = call(admin, base + "/dictionary", node=1)[0]
    assert first == dict(entry, version=first["version"])
    assert call(admin, base + "/dictionary") == [first]
    entry["label"] = "Pending"
    # 用首次读取的版本完成合法更新，跨节点验证名称和版本同时变化。
    update = dict(entry, version=first["version"])
    call(admin, base + "/dictionary", update, method="PUT")
    latest = call(admin, base + "/dictionary", node=1)[0]
    assert latest == dict(entry, version=latest["version"])
    assert latest["version"] != first["version"]
    # 重新提交旧版本的修改与删除都必须返回 409，且最新记录不能被破坏。
    call(admin, base + "/dictionary", update, 409, node=1, method="PUT")
    call(admin, base + "/dictionary/queued?version=" + first["version"], expected=409, method="DELETE")
    assert call(admin, base + "/dictionary") == [latest]
    # 创建第二个班级，检查系统专有权限和外部班级都不能被写入角色。
    other = call(admin, "/classes", {"name": "Other"})["id"]
    call(admin, base + "/roles", dict(name="Invalid", permissions=["system:role:add"]), 400)
    call(admin, base + "/roles", dict(name="Invalid", permissions=["school:class:list"],
                                      data_scope="CUSTOM", class_ids=["foreign"]), 403)
    # 创建包含指定班级概览和新增字典项的第二角色，查看权限由服务端自动补齐。
    role2 = dict(name="Assistant", role_key="helper", data_scope="CUSTOM", class_ids=[other],
                 permissions=["school:class:list", "system:dict:add"])
    call(admin, base + "/roles", role2)
    roles = call(admin, base + "/roles")["roles"]
    assert len(roles) == 2
    role2["id"] = next(r["id"] for r in roles if r["role_key"] == "helper")
    # 一次授予两个角色，验证页签并集和班级范围分别计算。
    scope = change_access("/grant", dict(account=member, role_ids=[role, role2["id"]]))["scopes"][0]
    assert len(scope["role_keys"]) == 2
    assert [p["id"] for p in scope["pages"]] == ["classes", "activities", "dictionary"]
    # 可进入字典页，但按钮权限仍独立判断。
    assert "system:dict:edit" not in scope["permissions"]
    assert "system:dict:list" in scope["permissions"]
    assert [item["id"] for item in call(student, base + "/classes")] == [other]
    # 仅变更管理范围时菜单可能完全相同，客户端仍需收到更新，原会话只能看到新班级。
    role2["class_ids"] = [cid]
    changed = change_access("/roles", role2)["scopes"][0]
    assert changed["permissions"] == scope["permissions"]
    assert changed["workspace_version"] > scope["workspace_version"]
    assert [item["id"] for item in call(student, base + "/classes", node=1)] == [cid]
    # 仅有新增权限时，重复状态码触发 409。修改和删除必须在权限检查处返回 403。
    call(student, base + "/dictionary", entry, 409)
    call(student, base + "/dictionary", entry, 403, method="PUT")
    call(student, base + "/dictionary/queued", expected=403, method="DELETE")
    call(student, base + "/dictionary", dict(entry, code="done"))
    # 停用第二个角色，班级、字典权限立即消失，原会话保留第一个角色的活动权限。
    nav = change_access("/roles", dict(role2, enabled=False))
    assert nav["scopes"][0]["permissions"] == ["school:activity:list"]
    call(student, base + "/classes", expected=403)
    call(student, base + "/dictionary", expected=403, node=1)
    call(student, base + "/activities", node=1)
    # 删除最后一个有效角色后，参与者仍能访问个人首页。
    nav = change_access("/roles/" + role, method="DELETE")
    assert not nav["scopes"] and not any(item["to"] == "/workspace" for item in nav["menus"])
    call(student, base + "/activities", expected=403, node=1)
    call(student, "/portal/dashboard", node=1)
    # 只有字典查询权限也应有工作台入口，且不会额外开放班级和活动。
    nav = change_access("/roles", dict(role2, enabled=True, permissions=["system:dict:list"]))
    assert any(item["to"] == "/workspace" for item in nav["menus"])
    assert [p["id"] for p in nav["scopes"][0]["pages"]] == ["dictionary"]
    call(student, base + "/dictionary")
    call(student, base + "/dictionary", entry, 403)
    call(student, base + "/activities", expected=403)
    assert not change_access("/grant", dict(account=member, role_ids=[]))["scopes"]
    call(student, base + "/dictionary", expected=403, node=1)
    assert call(student, "/auth/status")["account"]["id"] == member
    print("PASS 两节点实时同步分配、换班、停用、删除、恢复和撤销，原会话保持登录")
    # 读取本人表单的公钥、标签和版本，下面用 Python 模拟浏览器的加密步骤。
    contact = root + "/contact"
    form = call(admin, contact)
    pub = serialization.load_der_public_key(base64.b64decode(form["key"]))

    # 参数必须与浏览器及 Java 一致。OAEP 和 MGF1 都使用 SHA-256，标签采用当前表单返回的字节。
    def encrypted(value):
        raw = pub.encrypt(value, padding.OAEP(mgf=padding.MGF1(hashes.SHA256()), algorithm=hashes.SHA256(),
                                             label=form["label"].encode()))
        return dict(encrypted=base64.b64encode(raw).decode(), version=form["version"])

    # 分别测试损坏密文和有效加密但格式非法的号码，二者在不同阶段被拒绝。
    call(admin, contact, dict(encrypted="A" * 512, version=form["version"]), 400)
    call(admin, contact, encrypted(b"123"), 400)
    # 把相同密文交给其他账号应失败，原账号在另一节点应能成功解密并保存。
    payload = encrypted(b"13800001234")
    call(student, contact, payload, 400)
    call(admin, contact, payload, node=1)
    # 同一请求重放时版本已过期。只改版本号也无法通过绑定了旧版本的 OAEP 标签校验。
    call(admin, contact, payload, 409)
    form = call(admin, contact)
    assert form["masked"] == "138****1234"
    call(admin, contact, dict(payload, version=form["version"]), 400)
    # 重新加密后可以更新。本人只能看到脱敏号码，其他账号看不到该记录。
    call(admin, contact, encrypted(b"13900005678"))
    assert call(admin, contact, node=1)["masked"] == "139****5678"
    assert not call(student, contact)["masked"]
    # 管理者重置成员密码，检查另一节点立即拒绝该成员原有凭证。
    call(admin, "/accounts/" + member + "/reset-password", {"new_password": secrets.token_urlsafe(16)})
    call(student, root, expected=403, node=1)
    # 使用最新版本删除字典，检查另一节点的查询结果中已经没有该状态码。
    call(admin, base + "/dictionary/queued?version=" + latest["version"], method="DELETE")
    assert all(row["code"] != "queued" for row in call(admin, base + "/dictionary", node=1))
    # 读取业务审计，检查成功修改和版本冲突都留下了对应的结果。
    audit = call(admin, "/audit-logs?limit=50")["logs"]
    assert {json.loads(log["detail_json"])["result"] for log in audit
            if log["action"] == "workspace.dictionary.edit"} == {"success","failure"}
    # 六次尝试在两节点之间交替。前五次密码登录失败返回 401，第六次被共享计数拦截为 429。
    for i in range(6):
        call(student, "/auth/login", dict(username="missing" + suffix, password=pwd),
             401 if i < 5 else 429, node=i % 2)
    # 主动退出后将旧 Cookie 放回测试会话，验证服务端已撤销凭证，单靠恢复客户端值无法重新登录。
    call(admin, "/auth/logout", {})
    admin.cookies.set("activity_session", token)
    call(admin, root, expected=403, node=1)
    print("PASS: JWT, menus, scoped grants, revocation, dictionary conflicts, contact replay, reset, audit, Redis, logout")


# 两个命令行参数依次为本机两个 API 节点的 HTTP 端口。
if __name__ == "__main__":
    check(*sys.argv[1:])

"""Run only on disposable local nodes sharing PostgreSQL, Redis, DATA_KEY and JWT_SECRET."""
import base64
import secrets
import sys
import requests
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import padding


def check(port1, port2):
    nodes = [f"http://127.0.0.1:{int(p)}" for p in (port1, port2)]
    admin, student = requests.Session(), requests.Session()
    root = "/auth/workspace"

    def call(client, path, body=None, expected=200, node=0, method=None):
        response = client.request(method or ("GET" if body is None else "POST"),
                                  nodes[node] + path, json=body, timeout=20)
        assert response.status_code == expected, (path, response.status_code, response.text[:180])
        return response.json() if response.content else None

    suffix = secrets.token_hex(5)
    pwd = secrets.token_urlsafe(16)
    user = dict(username="mgr" + suffix, display_name="Manager", password=pwd,
                accept_privacy=True, organization_name="QA", role="manager")
    if not call(admin, "/auth/status")["initialized"]:
        call(admin, "/auth/bootstrap", {k: v for k, v in user.items() if k != "role"})
    else:
        call(admin, "/auth/register", user)
    token = admin.cookies["activity_session"]
    assert token.count(".") == 2
    org = call(admin, root, node=1)["scopes"][0]["id"]
    base = root + "/" + org
    cid = call(admin, "/classes", {"name": "QA"})["id"]
    login = dict(username="stu" + suffix, password=pwd)
    member = call(admin, f"/classes/{cid}/members", {
        "members": [dict(**login, display_name="Student", student_no="001")]
    })["members"][0]["id"]
    call(student, root, expected=403)
    signed = call(student, "/auth/login", login)
    if signed["force_password_change"]:
        login["password"] = secrets.token_urlsafe(16)
        call(student, "/auth/change-password", dict(current_password=pwd, new_password=login["password"]))
        call(student, "/auth/login", login)
    assert not call(student, root)["scopes"]
    call(student, base + "/activities", expected=403)
    call(admin, base + "/roles", dict(name="Reader", permissions=["activity.read"]))
    role = call(admin, base + "/roles")["roles"][0]["id"]
    call(admin, base + "/grant", dict(account=member, role=role))
    call(student, root, expected=403, node=1)
    call(student, "/auth/login", login)
    assert call(student, root)["scopes"][0]["permissions"] == ["activity.read"]
    call(student, base + "/activities", node=1)
    call(student, base + "/roles", expected=403)
    call(student, root + "/foreign/activities", expected=403)
    entry = dict(code="queued", label="Waiting", enabled=True)
    call(student, base + "/dictionary", entry, 403)
    call(admin, base + "/dictionary", entry)
    assert call(admin, base + "/dictionary", node=1) == [entry]
    entry["label"] = "Pending"
    call(admin, base + "/dictionary", entry)
    assert call(admin, base + "/dictionary", node=1) == [entry]
    call(admin, base + "/roles/" + role, method="DELETE")
    call(student, root, expected=403, node=1)
    call(student, "/auth/login", login)
    assert not call(student, root)["scopes"]
    contact = root + "/contact"
    pub = serialization.load_der_public_key(base64.b64decode(call(admin, contact)["key"]))

    def encrypted(value):
        raw = pub.encrypt(value, padding.OAEP(mgf=padding.MGF1(hashes.SHA256()), algorithm=hashes.SHA256(), label=None))
        return dict(encrypted=base64.b64encode(raw).decode())

    call(admin, contact, dict(encrypted="A" * 512), 400)
    call(admin, contact, encrypted(b"123"), 400)
    call(admin, contact, encrypted(b"13800001234"), node=1)
    assert call(admin, contact)["masked"] == "138****1234"
    assert not call(student, contact)["masked"]
    for i in range(6):
        call(student, "/auth/login", dict(username="missing" + suffix, password=pwd),
             401 if i < 5 else 429, node=i % 2)
    call(admin, "/auth/logout", {})
    admin.cookies.set("activity_session", token)
    call(admin, root, expected=403, node=1)
    print("PASS: JWT, menus, scoped grants, revocation, dictionary, contact, Redis throttling, logout")


if __name__ == "__main__":
    check(*sys.argv[1:])

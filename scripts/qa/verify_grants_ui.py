"""用管理者和同一参与者的两台在线设备验收权限变更，运行环境限独立测试数据库。"""

from pathlib import Path
from tempfile import gettempdir
from time import monotonic
from playwright.sync_api import sync_playwright, expect
from verify_workspace_grants import (
    RoleChecks, isolated_base, PAGES, SCHOOL, ACTIVITIES, ATTENDANCE,
    CLASSES, STATS, MEMBERS, NOTICE, DICTIONARY,
)


def login(browser, base, credentials, width, errors, signals=None):
    # 每台设备有各自的 Cookie 和事件连接，不共享本地存储。
    context = browser.new_context(viewport=dict(width=width, height=850))
    page = context.new_page()
    if signals is not None:
        # 只记录原生 EventSource 事件名，确认页面确实通过推送更新。
        network = context.new_cdp_session(page)
        network.send("Network.enable")
        events = []
        network.on("Network.eventSourceMessageReceived", lambda event: events.append(event["eventName"]))
        signals[page] = events
    page.set_default_timeout(12000)
    page.on("pageerror", lambda error: errors.append(("页面错误", str(error))))
    page.goto(base + "/login")
    page.locator("[autocomplete=username]").fill(credentials["username"])
    page.locator("[autocomplete=current-password]").fill(credentials["password"])
    page.locator("form button[type=submit]").click()
    page.wait_for_url("**/portal")
    page.locator(".ws-nav a[href='/portal']").wait_for()
    return page


def identity(page):
    cookie = next(c for c in page.context.cookies() if c["name"] == "activity_session")
    return cookie["value"], page.evaluate("performance.timeOrigin")


def workspace_link(page):
    return page.locator(".ws-nav a[href='/workspace']")


def open_workspace(page):
    workspace_link(page).click()
    page.locator(".desk-head").wait_for()


def save(manager, label, path):
    with manager.expect_response(lambda r: r.request.method == "POST" and r.url.endswith(path)) as response:
        manager.get_by_role("button", name=label, exact=True).click()
    assert response.value.ok, response.value.status


def edit_teacher(manager):
    manager.locator(".rbac-row").filter(has_text="班主任").get_by_role("button", name="编辑").click()
    manager.get_by_role("checkbox", name="启用角色").wait_for()


def in_portal(page, base):
    expect(page).to_have_url(base + "/portal")
    expect(workspace_link(page)).to_have_count(0)
    expect(page.locator(".desk-head")).to_have_count(0)
    expect(page.locator(".ws-nav a[href='/my-tasks']")).to_be_visible()


def template_screens(desktop):
    select = desktop.locator(".desk-action-select select")
    expect(select.locator("option")).to_have_count(len(SCHOOL))
    failures = []

    def check_response(response):
        if response.status >= 400:
            failures.append((response.url, response.status))

    desktop.on("response", check_response)
    for key in sorted(SCHOOL):
        tab = PAGES[key]
        select.select_option(tab)
        desktop.wait_for_url("**tab=" + tab)
        if tab == "statistics":
            desktop.locator(".analytics-metrics").wait_for()
        else:
            desktop.locator(".rbac .ws-panel").first.wait_for()
        expect(desktop.locator(".rbac [role=alert]")).to_have_count(0)
        if tab in ("classes", "activities"):
            expect(desktop.locator(".desk-filter select option")).to_have_count(2)
            expect(desktop.locator(".desk-filter select option").get_by_text("二班", exact=True)).to_have_count(1)
        else:
            expect(desktop.locator(".desk-filter")).to_contain_text("二班")
        check_layout(desktop, tab, 1366, 390, 320)
        print("PASS 班主任", tab)
    desktop.remove_listener("response", check_response)
    assert not failures, failures


def check_layout(page, name, *widths):
    original_size = page.viewport_size
    for width in widths:
        page.set_viewport_size(dict(width=width, height=850))
        page.wait_for_timeout(180)
        page.evaluate("window.scrollTo(0, 0)")
        page.screenshot(path=Path(gettempdir()) / f"grants-{name}-{width}.jpg", full_page=True, quality=84)
        assert page.evaluate("document.documentElement.scrollWidth <= innerWidth"), (name, width)
    page.set_viewport_size(original_size)


def verify():
    base = isolated_base()
    checks = RoleChecks(base)
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(channel="chrome")
        expect.set_options(timeout=8000)
        errors = []
        manager = login(browser, base, checks.admin.credentials, 1366, errors)
        signals = {}
        desktop = login(browser, base, checks.actor.credentials, 1366, errors, signals)
        phone = login(browser, base, checks.actor.credentials, 390, errors, signals)
        devices = (desktop, phone)
        original = [identity(page) for page in devices]
        assert original[0][0] != original[1][0], "两个设备必须使用独立的登录会话"

        def synchronized(label, check, *, push=False):
            # 在断言两端新状态前不触发聚焦、导航或额外业务请求。
            start = monotonic()
            for page in devices:
                check(page)
                expect(page.locator("dialog[open] input[type=password]")).to_have_count(0)
                if push:
                    assert "workspace" in signals[page], ("未收到权限推送", label, page.viewport_size, signals[page])
                signals[page].clear()
            elapsed = monotonic() - start
            assert elapsed < 8, (label, elapsed)
            assert [identity(p) for p in devices] == original, "同步过程中发生整页刷新或替换了登录会话"
            print(f"PASS {label}，两端均已同步，等待 {elapsed:.2f} 秒")

        for page in devices:
            in_portal(page, base)
        open_workspace(manager)
        manager.get_by_role("button", name="管理角色").click()
        for name, count in [("班委", 3), ("教务员", 5), ("活动状态管理员", 3), ("班主任", 11)]:
            manager.get_by_role("button", name=name, exact=True).click()
            expect(manager.locator(".role-grid input:checked")).to_have_count(count)
        save_role = manager.get_by_role("button", name="保存角色")
        expect(save_role).to_be_disabled()
        manager.locator(".class-picks").get_by_text("二班", exact=True).click()
        expect(save_role).to_be_enabled()
        check_layout(manager, "role", 1366, 390, 320)
        save(manager, "保存角色", "/roles")
        manager.locator(".grant-link").click()
        manager.get_by_role("button", name="受权成员", exact=False).click()
        manager.get_by_text("班主任 · 二班").click()
        expect(manager.locator(".role-preview > div")).to_have_count(11)
        expect(manager.locator(".role-preview > div > span").get_by_text("二班", exact=True)).to_have_count(11)
        check_layout(manager, "grant", 1366, 390, 320)
        save(manager, "保存权限", "/grant")
        synchronized("首次分配后首页自动出现班级管理", lambda p: expect(workspace_link(p)).to_be_visible(), push=True)
        for page in devices:
            open_workspace(page)
            expect(page.locator(".desk-role")).to_contain_text("班主任")
        template_screens(desktop)
        for page in devices:
            page.locator(".desk-action-select select").select_option("roster")
            expect(page.locator(".desk-filter")).to_contain_text("二班")
            expect(page.locator(".desk-activity")).to_have_count(2)
            expect(page.locator(".desk-activity strong").filter(has_text="提交作业的同学")).to_be_visible()

        manager.get_by_role("button", name="管理角色").click()
        edit_teacher(manager)
        manager.locator(".class-picks").get_by_text("二班", exact=True).click()
        manager.locator(".class-picks").get_by_text("一班", exact=True).click()
        save(manager, "保存角色", "/roles")

        def changed_class(page):
            expect(page.locator(".desk-filter")).to_contain_text("一班")
            expect(page.locator(".desk-activity strong")).to_have_text(["受权成员"])
            expect(page.locator(".rbac")).not_to_contain_text("提交作业的同学")
            expect(page.locator(".rbac")).not_to_contain_text("提交反馈的同学")

        synchronized("仅更换指定班级，当前名单切换到新班级且旧数据消失", changed_class, push=True)
        edit_teacher(manager)
        manager.locator(".role-grid").get_by_role("checkbox", name="管理班级成员").uncheck()
        save(manager, "保存角色", "/roles")

        def fewer_permissions(page):
            select = page.locator(".desk-action-select select")
            expect(select.locator("option")).to_have_count(len(SCHOOL) - 1)
            expect(select.locator("option[value=roster]")).to_have_count(0)
            expect(page.locator(".rbac")).not_to_contain_text("受权成员")
            expect(page.locator(".desk-class")).to_have_count(1)

        synchronized("收回成员管理后旧名单消失，自动切至有权查看的班级概览", fewer_permissions, push=True)
        edit_teacher(manager)
        manager.get_by_role("checkbox", name="启用角色").uncheck()
        save(manager, "保存角色", "/roles")
        synchronized("停用最后一项角色自动回到首页", lambda p: in_portal(p, base))

        edit_teacher(manager)
        manager.get_by_role("checkbox", name="启用角色").check()
        save(manager, "保存角色", "/roles")
        synchronized("重新启用后入口自动恢复", lambda p: expect(workspace_link(p)).to_be_visible())
        for page in devices:
            open_workspace(page)
            fewer_permissions(page)

        manager.locator(".grant-link").click()
        manager.get_by_role("button", name="受权成员", exact=False).click()
        manager.get_by_role("checkbox", name="班主任 · 一班").uncheck()
        save(manager, "保存权限", "/grant")
        synchronized("撤销最后一个角色自动退出工作台且保持登录", lambda p: in_portal(p, base), push=True)

        roles = [
            ("班委", [ACTIVITIES, ATTENDANCE, NOTICE], "MEMBER", 3),
            ("教务员", [ACTIVITIES, CLASSES, STATS, MEMBERS, NOTICE], "ALL", 5),
            ("活动状态管理员", DICTIONARY, "MEMBER", 1),
        ]
        role_ids = {}
        for name, codes, scope, tabs in roles:
            role_ids[name] = checks.role(name, codes, scope=scope)
            checks.grant(role_ids[name])
            if name == "班委":
                synchronized("重新分配角色", lambda p: expect(workspace_link(p)).to_be_visible())
                for page in devices:
                    open_workspace(page)
            synchronized("切换为" + name, lambda p: expect(p.locator(".desk-role")).to_contain_text(name))
            for page in devices:
                expect(page.locator(".desk-head nav button")).to_have_count(tabs)
                expect(page.get_by_role("button", name="管理角色")).to_have_count(0)
                if name == "活动状态管理员":
                    page.get_by_role("button", name="新增状态").click()
                    expect(page.get_by_role("button", name="删除")).to_have_count(0)
                else:
                    page.get_by_role("button", name="班级通知").click()
                    if scope == "MEMBER":
                        expect(page.locator(".desk-filter")).to_contain_text("一班")
                    else:
                        select = page.locator(".desk-filter select")
                        expect(select.locator("option")).to_have_count(3)
                        expect(page.locator("[name=title]")).to_have_count(0)
                        select.select_option(label="二班")
                    expect(page.locator("[name=title]")).to_be_visible()
            check_layout(desktop, name, 1366, 390, 320)
            if name == "班委":
                drafts = ("电脑未发送的通知", "手机未发送的通知")
                for page, draft in zip(devices, drafts):
                    page.locator("[name=title]").fill(draft)
                checks.grant(role_ids[name])
                checks.admin.call(checks.root + "/grant", dict(account=checks.peer.id, role_ids=[role_ids[name]]))
                peer_scope = checks.peer.call("/auth/workspace")["scopes"][0]
                assert peer_scope["role"] == name
                # 留出推送处理时间，再检查两端未发送的不同草稿。
                desktop.wait_for_timeout(2500)
                for page, draft in zip(devices, drafts):
                    expect(page.locator("[name=title]")).to_have_value(draft)
                    assert "workspace" not in signals[page], "其他成员的授权不应向当前账号推送"
                print("PASS 重复授权和修改另一成员权限不会覆盖两端的工作台草稿")

        checks.grant(role_ids["班委"], role_ids["活动状态管理员"])
        synchronized("叠加两个角色", lambda p: expect(p.locator(".desk-head nav button")).to_have_count(4))
        for page in devices:
            expect(page.locator(".desk-role")).to_contain_text("班委")
            expect(page.locator(".desk-role")).to_contain_text("活动状态管理员")
        checks.admin.call(checks.root + "/roles/" + role_ids["活动状态管理员"], method="DELETE")
        synchronized("删除一个角色后保留其他角色入口", lambda p: expect(p.locator(".desk-head nav button")).to_have_count(3))
        for page in devices:
            expect(page.locator(".rbac")).not_to_contain_text("活动状态")
            expect(page.locator(".desk-role")).to_contain_text("班委")

        phone.context.set_offline(True)
        phone.wait_for_function("!navigator.onLine")
        try:
            checks.admin.call(checks.root + "/roles/" + role_ids["班委"], method="DELETE")
            in_portal(desktop, base)
        finally:
            phone.context.set_offline(False)
        synchronized("删除最后一个角色，手机恢复网络后自动同步", lambda p: in_portal(p, base))
        assert not checks.peer.call("/auth/workspace")["scopes"]
        for page in devices:
            response = page.request.get(base + "/auth/status")
            assert response.ok and response.json()["account"]["id"] == checks.actor.id
            assert page.request.get(base + "/portal/dashboard").ok
        assert not errors, errors
        browser.close()


if __name__ == "__main__":
    if not __debug__:
        raise RuntimeError("请启用 Python 断言后运行")
    verify()

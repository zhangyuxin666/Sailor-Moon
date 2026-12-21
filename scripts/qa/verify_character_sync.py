"""在已初始化的 compose.test.yml 单节点环境验收角色档案和双端造型同步。"""

import secrets

from playwright.sync_api import expect, sync_playwright

from verify_role_flows import isolated_base, register, saved_appearance


def login(page, username, password):
    page.locator("[autocomplete=username]").fill(username)
    page.locator("[autocomplete=current-password]").fill(password)
    page.locator("form button[type=submit]").click()
    page.locator(".journal-head").wait_for()


def logout(page):
    page.get_by_role("button", name="退出", exact=True).click()
    page.locator("[autocomplete=current-password]").wait_for()


def open_profile(page, name, role):
    page.locator("nav.ws-nav").get_by_text("设置", exact=True).click()
    page.locator(".settings-row").get_by_text("角色档案", exact=True).click()
    expect(page.locator(".valley-preview-name")).to_contain_text(name)
    expect(page.locator(".valley-preview-name small")).to_have_text(role)


def check_look(page, index, timeout=5000):
    # 预览、选中的造型和账号头像应一致。窄屏时侧栏头像可能通过 CSS 隐藏。
    expect(page.locator(".valley-farmer-stage canvas")).to_have_attribute(
        "data-appearance", str(index), timeout=timeout
    )
    expect(page.locator(".wardrobe-item-grid button").nth(index)).to_have_attribute(
        "aria-pressed", "true"
    )
    expect(page.locator(".ws-avatar canvas")).to_have_attribute("data-appearance", str(index))
    assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")


def rendered_look(page):
    # 角色立绘异步绘制。比较实际像素，避免按钮已选中但两端都显示空白。
    return page.wait_for_function("""() => {
        const canvas = document.querySelector('.valley-farmer-stage canvas');
        if (!canvas) return false;
        const pixels = canvas.getContext('2d').getImageData(0, 0, canvas.width, canvas.height);
        return pixels.data.some(value => value !== 0) && canvas.toDataURL();
    }""").json_value()


def save(page, choice, index):
    page.get_by_role("button", name=choice, exact=True).click()
    with page.expect_response(
        lambda r: r.request.method == "PUT" and r.url.endswith("/account/appearance")
    ) as result:
        page.get_by_role("button", name="保存造型", exact=True).click()
    assert result.value.ok, result.value.status
    check_look(page, index)


def refocus(page):
    page.bring_to_front()
    # 无界面的 Chrome 可能同时把两个上下文都视为前台。
    page.evaluate("window.dispatchEvent(new Event('focus'))")


def legacy_preference(page, user):
    page.evaluate(
        "u => localStorage.setItem('valley-character:' + u, JSON.stringify({hair: 6}))", user
    )


def verify_legacy_import(base, desktop, phone, username, password):
    # 老版注册请求没有造型字段。第一次在保留旧造型的设备上登录后应自动迁移。
    logout(phone)
    response = phone.request.post(
        base + "/auth/register",
        headers={"Origin": base},
        data={
            "username": username, "password": password, "display_name": "张同学",
            "role": "participant", "accept_privacy": True,
        },
    )
    assert response.ok, response.status
    assert response.json()["appearance_version"] == 0
    legacy_preference(phone, username)
    phone.goto(base + "/settings?section=avatar")
    check_look(phone, 6)
    assert saved_appearance(phone, base, username, 6)["appearance_version"] == 1
    logout(desktop)
    login(desktop, username, password)
    open_profile(desktop, "张同学", "参与者")
    check_look(desktop, 6)
    print("PASS legacy local look imported once and visible on another device")


def run(base, desktop, phone):
    uid = secrets.token_hex(4)
    user = "profile_" + uid
    password = secrets.token_urlsafe(15) + "Ab8"
    desktop.goto(base + "/login")
    initial = register(desktop, base, user, password, "林老师", "山谷学校" + uid)
    open_profile(desktop, "林老师", "管理者")
    check_look(desktop, 8)

    phone.goto(base + "/login")
    login(phone, user, password)
    open_profile(phone, "林老师", "管理者")
    check_look(phone, 8)
    first_image = rendered_look(desktop)
    assert first_image == rendered_look(phone)
    print("PASS registration and fresh mobile login")

    save(desktop, "选择红发礼服", 4)
    refocus(phone)
    check_look(phone, 4)
    latest = saved_appearance(phone, base, user, 4)
    assert latest["appearance_version"] > initial["appearance_version"]
    # 模拟另一台设备从旧档案发出的延迟保存。过期版本不得覆盖新造型。
    stale = phone.request.put(
        base + "/account/appearance",
        headers={"Origin": base},
        data={
            "account_id": initial["id"],
            "appearance_version": initial["appearance_version"],
            "appearance_index": 6,
        },
    )
    assert stale.status == 409, stale.status
    saved_appearance(desktop, base, user, 4)
    print("PASS desktop to mobile on focus, stale save rejected")

    save(phone, "选择紫发冒险", 1)
    # 不手动触发聚焦或刷新，让另一端在前台自行同步。
    check_look(desktop, 1, timeout=25000)
    desktop.reload()
    check_look(desktop, 1)
    updated_image = rendered_look(desktop)
    assert updated_image != first_image
    assert updated_image == rendered_look(phone)
    saved_appearance(desktop, base, user, 1)
    print("PASS mobile to desktop and reload")

    phone.get_by_role("button", name="选择银灰毛衣").click()
    save(desktop, "恢复默认", 0)
    refocus(phone)
    latest_button = phone.get_by_role("button", name="使用最新造型")
    expect(latest_button).to_be_visible()
    expect(phone.locator(".valley-farmer-stage canvas")).to_have_attribute("data-appearance", "6")
    latest_button.click()
    check_look(phone, 0)
    saved_appearance(phone, base, user, 0)
    print("PASS unsaved preview protected and default look synchronized")

    logout(phone)
    phone.goto(base + "/login?role=participant")
    other = "student_" + uid
    register(phone, base, other, password, "王同学")
    open_profile(phone, "王同学", "参与者")
    save(phone, "选择丁香蔷薇", 5)
    saved_appearance(phone, base, other, 5)
    saved_appearance(desktop, base, user, 0)
    logout(phone)
    legacy_preference(phone, user)
    login(phone, user, password)
    open_profile(phone, "林老师", "管理者")
    check_look(phone, 0)
    saved_appearance(phone, base, user, 0)
    print("PASS account switch, stale local preference ignored")
    verify_legacy_import(base, desktop, phone, "legacy_" + uid, password)


if __name__ == "__main__":
    base = isolated_base()
    errors = []
    with sync_playwright() as play:
        browser = play.chromium.launch(channel="chrome")
        try:
            desktop = browser.new_context(viewport={"width": 1366, "height": 800}).new_page()
            phone = browser.new_context(
                viewport={"width": 390, "height": 844}, is_mobile=True, has_touch=True
            ).new_page()
            for page in (desktop, phone):
                page.on("pageerror", lambda error: errors.append(str(error)))
            run(base, desktop, phone)
            assert not errors, errors
            print("PASS character sync")
        finally:
            browser.close()

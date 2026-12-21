"""启动本地前端后执行。浏览器内模拟所有 API，不依赖真实账号、短信或邮箱服务。"""

from urllib.parse import urlsplit

from playwright.sync_api import expect, sync_playwright


def verify(browser, provider, width):
    page = browser.new_page(viewport={"width": width, "height": 768}, reduced_motion="reduce")
    page.set_default_timeout(6000)
    phone = provider == "phone"
    contact = "13800138000" if phone else "Valley@example.test"
    name = "手机号" if phone else "邮箱"
    method = "短信" if phone else "邮箱"
    methods = {"phone": False, "email": False, "wechat": False}
    account = None
    posts = []

    def intercept(route):
        nonlocal account
        request = route.request
        if request.resource_type not in ("fetch", "xhr"):
            return route.continue_()
        path = urlsplit(request.url).path
        if path == "/auth/status":
            return route.fulfill(json={"initialized": True, "account": account})
        if path == "/auth/login-methods":
            return route.fulfill(json=methods)
        if request.method == "POST":
            posts.append((path, request.post_data_json))
            if path.endswith("/code"):
                return route.fulfill(json={"challenge_id": ("a" if "reset" in path else "b") * 32})
            if path == "/auth/password-reset":
                return route.fulfill(status=204)
            if path.endswith("/login"):
                account = {"id": "demo", "username": "demo", "role": "participant",
                           "display_name": "测试成员", "force_password_change": int(phone)}
                return route.fulfill(json=account)
        return route.fulfill(status=503, json={"detail": "此测试仅模拟登录接口"})

    page.route("**/*", intercept)
    login = "http://127.0.0.1:5173/login#join=abcdef123456"
    code = page.locator("[autocomplete=one-time-code]")

    def button(label):
        return page.get_by_role("button", name=label, exact=True)

    def request_code(path):
        field = page.get_by_label("中国大陆手机号" if phone else "邮箱地址")
        send = button("获取" + method + "验证码")
        field.fill("123")
        expect(send).to_be_disabled()
        field.fill(contact)
        send.click()
        expect(code).to_be_focused()
        expect(page.locator(".verification-code-row button")).to_be_disabled()
        assert posts[-1] == (path, {provider: contact.lower()})
        assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")
        code.fill("012345")

    page.goto(login)
    button(name + "登录").click()
    expect(page.get_by_text(method + "验证码服务暂未启用")).to_be_visible()
    button("使用密码登录").click()
    button("注册 · 创建角色档案").click()
    expect(page.get_by_role("group", name="登录方式")).to_have_count(0)
    assert not posts

    methods[provider] = True
    page.reload()
    button("忘记密码？").click()
    expect(button(name + "找回")).to_have_attribute("aria-pressed", "true")
    request_code(f"/auth/password-reset/{provider}/code")
    page.get_by_label("新密码", exact=True).fill("valley-test-2026")
    confirm = page.get_by_label("确认新密码")
    confirm.fill("valley-test-2027")
    button("重置密码").click()
    expect(page.get_by_role("alert")).to_contain_text("不一致")
    assert len(posts) == 1
    confirm.fill("valley-test-2026")
    button("重置密码").click()
    expect(page.get_by_text("密码已更新，请使用新密码登录。")).to_be_visible()
    assert posts[-1] == ("/auth/password-reset", {
        "provider": provider, "challenge_id": "a" * 32, "code": "012345", "new_password": "valley-test-2026",
    })
    expect(page.locator("[autocomplete=current-password]")).to_have_value("")
    button(name + "登录").click()
    expect(code).to_be_disabled()
    request_code(f"/auth/{provider}/code")
    button("密码登录").click()
    button(name + "登录").click()
    expect(code).to_have_value("012345")
    button("登录").click()
    page.wait_for_url("**/settings" if phone else "**/portal#join=abcdef123456")
    assert posts[-1] == (f"/auth/{provider}/login", {"challenge_id": "b" * 32, "code": "012345"})
    page.close()
    print(f"PASS {provider} at {width}px")


if __name__ == "__main__":
    with sync_playwright() as playwright:
        chromium = playwright.chromium.launch(channel="chrome")
        verify(chromium, "phone", 320)
        verify(chromium, "email", 1366)
        chromium.close()

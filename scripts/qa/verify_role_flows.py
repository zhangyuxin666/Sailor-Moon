"""双角色浏览器验收。需安装 Playwright 和 Chrome，使用已初始化的 compose.test.yml 单节点环境。"""

from playwright.sync_api import sync_playwright, expect
from datetime import datetime, timedelta
import secrets, os, re, subprocess, json
from urllib.parse import urlsplit


# 限定 compose.test.yml 在本机发布的独立 API，避免写入使用中的业务库。
def isolated_base():
    port = int(os.getenv("E2E_PORT", "18401"))
    ids = subprocess.check_output(
        [
            "docker",
            "ps",
            "-q",
            "--filter",
            "label=io.sailor-moon.offline-test=true",
            "--filter",
            "label=com.docker.compose.service=api",
        ],
        text=True,
    ).split()
    for cid in ids:
        bindings = json.loads(
            subprocess.check_output(
                [
                    "docker",
                    "inspect",
                    "--format",
                    "{{json .NetworkSettings.Ports}}",
                    cid,
                ]
            )
        )
        if any(
            b["HostIp"] == "127.0.0.1" and b["HostPort"] == str(port)
            for b in bindings.get("8080/tcp") or []
        ):
            return f"http://127.0.0.1:{port}"
    raise RuntimeError("启动独立单节点测试环境并完成 e2e_offline.py 初始化后再运行")


def click(p, txt):
    p.get_by_text(txt, exact=True).first.click()


if __name__ == "__main__":
    base = isolated_base()
    uid = secrets.token_hex(4)
    pw = secrets.token_urlsafe(15) + "Ab8"
    date = (datetime.now() + timedelta(days=6)).strftime("%Y-%m-%dT15:00")
    room = "体验班" + uid
    title = "阅读记录" + uid
    act = "读书分享会" + uid

    def register(p, manager):
        click(p, "注册账号")
        p.locator("[autocomplete=name]").fill("周老师" if manager else "陈同学")
        if manager:
            p.get_by_label("组织名称").fill("阅读社" + uid)
        p.locator("[autocomplete=username]").fill(
            ("teacher" if manager else "reader") + uid
        )
        for e in p.locator("[autocomplete=new-password]").all():
            e.fill(pw)
        p.locator("input[type=checkbox]").check()
        p.locator("form button[type=submit]").click()
        p.locator(".journal-head").wait_for()

    def page(b, w):
        p = b.new_page(viewport=dict(width=w, height=850), timezone_id="Asia/Shanghai")
        p.set_default_timeout(30000)
        p.on("pageerror", lambda e: errors.append(str(e)))
        p.on(
            "response",
            lambda r: (
                print("HTTP", r.status, urlsplit(r.url).path)
                if r.status >= 400
                else None
            ),
        )
        p.on("dialog", lambda d: d.accept())
        return p

    def home(p):
        p.locator(".ws-logo").click()
        p.locator(".journal-head").wait_for()

    errors = []
    with sync_playwright() as play:
        b = play.chromium.launch(channel="chrome")
        m = page(b, 1366)
        s = page(b, 390)
        try:
            m.goto(base + "/login")
            register(m, True)
            click(m, "创建班级")
            m.get_by_label("班级名称").fill(room)
            m.get_by_role("button", name="创建班级").click()
            click(m, "生成班级邀请码")
            code = m.locator(".join-code").inner_text()
            print("PASS manager registration, class and invite")
            s.goto(base + "/login?role=participant#join=" + code)
            register(s, False)
            assert s.get_by_label("班级邀请码").input_value() == code
            click(s, "加入班级")
            click(s, "确认加入")
            s.wait_for_url("**/portal")
            s.locator(".join-class").get_by_text(room, exact=True).wait_for()
            print("PASS participant registration and class join")
            home(m)
            click(m, "布置作业")
            m.locator("[name=deadline]").fill(date)
            m.locator("[name=title]").fill(title)
            m.locator("[name=description]").fill("请上传读书笔记。")
            m.locator("form button").filter(has_text="发布作业").click()
            m.locator("dialog[open]").get_by_text("陈同学").wait_for()
            m.keyboard.press("Escape")
            home(m)
            m.get_by_text(title, exact=True).wait_for()
            click(s, "刷新")
            click(s, title)
            s.locator("dialog textarea").fill("已阅读第1章")
            s.locator("dialog input[type=file]").set_input_files(
                dict(name="reading.txt", mimeType="text/plain", buffer=b"chapter one")
            )
            click(s, "上传附件")
            click(s, "确认提交")
            s.locator("dialog.scroll-dialog").wait_for(state="hidden")
            click(m, title)
            m.locator("dialog").get_by_text("完成", exact=True).wait_for()
            with m.expect_download() as dl:
                click(m, "下载")
            assert dl.value.path().read_bytes() == b"chapter one"
            m.keyboard.press("Escape")
            print("PASS publish, submit with attachment, manager download")
            home(m)
            click(m, "发布活动")
            m.locator(".workspace-choice").last.click()
            m.get_by_label("活动标题").fill(act)
            m.get_by_label("活动时间").fill(date)
            m.get_by_label("活动说明").fill("一起分享读书心得")
            m.get_by_label("开放报名表单").check()
            click(m, "保存草稿")
            m.wait_for_url("**/activity/new?draft=*")
            home(m)
            click(m, act)
            expect(m.get_by_label("活动标题")).to_have_value(act)
            click(s, "发现活动")
            s.get_by_text(
                "暂无符合条件的活动，试试其他筛选条件。", exact=True
            ).wait_for()
            click(m, "发布活动")
            m.wait_for_url(re.compile("/activity/(?!new)[^/?]+$"))
            print("PASS save, resume and publish activity")
            m.get_by_text("已发布", exact=True).first.wait_for()
            m.get_by_text("0 / 0 人已签到", exact=True).wait_for()
            # 学生已停留在发现页，活动就绪后应自动出现。
            s.get_by_label("查看活动：" + act).click()
            click(s, "收藏")
            s.get_by_text("取消收藏", exact=True).wait_for()
            s.keyboard.press("Escape")
            s.get_by_label("参与活动：" + act).last.click()
            s.locator("dialog[open]").get_by_label("姓名").fill("陈同学")
            s.locator("dialog[open]").get_by_label("联系方式").fill(
                "reader@example.invalid"
            )
            click(s, "确认报名")
            click(s, "取消报名")
            s.get_by_text("重新报名", exact=True).wait_for()
            click(s, "重新报名")
            click(s, "确认报名")
            s.get_by_text("取消报名", exact=True).wait_for()
            s.keyboard.press("Escape")
            print("PASS discovery, favorite, registration and cancellation")
            m.get_by_text("0 / 1 人已签到", exact=True).wait_for()
            m.locator('details[aria-label="签到与反馈管理"] > summary').click()
            m.get_by_label("签到开关").select_option("open")
            m.get_by_label("反馈开关").select_option("open")
            click(m, "保存签到与反馈设置")
            m.get_by_text("签到与反馈设置已保存。").wait_for()
            home(s)
            click(s, act)
            click(s, "确认本人签到")
            s.get_by_label("评分（1至5分）").select_option("5")
            s.get_by_label("反馈内容").fill("希望下次再来")
            click(s, "提交反馈")
            s.get_by_text("更新我的反馈").wait_for()
            m.get_by_text("1 / 1 人已签到", exact=True).wait_for()
            click(m, "刷新签到与反馈")
            click(m, "查看反馈原文（仅活动负责人）")
            m.get_by_text("希望下次再来", exact=False).first.wait_for()
            print("PASS check-in, feedback and review")
            home(s)
            s.get_by_text("待完成 0 项", exact=False).wait_for()
            expect(s.get_by_text(title, exact=True)).to_have_count(0)
            for p in [m, s]:
                click(p, "班级群聊")
                p.locator(".class-chat textarea").wait_for()
            s.locator(".class-chat textarea").fill("读书交流" + uid)
            s.locator(".class-chat button[type=submit]").click()
            m.get_by_text("读书交流" + uid, exact=True).wait_for()
            click(s, "查看作业")
            s.get_by_text("更新提交", exact=True).wait_for()
            print("PASS chat and homework card")
            assert not errors, errors
            print("PASS full UI", uid)
        finally:
            b.close()

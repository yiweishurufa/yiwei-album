#!/usr/bin/env python3
"""1.7.78 CI：截图测试报告里有没有「页面渲染时崩溃」。有 → 退出码 0（并打印），没有 / 只有环境问题 → 退出码 1。

环境问题 = 下载 Robolectric 系统镜像失败、网络不通、Maven 限流（429）之类，不拦出包；其余失败都算页面崩溃。
"""
import glob, os, re, sys

ENV = re.compile(r"MavenArtifactFetcher|Failed to fetch|failed to download|UnknownHostException|SocketTimeoutException|\b429\b|"
                 r"Unable to resolve artifact|android-all", re.I)

d = sys.argv[1] if len(sys.argv) > 1 else "app/build/test-results/testDebugUnitTest"
crash = False
for f in glob.glob(os.path.join(d, "TEST-com.hark.shiguang.screenshot.*.xml")):
    text = open(f, encoding="utf-8", errors="replace").read()
    for m in re.finditer(r'<testcase name="([^"]*)"[^>]*>\s*<(failure|error)[^>]*?message="([^"]*)"[^>]*>(.*?)</\2>', text, re.S):
        name, _, msg, body = m.groups()
        kind = "环境" if ENV.search(msg + body[:4000]) else "崩溃"
        print(f"[{kind}] {name}: {msg[:300]}")
        crash |= kind == "崩溃"
sys.exit(0 if crash else 1)

package com.hark.shiguang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DavHintTest {
    @Test fun refusedGetsHint() = assertTrue(DavHint.append("连接失败：连不上服务器", "无法连接服务器").contains("重新打开 WebDAV"))
    @Test fun authNoHint() = assertEquals("x", DavHint.append("x", "用户名或密码错误"))
}

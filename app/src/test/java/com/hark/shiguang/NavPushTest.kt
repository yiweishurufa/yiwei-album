package com.hark.shiguang

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.7.49 审计 P1-10：快速连点压两层播放器 / 大图。 */
class NavPushTest {
    private val play = Route.MoviePlay("s", "m1", "/a.mkv")

    @Test fun doubleTapIgnored() {
        assertTrue(Nav.isDoubleTap(play, Route.MoviePlay("s", "m1", "/a.mkv"), 1000, 1300))
        assertTrue(Nav.isDoubleTap(Route.Search, Route.Search, 1000, 1001))
    }

    @Test fun differentOrLateOrFirstAllowed() {
        assertFalse("隔得够久", Nav.isDoubleTap(play, play, 1000, 1000 + Nav.PUSH_DEDUPE_MS))
        assertFalse("不同集", Nav.isDoubleTap(play, Route.MoviePlay("s", "m1", "/b.mkv"), 1000, 1100))
        assertFalse("不同页面", Nav.isDoubleTap(Route.Search, Route.GlobalSearch, 1000, 1100))
        assertFalse("空栈", Nav.isDoubleTap(null, play, 1000, 1100))
        assertFalse("从没压过栈", Nav.isDoubleTap(play, play, 0, 100))
    }
}

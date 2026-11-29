package com.hark.shiguang

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 1.7.49 审计 P2-2：MusicState.sync 每个播放器事件都整份重建队列。 */
class MusicQueueSyncTest {
    private val root: File = listOf(File("src/main/java/com/hark/shiguang"), File("app/src/main/java/com/hark/shiguang")).first { it.isDirectory }

    @Test fun rebuildOnlyWhenQueueMayChange() {
        assertFalse("进度 / 缓冲事件不重建", MusicQueueSync.needsRebuild(false, false, 3000, 3000))
        assertTrue(MusicQueueSync.needsRebuild(false, true, 3000, 3000))
        assertTrue(MusicQueueSync.needsRebuild(true, false, 0, 0))
        assertTrue("条数对不上时兜底重建", MusicQueueSync.needsRebuild(false, false, 2999, 3000))
    }

    @Test fun sourceUsesIt() {
        val s = File(root, "MusicService.kt").readText()
        assertTrue(s.contains("sync(events.contains(Player.EVENT_TIMELINE_CHANGED))"))
        assertTrue(s.contains("if (MusicQueueSync.needsRebuild(first, timelineChanged, queue.size, c.mediaItemCount)) queue ="))
    }
}

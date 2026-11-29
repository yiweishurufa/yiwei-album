package com.hark.shiguang

import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 1.7.49 审计 P2-1：音乐和视频两个媒体服务的通知 ID 冲突。 */
class MediaNotifyIdTest {
    private val root: File = listOf(File("src/main/java/com/hark/shiguang"), File("app/src/main/java/com/hark/shiguang")).first { it.isDirectory }

    @Test fun videoUsesOwnNotificationId() {
        assertNotEquals(1001, VideoSessionService.NOTIFICATION_ID)
        assertTrue(File(root, "VideoSessionService.kt").readText().contains(".setNotificationId(NOTIFICATION_ID)"))
    }
}

package com.hark.shiguang

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/** 1.7.49 审计 P2-23：下载失败 / 取消时手机相册里留下半截条目。 */
class GalleryOutTest {
    @Test fun finishOnSuccessDiscardOnFailure() = runBlocking {
        var fin = 0; var dis = 0
        val ok = Transfers.GalleryOut(ByteArrayOutputStream(), { fin++ }, { dis++ })
        ok.writeOrDiscard { ok.out.write(1) }
        assertEquals(1, fin); assertEquals(0, dis)
        val bad = Transfers.GalleryOut(ByteArrayOutputStream(), { fin++ }, { dis++ })
        val r = runCatching { bad.writeOrDiscard { throw java.io.IOException("断网") } }
        assertTrue(r.isFailure); assertEquals("失败时不标记完成", 1, fin); assertEquals("失败时删掉半截条目", 1, dis)
    }
}

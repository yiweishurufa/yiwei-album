package com.hark.shiguang

import com.hark.shiguang.ui.FromStartOnce
import org.junit.Assert.*
import org.junit.Test

class FromStartOnceTest {
    @Test fun firstTakeWinsThenRecreateContinues() {
        assertTrue(FromStartOnce.take("t1:MoviePlay"))
        assertFalse(FromStartOnce.take("t1:MoviePlay"))
        assertTrue(FromStartOnce.take("t2:MoviePlay"))
    }
}

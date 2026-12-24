package com.example

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BubbleDismissTargetTest {
    private val w = 1080
    private val h = 2400
    private val d = 2.75f

    @Test fun soltarNoXDispensa() {
        assertTrue(OverlayWindowManager.isOverDismissTarget(540f, 2300f, w, h, d))
    }

    @Test fun soltarNoMeioDaTelaApenasMove() {
        assertFalse(OverlayWindowManager.isOverDismissTarget(540f, 1200f, w, h, d))
    }

    @Test fun soltarEmbaixoMasForaDoCentroApenasMove() {
        assertFalse(OverlayWindowManager.isOverDismissTarget(50f, 2300f, w, h, d))
    }
}

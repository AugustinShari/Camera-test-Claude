package org.temoin.capture

import org.junit.Assert.assertEquals
import org.junit.Test

class LightCopyTest {
    private fun size(w: Int, h: Int) = "${LightCopy.width(w)}x${LightCopy.height(w, h)}"

    @Test fun `petite image de memes proportions que la vraie`() {
        assertEquals("640x360", size(1920, 1080))
        assertEquals("640x360", size(1280, 720))
        assertEquals("640x480", size(1440, 1080))
    }

    @Test fun `jamais plus grande que la vraie, et toujours paire`() {
        assertEquals("320x240", size(320, 240))
        assertEquals("640x392", size(1920, 1176 + 2))
    }
}

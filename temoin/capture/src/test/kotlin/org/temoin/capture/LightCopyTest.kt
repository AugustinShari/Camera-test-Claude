package org.temoin.capture

import org.junit.Assert.assertEquals
import org.junit.Test

class LightCopyTest {
    private fun size(w: Int, h: Int, most: Int) = "${LightCopy.width(w, most)}x${LightCopy.height(w, h, most)}"

    @Test fun `de memes proportions que la vraie, dans la taille choisie`() {
        assertEquals("1280x720", size(1920, 1080, 1280))
        assertEquals("640x360", size(1920, 1080, 640))
        assertEquals("640x480", size(1440, 1080, 640))
    }

    @Test fun `jamais plus grande que la vraie, et toujours paire`() {
        assertEquals("1280x720", size(1280, 720, 1280))
        assertEquals("320x240", size(320, 240, 1280))
        assertEquals("640x392", size(1920, 1176 + 2, 640))
    }
}

package com.advancedwhatsapp.app

import com.advancedwhatsapp.app.data.Share
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareTest {
    @Test
    fun cadaTipoSaleComoCorresponde() {
        assertEquals("image", Share.kindOf("image/jpeg"))
        assertEquals("video", Share.kindOf("video/mp4"))
        assertEquals("document", Share.kindOf("image/gif"))
        assertEquals("document", Share.kindOf("application/pdf"))
        assertEquals("document", Share.kindOf(null))
    }

    @Test
    fun noSeAceptanArchivosPrivadosDeLaApp() {
        val pkg = "com.advancedwhatsapp.app"
        assertTrue(Share.isSafe("content", "com.android.providers.media.documents", pkg))
        assertFalse(Share.isSafe("file", null, pkg))
        assertFalse(Share.isSafe("content", "$pkg.files", pkg))
        assertFalse(Share.isSafe("content", "10@$pkg.files", pkg))
        assertFalse(Share.isSafe("content", null, pkg))
    }
}

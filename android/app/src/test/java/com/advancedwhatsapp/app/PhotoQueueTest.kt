package com.advancedwhatsapp.app

import com.advancedwhatsapp.app.data.PhotoQueue
import org.junit.Assert.assertEquals
import org.junit.Test

class PhotoQueueTest {
    @Test
    fun vaciaNoTieneFotos() {
        assertEquals(emptyList<String>(), PhotoQueue.list(""))
    }

    @Test
    fun sumaEnOrdenSinRepetir() {
        var q = PhotoQueue.add("", "/a.jpg")
        q = PhotoQueue.add(q, "/b.jpg")
        q = PhotoQueue.add(q, "/a.jpg")
        assertEquals(listOf("/a.jpg", "/b.jpg"), PhotoQueue.list(q))
    }

    @Test
    fun quitaSoloLaElegida() {
        val q = PhotoQueue.join(listOf("/a.jpg", "/b.jpg", "/c.jpg"))
        assertEquals(listOf("/a.jpg", "/c.jpg"), PhotoQueue.list(PhotoQueue.remove(q, "/b.jpg")))
        assertEquals("", PhotoQueue.remove("/a.jpg", "/a.jpg"))
    }
}

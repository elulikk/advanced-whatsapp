package com.advancedwhatsapp.app

import com.advancedwhatsapp.app.data.Chat
import com.advancedwhatsapp.app.data.GroupAvatars
import org.junit.Assert.assertEquals
import org.junit.Test

class GroupAvatarsTest {
    private fun chat(jid: String, avatar: String? = null) =
        Chat(jid, jid, null, 0, "", 0, false, avatar, 0)

    @Test
    fun `pide solo grupos sin foto y respeta el tope`() {
        val chats = listOf(
            chat("1@g.us"), chat("2@g.us", "/x.jpg"), chat("3@s.whatsapp.net"), chat("4@g.us"), chat("5@g.us"), chat("6@g.us", " "),
        )
        assertEquals(listOf("1@g.us", "4@g.us"), GroupAvatars.pick(chats, emptySet(), 2))
        assertEquals(listOf("1@g.us", "4@g.us", "5@g.us", "6@g.us"), GroupAvatars.pick(chats, emptySet(), 10))
    }

    @Test
    fun `no repite los que ya pidio`() {
        val chats = listOf(chat("1@g.us"), chat("4@g.us"))
        assertEquals(listOf("4@g.us"), GroupAvatars.pick(chats, setOf("1@g.us"), 10))
    }
}

package com.supernova.launcher.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinnedShortcutsTest {

    private val compose = PinnedShortcuts.Pin.of("com.mail", "compose", 0, "Compose")
    private val root = PinnedShortcuts.Pin.of("com.files", "root", 0, "Root")
    private val chat = PinnedShortcuts.Pin.of("com.chat", "123@s.whatsapp.net", 10, "Ada")

    @Test
    fun aPinReadsBackItsPartsEvenWithAnAtInTheId() {
        assertEquals("com.chat", chat.packageName)
        assertEquals("123@s.whatsapp.net", chat.shortcutId)
        assertEquals(10L, chat.userSerial)
    }

    @Test
    fun theListRoundTripsInOrder() {
        val pins = listOf(root, compose, chat)
        assertEquals(pins, PinnedShortcuts.decode(PinnedShortcuts.encode(pins)))
    }

    @Test
    fun nothingPinnedIsStoredAsEmpty() {
        assertEquals("", PinnedShortcuts.encode(emptyList()))
        assertEquals(emptyList<PinnedShortcuts.Pin>(), PinnedShortcuts.decode(""))
    }

    @Test
    fun anUnreadableValueReadsAsNothingPinned() {
        assertEquals(emptyList<PinnedShortcuts.Pin>(), PinnedShortcuts.decode("not json"))
    }

    @Test
    fun togglingPinsAtTheEndThenUnpins() {
        val one = PinnedShortcuts.encode(listOf(root))
        val pinned = PinnedShortcuts.toggled(one, compose)
        assertEquals(listOf(root, compose), pinned)
        assertTrue(PinnedShortcuts.isPinned(PinnedShortcuts.encode(pinned), compose.target))

        val unpinned = PinnedShortcuts.toggled(PinnedShortcuts.encode(pinned), compose)
        assertEquals(listOf(root), unpinned)
        assertFalse(PinnedShortcuts.isPinned(PinnedShortcuts.encode(unpinned), compose.target))
    }

    @Test
    fun movingSwapsWithTheNeighbourAndStopsAtTheEnds() {
        val pins = listOf(root, compose, chat)
        assertEquals(listOf(compose, root, chat), PinnedShortcuts.moved(pins, 1, -1))
        assertEquals(listOf(root, chat, compose), PinnedShortcuts.moved(pins, 1, 1))
        assertEquals(pins, PinnedShortcuts.moved(pins, 0, -1))
        assertEquals(pins, PinnedShortcuts.moved(pins, 2, 1))
    }
}

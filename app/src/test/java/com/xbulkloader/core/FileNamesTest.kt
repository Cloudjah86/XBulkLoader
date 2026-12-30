package com.xbulkloader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.Instant

class FileNamesTest {
    @Test
    fun buildsUtcBaseName() {
        val epoch = Instant.parse("2024-10-10T23:30:00Z").epochSecond
        assertEquals("2024-10-10_1234567890_2", FileNames.baseName(epoch, "1234567890", 2))
    }

    @Test
    fun normalizesAccountFolderToLowerCase() {
        assertEquals("sophieraiinai", FileNames.folder("@SophieRaiinAI"))
        assertEquals("mini_shorts_x", FileNames.folder("Mini_Shorts_X"))
    }

    @Test
    fun rejectsUnsafeFolderNames() {
        assertThrows(IllegalArgumentException::class.java) { FileNames.folder("../evil") }
        assertThrows(IllegalArgumentException::class.java) { FileNames.folder("a".repeat(16)) }
    }

    @Test
    fun rejectsInvalidMediaIndex() {
        assertThrows(IllegalArgumentException::class.java) {
            FileNames.baseName(0L, "123", 0)
        }
    }
}

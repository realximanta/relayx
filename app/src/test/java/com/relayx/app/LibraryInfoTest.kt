package com.relayx.app

import com.relayx.app.transport.LibraryInfo
import org.junit.Assert.assertThrows
import org.junit.Test

class LibraryInfoTest {
    @Test fun rejectsUnknownRevision() {
        assertThrows(IllegalArgumentException::class.java) { LibraryInfo("1.0", "unknown") }
    }

    @Test fun rejectsMissingVersion() {
        assertThrows(IllegalArgumentException::class.java) { LibraryInfo(" ", "a".repeat(40)) }
    }
}

package com.vails

import com.vails.core.ui.ModuleHeader
import org.junit.Assert.assertEquals
import org.junit.Test

class ModuleHeaderTest {
    @Test fun storageText() {
        assertEquals("5.4 GB tersedia", ModuleHeader.storage(5_400_000_000))
        assertEquals("0.0 GB tersedia", ModuleHeader.storage(-1))
    }
}

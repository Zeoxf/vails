package com.vails.contract

import org.junit.Assert.*
import org.junit.Test

class BridgeDirTest {
    @Test fun emptyMeansDefault() {
        assertNull(TermuxBridgeFactory.customDirError(""))
        assertNull(TermuxBridgeFactory.customDirError(null))
    }

    @Test fun acceptsSharedStorageSubfolder() {
        assertNull(TermuxBridgeFactory.customDirError("/storage/emulated/0/Vails/bridge"))
        assertNull(TermuxBridgeFactory.customDirError("/sdcard/Vails/bridge"))
    }

    @Test fun rejectsUnsafePaths() {
        assertNotNull(TermuxBridgeFactory.customDirError("Vails/bridge"))
        assertNotNull(TermuxBridgeFactory.customDirError("/storage/emulated/0/../x"))
        assertNotNull(TermuxBridgeFactory.customDirError("/data/data/com.vails.core/x"))
        assertNotNull(TermuxBridgeFactory.customDirError("/storage/emulated/0"))
    }
}

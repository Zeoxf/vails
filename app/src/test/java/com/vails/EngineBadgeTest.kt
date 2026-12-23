package com.vails

import com.vails.contract.EngineStatus
import com.vails.core.ui.EngineBadge
import com.vails.core.ui.UiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class EngineBadgeTest {
    @Test fun statusMapping() {
        assertEquals(UiState.ACTIVE, EngineBadge.of(EngineStatus.READY).state)
        assertEquals(UiState.LOADING, EngineBadge.of(EngineStatus.INSTALLED, testing = true).state)
        assertEquals(UiState.NORMAL, EngineBadge.of(EngineStatus.INSTALLED).state)
        assertEquals(UiState.NORMAL, EngineBadge.of(EngineStatus.NOT_INSTALLED).state)
        listOf(EngineStatus.BROKEN, EngineStatus.NEEDS_UPDATE, EngineStatus.INSTALLED_BLOCKED_BY_OS)
            .forEach { assertEquals(UiState.ERROR, EngineBadge.of(it).state) }
    }

    @Test fun busyStatesAreNotClickable() {
        assertFalse(UiState.LOADING.clickable)
        assertFalse(UiState.DISABLED.clickable)
    }
}

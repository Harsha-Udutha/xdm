package xdm

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import xdm.app.AppConfig
import xdm.app.ConfigSnapshot
import java.io.File
import java.nio.file.Files

/** The macOS Dock visibility preference defaults to off and round-trips. */
class AppConfigHideDockWhenClosedTest {
    private lateinit var dir: File

    @BeforeEach
    fun setup() {
        dir = Files.createTempDirectory("xdm-config").toFile()
    }

    @AfterEach
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun load() = AppConfig(dir.absolutePath).apply {
        load()
    }

    @Test
    fun defaultsToOff() {
        assertFalse(
            AppConfig(dir.absolutePath).hideDockWhenClosed,
            "Dock hiding is disabled by default"
        )
    }

    @Test
    fun enabledPreference_isSavedAndLoaded() {
        AppConfig(dir.absolutePath).apply {
            hideDockWhenClosed = true
        }.save()

        assertTrue(
            load().hideDockWhenClosed,
            "Enabled preference survives reload"
        )
    }

    @Test
    fun disabledPreference_isSavedAndLoaded() {
        AppConfig(dir.absolutePath).apply {
            hideDockWhenClosed = true
        }.save()

        load().apply {
            hideDockWhenClosed = false
        }.save()

        assertFalse(
            load().hideDockWhenClosed,
            "Disabled preference survives reload"
        )
    }

    @Test
    fun preferenceChangedElsewhere_survivesSave() {
        val config = AppConfig(dir.absolutePath)

        config.hideDockWhenClosed = false
        val loaded = ConfigSnapshot.of(config)

        config.hideDockWhenClosed = true
        val beforeWrite = ConfigSnapshot.of(config)

        // Simulate Settings writing back its original value.
        config.hideDockWhenClosed = false

        loaded.keepChangedElsewhere(config, beforeWrite)

        assertTrue(
            config.hideDockWhenClosed,
            "Preference changed elsewhere is preserved"
        )
    }

    @Test
    fun userPreferenceEdit_isPreserved() {
        val config = AppConfig(dir.absolutePath)

        config.hideDockWhenClosed = false
        val loaded = ConfigSnapshot.of(config)
        val beforeWrite = ConfigSnapshot.of(config)

        config.hideDockWhenClosed = true

        loaded.keepChangedElsewhere(config, beforeWrite)

        assertTrue(
            config.hideDockWhenClosed,
            "User's preference edit is preserved"
        )
    }
}
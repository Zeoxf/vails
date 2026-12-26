package com.vails

import com.vails.contract.ConversionPreset
import com.vails.contract.ConverterRules
import com.vails.contract.MediaGroup
import com.vails.core.ui.UiState
import com.vails.features.converter.ConvertOptions
import com.vails.features.converter.ConvertSetting
import com.vails.features.converter.PresetCatalog
import com.vails.features.converter.exec.JobState
import com.vails.features.converter.probe.ExecutionTier
import com.vails.features.converter.ui.QueueStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConvertOptionsTest {
    private fun preset(group: MediaGroup, ext: String, id: String) =
        PresetCatalog.forMedia(group, ext, emptyList()).first { it.id == id }

    @Test fun presetsFollowMediaType() {
        assertEquals(ConversionPreset.QUICK, PresetCatalog.forMedia(null, "", emptyList()))
        val photo = PresetCatalog.forMedia(MediaGroup.PHOTO, "png", emptyList())
        assertTrue(photo.any { it.id == "light_webp" })
        assertFalse(photo.any { it.id == "social_mp4" })
        assertEquals("png", photo.first { it.id == "photo_resize" }.targetExt)
        assertEquals("flac", preset(MediaGroup.AUDIO, "FLAC", "trim_audio").targetExt)
    }

    @Test fun unsupportedSettingsAreHidden() {
        val frame = ConvertOptions.supported(MediaGroup.VIDEO, "gif", ExecutionTier.FFMPEG)
        assertEquals(setOf(ConvertSetting.FILENAME), frame)
        val nativeAudio = ConvertOptions.supported(MediaGroup.AUDIO, "m4a", ExecutionTier.NATIVE)
        assertFalse(ConvertSetting.NORMALIZE in nativeAudio)
        assertFalse(ConvertSetting.METADATA in nativeAudio)
        assertFalse(ConvertSetting.NORMALIZE in ConvertOptions.supported(MediaGroup.AUDIO, "mp3", ExecutionTier.BRIDGE))
        assertTrue(ConvertOptions.supported(null, "mp4", ExecutionTier.NONE).isEmpty())
    }

    @Test fun unsupportedValuesAreNotApplied() {
        val options = ConvertOptions(fps = 30, videoKbps = 2500, normalize = true, keepMetadata = true)
        val webp = options.apply(ConversionPreset.LIGHT_WEBP, MediaGroup.PHOTO, ExecutionTier.NATIVE)
        assertEquals(ConversionPreset.LIGHT_WEBP.params, webp.params)
        assertTrue(options.stripMetadata(MediaGroup.PHOTO, "webp", ExecutionTier.NATIVE))
        assertFalse(options.stripMetadata(MediaGroup.VIDEO, "mp4", ExecutionTier.FFMPEG))
    }

    @Test fun videoOverrides() {
        val p = ConvertOptions(maxHeight = 480, fps = 24).apply(ConversionPreset.SOCIAL_MP4, MediaGroup.VIDEO, ExecutionTier.FFMPEG)
        assertEquals("480", p.params["maxHeight"])
        assertEquals("24", p.params["fps"])
        val trim = ConvertOptions(audioKbps = 192)
            .apply(preset(MediaGroup.VIDEO, "mp4", "trim_video"), MediaGroup.VIDEO, ExecutionTier.FFMPEG)
        assertEquals("26", trim.params["crf"])
    }

    @Test fun metadataChoiceChangesDedupKey() {
        val p = ConversionPreset.SOCIAL_MP4
        assertNotEquals(ConverterRules.dedupKey("ab", p), ConverterRules.dedupKey("ab", p, stripMetadata = false))
    }

    @Test fun queueStatus() {
        assertTrue(QueueStatus.of(JobState.RUNNING).busy)
        assertTrue(QueueStatus.of(JobState.FAILED).retry)
        assertFalse(QueueStatus.of(JobState.DONE).retry)
        assertEquals(UiState.ERROR, QueueStatus.of(JobState.FAILED).ui)
    }
}

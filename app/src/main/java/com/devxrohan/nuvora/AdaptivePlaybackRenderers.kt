package com.devxrohan.nuvora

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.metadata.MetadataOutput
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.text.TextRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.mkv.UpdatedMatroskaExtractor
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleParser

/** Applies preferences to Android's platform codecs and preserves subtitle and sync behavior. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class AdaptivePlaybackRenderers(
    context: Context,
    videoDecoding: DecoderMode,
    audioDecoding: DecoderMode,
    private val audioDelayUs: () -> Long,
) : DefaultRenderersFactory(context) {
    init {
        setEnableDecoderFallback(true)
        setMediaCodecSelector { mimeType, requiresSecureDecoder, requiresTunnelingDecoder ->
            val codecs = MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder)
            when (if (MimeTypes.isAudio(mimeType)) audioDecoding else videoDecoding) {
                DecoderMode.Automatic -> codecs
                DecoderMode.Hardware -> codecs.filter { it.hardwareAccelerated }
                DecoderMode.HardwareThenSoftware -> codecs.sortedByDescending { it.hardwareAccelerated }
                DecoderMode.SoftwareThenHardware -> codecs.sortedByDescending { it.softwareOnly }
            }
        }
    }

    override fun buildTextRenderers(
        context: Context,
        output: TextOutput,
        outputLooper: Looper,
        extensionRendererMode: Int,
        out: ArrayList<Renderer>,
    ) {
        out.add(TextRenderer(output, outputLooper))
    }

    // Shift video scheduling while leaving seeking on the audio timeline.
    override fun createRenderers(
        eventHandler: Handler,
        videoRendererEventListener: VideoRendererEventListener,
        audioRendererEventListener: AudioRendererEventListener,
        textRendererOutput: TextOutput,
        metadataRendererOutput: MetadataOutput,
    ): Array<Renderer> = super.createRenderers(eventHandler, videoRendererEventListener, audioRendererEventListener,
        textRendererOutput, metadataRendererOutput).map { renderer ->
        if (renderer.trackType != C.TRACK_TYPE_VIDEO) renderer else object : ForwardingRenderer(renderer) {
            override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
                super.render(positionUs + audioDelayUs(), elapsedRealtimeUs)
            }
        }
    }.toTypedArray()
}

/** Substitute the seek-head-aware Matroska extractor while preserving Media3's format detection order. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class IndexedMediaExtractors : ExtractorsFactory {
    private val delegate = DefaultExtractorsFactory()
        .setFragmentedMp4ExtractorFlags(FragmentedMp4Extractor.FLAG_MERGE_FRAGMENTED_SIDX)
    private var subtitleParser: SubtitleParser.Factory = DefaultSubtitleParserFactory()
    private var transcodeText = true

    @Synchronized
    override fun setSubtitleParserFactory(subtitleParserFactory: SubtitleParser.Factory): ExtractorsFactory {
        subtitleParser = subtitleParserFactory
        delegate.setSubtitleParserFactory(subtitleParserFactory)
        return this
    }

    @Synchronized
    override fun experimentalSetTextTrackTranscodingEnabled(enabled: Boolean): ExtractorsFactory {
        transcodeText = enabled
        delegate.experimentalSetTextTrackTranscodingEnabled(enabled)
        return this
    }

    @Synchronized
    override fun createExtractors(): Array<Extractor> = replaceMatroska(delegate.createExtractors())

    @Synchronized
    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
        replaceMatroska(delegate.createExtractors(uri, responseHeaders))

    private fun replaceMatroska(extractors: Array<Extractor>): Array<Extractor> {
        for (index in extractors.indices) {
            if (extractors[index] is MatroskaExtractor) {
                val flags = if (transcodeText) 0 else UpdatedMatroskaExtractor.FLAG_EMIT_RAW_SUBTITLE_DATA
                extractors[index] = UpdatedMatroskaExtractor(subtitleParser, flags)
            }
        }
        return extractors
    }
}

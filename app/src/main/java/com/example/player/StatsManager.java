package com.example.player;

import android.os.SystemClock;
import android.text.TextUtils;
import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.util.Util;
import androidx.media3.exoplayer.DecoderCounters;

import java.util.Locale;

public class StatsManager {

    private static final String UNKNOWN_VALUE = "unknown";

    private long firstFrameElapsedMs = C.TIME_UNSET;
    private int droppedVideoFrameCount = 0;
    private long lastCpuSampleRealtimeMs = C.TIME_UNSET;
    private long lastProcessCpuTimeMs = C.TIME_UNSET;
    private float appCpuPercent = 0f;

    private long prepareStartRealtimeMs = C.TIME_UNSET;
    private String currentVideoFormatSummary = "video format: unknown";
    private String currentVideoSizeSummary = "surface size: unknown";

    public void resetPlaybackDebugState() {
        currentVideoFormatSummary = "video format: unknown";
        currentVideoSizeSummary = "surface size: unknown";
        firstFrameElapsedMs = C.TIME_UNSET;
        droppedVideoFrameCount = 0;
        lastCpuSampleRealtimeMs = C.TIME_UNSET;
        lastProcessCpuTimeMs = C.TIME_UNSET;
        appCpuPercent = 0f;
    }

    public void onFirstFrameDisplayed() {
        if (prepareStartRealtimeMs != C.TIME_UNSET && firstFrameElapsedMs == C.TIME_UNSET) {
            firstFrameElapsedMs = SystemClock.elapsedRealtime() - prepareStartRealtimeMs;
        }
    }

    public void onVideoInputFormatChanged(Format format) {
        currentVideoFormatSummary = formatVideoFormat(format);
    }

    public void onVideoSizeChanged(int width, int height, float pixelRatio) {
        currentVideoSizeSummary = "surface size: "
                + width
                + "x"
                + height
                + ", pixelRatio="
                + formatFloat(pixelRatio);
    }

    public void onDroppedVideoFrames(int droppedFrames) {
        droppedVideoFrameCount += droppedFrames;
    }

    public void setPrepareStartRealtimeMs(long startTimeMs) {
        this.prepareStartRealtimeMs = startTimeMs;
    }

    public String formatRuntimeStats(int playbackState, boolean playWhenReady,
                                    long currentPosition, long totalBufferedDuration) {
        StringBuilder stats = new StringBuilder();
        stats.append("state: ").append(describePlaybackState(playbackState)).append('\n');
        stats.append("playWhenReady: ").append(playWhenReady).append('\n');
        stats.append("position/buffered: ")
                .append(currentPosition)
                .append(" / ")
                .append(totalBufferedDuration)
                .append(" ms\n");
        stats.append("first frame: ").append(formatDurationMs(firstFrameElapsedMs)).append('\n');
        stats.append("dropped events total: ").append(droppedVideoFrameCount).append('\n');
        stats.append("app cpu: ").append(formatFloat(sampleAppCpuPercent())).append("% of device\n");

        return stats.toString();
    }

    public String formatDetailedRuntimeStats(androidx.media3.exoplayer.DecoderCounters videoCounters) {
        StringBuilder stats = new StringBuilder();

        if (videoCounters == null) {
            stats.append("video counters: unavailable");
            return stats.toString();
        }

        videoCounters.ensureUpdated();
        int approximateBacklog = videoCounters.queuedInputBufferCount
                - videoCounters.renderedOutputBufferCount
                - videoCounters.skippedOutputBufferCount
                - videoCounters.droppedBufferCount;

        stats.append("decoder init/release: ")
                .append(videoCounters.decoderInitCount)
                .append(" / ")
                .append(videoCounters.decoderReleaseCount)
                .append('\n');
        stats.append("queued input: ").append(videoCounters.queuedInputBufferCount).append('\n');
        stats.append("rendered output: ").append(videoCounters.renderedOutputBufferCount).append('\n');
        stats.append("skipped output: ").append(videoCounters.skippedOutputBufferCount).append('\n');
        stats.append("dropped buffers: ")
                .append(videoCounters.droppedBufferCount)
                .append(" (input=")
                .append(videoCounters.droppedInputBufferCount)
                .append(")\n");
        stats.append("max consecutive drops: ")
                .append(videoCounters.maxConsecutiveDroppedBufferCount)
                .append('\n');
        stats.append("approx backlog: ").append(approximateBacklog).append('\n');
        stats.append("avg frame offset: ")
                .append(formatAverageFrameOffset(videoCounters));

        return stats.toString();
    }

    public String formatSourceProfile(String source, String mimeType, String contentType,
                                     String videoFormat, String videoSize) {
        StringBuilder profile = new StringBuilder();
        profile.append("source: ")
                .append(TextUtils.isEmpty(source) ? "none" : source)
                .append('\n');
        profile.append("inferred mime: ")
                .append(TextUtils.isEmpty(mimeType) ? UNKNOWN_VALUE : mimeType)
                .append('\n');
        profile.append("content type: ").append(contentType).append('\n');
        profile.append(videoFormat).append('\n');
        profile.append(videoSize);
        return profile.toString();
    }

    public String formatDecoderStatus(String selectedPolicy, String activePolicy,
                                    String actualDecoder, long initDuration) {
        StringBuilder status = new StringBuilder();
        status.append("selected policy: ").append(selectedPolicy).append('\n');
        status.append("active policy: ").append(activePolicy).append('\n');
        status.append("actual decoder: ").append(actualDecoder).append('\n');
        status.append("decoder init: ")
                .append(formatDurationMs(initDuration))
                .append('\n');
        status.append("fallback: disabled");
        return status.toString();
    }

    private String formatVideoFormat(Format format) {
        StringBuilder builder = new StringBuilder();
        builder.append("video format: ");
        builder.append(TextUtils.isEmpty(format.sampleMimeType) ? UNKNOWN_VALUE : format.sampleMimeType);
        builder.append(", codecs=")
                .append(TextUtils.isEmpty(format.codecs) ? UNKNOWN_VALUE : format.codecs);
        builder.append(", size=")
                .append(formatDimension(format.width))
                .append("x")
                .append(formatDimension(format.height));
        builder.append(", fps=").append(formatFrameRate(format.frameRate));
        builder.append(", bitrate=").append(formatBitrate(format.averageBitrate, format.peakBitrate));
        return builder.toString();
    }

    private String formatAverageFrameOffset(DecoderCounters counters) {
        if (counters.videoFrameProcessingOffsetCount <= 0) {
            return "unavailable";
        }
        float averageOffsetMs = counters.totalVideoFrameProcessingOffsetUs
                / 1000f
                / counters.videoFrameProcessingOffsetCount;
        return formatFloat(averageOffsetMs) + " ms";
    }

    private String formatBitrate(int averageBitrate, int peakBitrate) {
        if (averageBitrate == Format.NO_VALUE && peakBitrate == Format.NO_VALUE) {
            return UNKNOWN_VALUE;
        }
        if (averageBitrate != Format.NO_VALUE) {
            return averageBitrate + " bps avg";
        }
        return peakBitrate + " bps peak";
    }

    private String formatDimension(int value) {
        return value == Format.NO_VALUE ? "?" : String.valueOf(value);
    }

    private String formatFrameRate(float frameRate) {
        return frameRate == Format.NO_VALUE ? UNKNOWN_VALUE : formatFloat(frameRate);
    }

    private String formatDurationMs(long durationMs) {
        return durationMs == C.TIME_UNSET ? "unavailable" : durationMs + " ms";
    }

    private String formatFloat(float value) {
        return String.format(Locale.US, "%.2f", value);
    }

    private String describePlaybackState(int playbackState) {
        switch (playbackState) {
            case androidx.media3.common.Player.STATE_BUFFERING:
                return "BUFFERING";
            case androidx.media3.common.Player.STATE_READY:
                return "READY";
            case androidx.media3.common.Player.STATE_ENDED:
                return "ENDED";
            case androidx.media3.common.Player.STATE_IDLE:
            default:
                return "IDLE";
        }
    }

    private float sampleAppCpuPercent() {
        long nowRealtimeMs = SystemClock.elapsedRealtime();
        long processCpuTimeMs = android.os.Process.getElapsedCpuTime();

        if (lastCpuSampleRealtimeMs == C.TIME_UNSET || lastProcessCpuTimeMs == C.TIME_UNSET) {
            lastCpuSampleRealtimeMs = nowRealtimeMs;
            lastProcessCpuTimeMs = processCpuTimeMs;
            return appCpuPercent;
        }

        long elapsedRealtimeMs = nowRealtimeMs - lastCpuSampleRealtimeMs;
        long elapsedCpuMs = processCpuTimeMs - lastProcessCpuTimeMs;
        lastCpuSampleRealtimeMs = nowRealtimeMs;
        lastProcessCpuTimeMs = processCpuTimeMs;

        if (elapsedRealtimeMs <= 0L) {
            return appCpuPercent;
        }

        int coreCount = Math.max(1, Runtime.getRuntime().availableProcessors());
        appCpuPercent = (elapsedCpuMs * 100f) / (elapsedRealtimeMs * coreCount);
        return appCpuPercent;
    }

    public String getCurrentVideoFormatSummary() {
        return currentVideoFormatSummary;
    }

    public String getCurrentVideoSizeSummary() {
        return currentVideoSizeSummary;
    }
}
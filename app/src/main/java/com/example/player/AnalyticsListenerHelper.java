package com.example.player;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import androidx.annotation.Nullable;
import androidx.media3.common.Format;
import androidx.media3.common.VideoSize;
import androidx.media3.exoplayer.DecoderReuseEvaluation;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime;

public class AnalyticsListenerHelper {

    private final StatsManager statsManager;
    private final CodecManager codecManager;
    private final Handler mainHandler;
    private final EventCallback callback;

    private long firstFrameRenderedRealtimeMs = -1;

    public AnalyticsListenerHelper(StatsManager statsManager, CodecManager codecManager,
                                   Handler mainHandler, EventCallback callback) {
        this.statsManager = statsManager;
        this.codecManager = codecManager;
        this.mainHandler = mainHandler;
        this.callback = callback;
    }

    public AnalyticsListener createAnalyticsListener() {
        return new AnalyticsListener() {
            @Override
            public void onVideoDecoderInitialized(
                    EventTime eventTime,
                    String decoderName,
                    long initializedTimestampMs,
                    long initializationDurationMs
            ) {
                Log.d("AnalyticsListener", "Video decoder initialized: " + decoderName +
                      ", duration: " + initializationDurationMs + "ms");

                mainHandler.post(() -> {
                    codecManager.setCurrentVideoDecoderName(decoderName);
                    codecManager.setVideoDecoderInitializationDurationMs(initializationDurationMs);
                    if (callback != null) {
                        callback.onVideoDecoderInitialized(decoderName, initializationDurationMs);
                    }
                });
            }

            @Override
            public void onVideoInputFormatChanged(
                    EventTime eventTime,
                    Format format,
                    @Nullable DecoderReuseEvaluation decoderReuseEvaluation
            ) {
                Log.d("AnalyticsListener", "Video input format changed: " + format +
                      ", sampleMimeType: " + format.sampleMimeType +
                      ", resolution: " + format.width + "x" + format.height);

                mainHandler.post(() -> {
                    statsManager.onVideoInputFormatChanged(format);
                    if (callback != null) {
                        callback.onVideoInputFormatChanged(format);
                    }
                });
            }

            @Override
            public void onRenderedFirstFrame(EventTime eventTime, Object output, long renderTimeMs) {
                long elapsedTimeMs = 0;
                if (firstFrameRenderedRealtimeMs != -1) {
                    elapsedTimeMs = System.currentTimeMillis() - firstFrameRenderedRealtimeMs;
                    Log.w("AnalyticsListener", "First frame rendered after " + elapsedTimeMs + "ms");
                }

                Log.d("AnalyticsListener", "First frame rendered at time: " + renderTimeMs + "ms" +
                      ", eventTime.currentPlaybackPositionMs: " + eventTime.currentPlaybackPositionMs +
                      ", eventTime.realtimeMs: " + eventTime.realtimeMs);

                // 检查时间戳异常
                if (eventTime.currentPlaybackPositionMs < 0 || eventTime.currentPlaybackPositionMs > 100000000) {
                    Log.e("AnalyticsListener", "ABNORMAL TIMESTAMP: currentPlaybackPositionMs=" + eventTime.currentPlaybackPositionMs);
                }

                mainHandler.post(() -> {
                    statsManager.onFirstFrameDisplayed();
                    firstFrameRenderedRealtimeMs = System.currentTimeMillis();
                    if (callback != null) {
                        callback.onRenderedFirstFrame();
                    }
                });
            }

            @Override
            public void onDroppedVideoFrames(EventTime eventTime, int droppedFrames, long elapsedMs) {
                Log.w("AnalyticsListener", "Dropped " + droppedFrames + " video frames in " + elapsedMs + "ms");

                mainHandler.post(() -> {
                    statsManager.onDroppedVideoFrames(droppedFrames);
                    if (callback != null) {
                        callback.onDroppedVideoFrames(droppedFrames);
                    }
                });
            }

            @Override
            public void onAudioUnderrun(
                    EventTime eventTime,
                    int bufferSize,
                    long bufferSizeMs,
                    long elapsedSinceLastFeedMs
            ) {
                Log.w("AnalyticsListener", "Audio underrun: bufferSize=" + bufferSize
                        + ", bufferSizeMs=" + bufferSizeMs
                        + ", elapsedSinceLastFeedMs=" + elapsedSinceLastFeedMs);
            }

            @Override
            public void onVideoSizeChanged(EventTime eventTime, VideoSize videoSize) {
                Log.d("AnalyticsListener", "Video size changed: " + videoSize.width + "x" +
                      videoSize.height + ", pixelRatio=" + videoSize.pixelWidthHeightRatio);

                mainHandler.post(() -> {
                    statsManager.onVideoSizeChanged(
                            videoSize.width,
                            videoSize.height,
                            videoSize.pixelWidthHeightRatio
                    );
                    if (callback != null) {
                        callback.onVideoSizeChanged(videoSize);
                    }
                });
            }
        };
    }

    public interface EventCallback {
        void onVideoDecoderInitialized(String decoderName, long initializationDurationMs);
        void onVideoInputFormatChanged(Format format);
        void onRenderedFirstFrame();
        void onDroppedVideoFrames(int droppedFrames);
        void onVideoSizeChanged(VideoSize videoSize);
    }
}

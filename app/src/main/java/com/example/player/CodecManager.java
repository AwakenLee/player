package com.example.player;

import android.net.Uri;
import android.os.Handler;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.text.TextUtils;
import android.util.Log;
import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class CodecManager {

    private static final String TAG = "CodecManager";
    private static final String ALL_VIDEO_DECODERS_CACHE_KEY = "__all_video_decoders__";

    public static final int DECODER_MODE_DEFAULT = 0;
    public static final int DECODER_MODE_SOFTWARE = 1;
    public static final int DECODER_MODE_SPECIFIC = 2;

    private final String unknownValue = "unknown";
    private List<CodecOption> videoDecoderOptions = new ArrayList<>();
    private final Map<String, List<CodecOption>> decoderOptionsCache = new HashMap<>();
    private String activeDecoderSignature = "";
    private String currentVideoDecoderName = unknownValue;
    private long videoDecoderInitializationDurationMs = C.TIME_UNSET;

    private int selectedMode = DECODER_MODE_DEFAULT;
    private String selectedCodecName = null;

    public void collectVideoDecoderOptions() {
        collectVideoDecoderOptions(null);  // 收集所有解码器
    }

    public void collectVideoDecoderOptionsForMimeType(String mimeType) {
        collectVideoDecoderOptions(mimeType);  // 根据MIME类型收集解码器
    }

    private void collectVideoDecoderOptions(String filterMimeType) {
        String cacheKey = buildDecoderOptionsCacheKey(filterMimeType);
        List<CodecOption> cachedOptions = decoderOptionsCache.get(cacheKey);
        if (cachedOptions != null) {
            videoDecoderOptions = copyCodecOptions(cachedOptions);
            Log.d(TAG, "Using cached decoder options for MIME: " + filterMimeType
                    + ", count=" + videoDecoderOptions.size());
            return;
        }

        LinkedHashSet<String> seenCodecNames = new LinkedHashSet<>();
        videoDecoderOptions.clear();
        MediaCodecInfo[] codecInfos = new MediaCodecList(MediaCodecList.ALL_CODECS).getCodecInfos();

        Log.d(TAG, "Collecting decoder options, filter MIME: " + filterMimeType);

        for (MediaCodecInfo codecInfo : codecInfos) {
            if (codecInfo.isEncoder() || seenCodecNames.contains(codecInfo.getName())) {
                continue;
            }

            List<String> videoMimeTypes = new ArrayList<>();
            for (String mimeType : codecInfo.getSupportedTypes()) {
                if (mimeType != null && mimeType.toLowerCase(Locale.US).startsWith("video/")) {
                    // 如果指定了过滤MIME，只添加匹配的
                    if (filterMimeType == null || mimeType.equalsIgnoreCase(filterMimeType)) {
                        videoMimeTypes.add(mimeType);
                    }
                }
            }

            // 如果指定了过滤MIME但此解码器不支持，跳过
            if (filterMimeType != null && videoMimeTypes.isEmpty()) {
                continue;
            }

            // 如果没有MIME类型支持，跳过
            if (videoMimeTypes.isEmpty()) {
                continue;
            }

            seenCodecNames.add(codecInfo.getName());
            String label = buildCodecOptionLabel(codecInfo, videoMimeTypes);
            videoDecoderOptions.add(new CodecOption(codecInfo.getName(), label));
        }

        if (videoDecoderOptions.isEmpty()) {
            String noDecoderMsg = filterMimeType != null ?
                "No decoder found for " + filterMimeType :
                "No video decoder found";
            videoDecoderOptions.add(new CodecOption(null, noDecoderMsg));
        }

        decoderOptionsCache.put(cacheKey, copyCodecOptions(videoDecoderOptions));
        Log.d(TAG, "Found " + videoDecoderOptions.size() + " decoder options");
    }

    private String buildDecoderOptionsCacheKey(String filterMimeType) {
        if (TextUtils.isEmpty(filterMimeType)) {
            return ALL_VIDEO_DECODERS_CACHE_KEY;
        }
        return filterMimeType.toLowerCase(Locale.US);
    }

    private List<CodecOption> copyCodecOptions(List<CodecOption> options) {
        return new ArrayList<>(options);
    }

    private String buildCodecOptionLabel(MediaCodecInfo codecInfo, List<String> videoMimeTypes) {
        StringBuilder label = new StringBuilder();
        label.append(codecInfo.getName());

        // 添加硬件/软件标识
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            List<String> tags = new ArrayList<>();
            if (codecInfo.isHardwareAccelerated()) {
                tags.add("[HW]");
            } else if (codecInfo.isSoftwareOnly()) {
                tags.add("[SW]");
            }
            if (codecInfo.isVendor()) {
                tags.add("[Vendor]");
            }
            if (!tags.isEmpty()) {
                label.append(" ").append(TextUtils.join(" ", tags));
            }
        }

        label.append(" | ").append(TextUtils.join(", ", videoMimeTypes));
        return label.toString();
    }

    public MediaCodecSelector buildCodecSelector(int selectedMode, String selectedCodecName) {
        final int mode = selectedMode;
        final String codecName = selectedCodecName;

        return (mimeType, requiresSecureDecoder, requiresTunnelingDecoder) -> {
            if (Log.isLoggable(TAG, Log.VERBOSE)) {
                Log.v(TAG, "Building decoder selector for MIME: " + mimeType
                        + ", mode: " + mode + ", codec: " + codecName);
            }

            if (mode == DECODER_MODE_SOFTWARE) {
                Log.d(TAG, "Using PREFER_SOFTWARE decoder selector");
                return MediaCodecSelector.PREFER_SOFTWARE.getDecoderInfos(
                        mimeType,
                        requiresSecureDecoder,
                        requiresTunnelingDecoder
                );
            }

            List<androidx.media3.exoplayer.mediacodec.MediaCodecInfo> decoderInfos =
                    MediaCodecSelector.DEFAULT.getDecoderInfos(
                            mimeType,
                            requiresSecureDecoder,
                            requiresTunnelingDecoder
                    );

            if (mode != DECODER_MODE_SPECIFIC || TextUtils.isEmpty(codecName)) {
                if (Log.isLoggable(TAG, Log.VERBOSE)) {
                    Log.v(TAG, "Using DEFAULT decoder selector, found "
                            + decoderInfos.size() + " decoders");
                }
                return decoderInfos;
            }

            List<androidx.media3.exoplayer.mediacodec.MediaCodecInfo> filteredDecoderInfos =
                    new ArrayList<>();
            for (androidx.media3.exoplayer.mediacodec.MediaCodecInfo decoderInfo : decoderInfos) {
                if (codecName.equals(decoderInfo.name)) {
                    filteredDecoderInfos.add(decoderInfo);
                }
            }

            Log.d(TAG, "Using SPECIFIC decoder selector: " + codecName
                    + ", found " + filteredDecoderInfos.size() + " matching decoders");
            return filteredDecoderInfos;
        };
    }

    public String buildDecoderSelectionSignature(int selectedMode, String selectedCodecName) {
        return selectedMode + ":" + selectedCodecName;
    }

    public MediaCodecSelector getMediaCodecSelector() {
        return buildCodecSelector(selectedMode, selectedCodecName);
    }

    public void updateCodecSelection(int mode, String codecName) {
        Log.d(TAG, "Updating decoder selection: mode=" + mode + ", codecName=" + codecName);
        this.selectedMode = mode;
        this.selectedCodecName = codecName;
        setActiveDecoderSignature(buildDecoderSelectionSignature(mode, codecName));
    }

    public String describeSelectedDecoderMode(int selectedMode, String selectedCodecName) {
        switch (selectedMode) {
            case DECODER_MODE_SOFTWARE:
                return "Software [强制软解]";
            case DECODER_MODE_SPECIFIC:
                return "Specific [指定解码器] (" + (TextUtils.isEmpty(selectedCodecName) ? "none" : selectedCodecName) + ")";
            case DECODER_MODE_DEFAULT:
            default:
                return "Default [自动选择]";
        }
    }

    public void setActiveDecoderSignature(String signature) {
        this.activeDecoderSignature = signature;
        Log.d(TAG, "Active decoder signature set to: " + signature);
    }

    public void resetToFullDecoderList() {
        collectVideoDecoderOptions(null);
        Log.d("CodecManager", "Reset decoder list to full list: " + videoDecoderOptions.size() + " decoders");
    }

    public String getActiveDecoderSignature() {
        return activeDecoderSignature;
    }

    public void setCurrentVideoDecoderName(String decoderName) {
        this.currentVideoDecoderName = decoderName;
    }

    public void setVideoDecoderInitializationDurationMs(long durationMs) {
        this.videoDecoderInitializationDurationMs = durationMs;
    }

    public String getCurrentVideoDecoderName() {
        return currentVideoDecoderName;
    }

    public long getVideoDecoderInitializationDurationMs() {
        return videoDecoderInitializationDurationMs;
    }

    public List<CodecOption> getVideoDecoderOptions() {
        return new ArrayList<>(videoDecoderOptions);
    }

    public void logSpecificDecoderOptions(String mimeType) {
        if (TextUtils.isEmpty(mimeType)) {
            Log.d(TAG, "Cannot log specific decoder options: empty decoder MIME");
            return;
        }

        if (!Log.isLoggable(TAG, Log.VERBOSE)) {
            return;
        }

        try {
            List<androidx.media3.exoplayer.mediacodec.MediaCodecInfo> decoderInfos =
                    MediaCodecSelector.DEFAULT.getDecoderInfos(
                            mimeType,
                            false,
                            false
                    );
            Log.v(TAG, "Specific decoder candidates for " + mimeType + ": "
                    + decoderInfos.size());
            for (androidx.media3.exoplayer.mediacodec.MediaCodecInfo decoderInfo : decoderInfos) {
                Log.v(TAG, "  spec candidate: "
                        + decoderInfo.name
                        + ", mime=" + decoderInfo.mimeType
                        + ", codecMime=" + decoderInfo.codecMimeType
                        + ", hardware=" + decoderInfo.hardwareAccelerated
                        + ", software=" + decoderInfo.softwareOnly
                        + ", vendor=" + decoderInfo.vendor);
            }
        } catch (MediaCodecUtil.DecoderQueryException e) {
            Log.e(TAG, "Failed to query specific decoder options for "
                    + mimeType, e);
        }
    }

    public static final class SourceProbeController {

        private static final String TAG = "SourceProbeController";

        private final MediaProcessor mediaProcessor;
        private final Handler mainHandler;
        private final ExecutorService executor = Executors.newSingleThreadExecutor();

        @Nullable private MediaProcessor.SourceProbeResult currentResult;
        private String currentSourceKey = "";

        public SourceProbeController(MediaProcessor mediaProcessor, Handler mainHandler) {
            this.mediaProcessor = mediaProcessor;
            this.mainHandler = mainHandler;
        }

        public void analyze(String source, Callback callback) {
            if (TextUtils.isEmpty(source)) {
                return;
            }

            Uri mediaUri = mediaProcessor.resolveUri(source);
            if (source.equals(currentSourceKey) && currentResult != null) {
                callback.onProbeCompleted(currentResult);
                return;
            }

            callback.onProbeStarted(source);
            executor.execute(() -> {
                String containerMimeType = mediaProcessor.inferMimeType(mediaUri);
                MediaProcessor.SourceProbeResult probeResult =
                        mediaProcessor.probeSource(source, mediaUri, containerMimeType);

                mainHandler.post(() -> {
                    if (!source.equals(callback.getCurrentSource())) {
                        Log.d(TAG, "Ignoring stale source probe for " + source);
                        callback.onProbeStale(source);
                        return;
                    }

                    currentSourceKey = source;
                    currentResult = probeResult;
                    callback.onProbeCompleted(probeResult);
                });
            });
        }

        public MediaProcessor.SourceProbeResult getOrProbe(String source, Uri mediaUri) {
            if (source.equals(currentSourceKey) && currentResult != null) {
                return currentResult;
            }

            String containerMimeType = mediaProcessor.inferMimeType(mediaUri);
            MediaProcessor.SourceProbeResult probeResult =
                    mediaProcessor.probeSource(source, mediaUri, containerMimeType);
            currentSourceKey = source;
            currentResult = probeResult;
            return probeResult;
        }

        public void clear() {
            currentSourceKey = "";
            currentResult = null;
        }

        public void shutdown() {
            executor.shutdownNow();
        }

        public interface Callback {
            String getCurrentSource();

            void onProbeStarted(String source);

            void onProbeCompleted(MediaProcessor.SourceProbeResult probeResult);

            void onProbeStale(String source);
        }
    }

    public static final class CodecOption {
        @Nullable public final String codecName;
        private final String label;

        private CodecOption(@Nullable String codecName, String label) {
            this.codecName = codecName;
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }
}

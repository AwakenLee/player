package com.example.player;

import android.content.Context;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.util.Log;
import android.net.Uri;
import android.text.TextUtils;
import android.webkit.MimeTypeMap;
import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.Util;

import java.io.File;
import java.io.IOException;

public class MediaProcessor {

    private static final String UNKNOWN_VALUE = "unknown";
    private static final String TAG = "MediaProcessor";

    private final Context context;

    public MediaProcessor(Context context) {
        this.context = context;
    }

    public MediaItem buildMediaItem(Uri mediaUri, @Nullable String mimeType) {
        MediaItem.Builder mediaItemBuilder = new MediaItem.Builder().setUri(mediaUri);
        if (mimeType != null) {
            mediaItemBuilder.setMimeType(mimeType);
        }
        return mediaItemBuilder.build();
    }

    public SourceProbeResult probeSource(String source, Uri mediaUri, @Nullable String containerMimeType) {
        String videoSampleMimeType = null;
        String audioSampleMimeType = null;
        int videoTrackIndex = C.INDEX_UNSET;
        int audioTrackIndex = C.INDEX_UNSET;

        MediaExtractor extractor = new MediaExtractor();
        try {
            String scheme = mediaUri.getScheme();
            if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
                extractor.setDataSource(mediaUri.toString());
            } else {
                extractor.setDataSource(context, mediaUri, null);
            }

            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat format = extractor.getTrackFormat(i);
                if (!format.containsKey(MediaFormat.KEY_MIME)) {
                    continue;
                }
                String sampleMimeType = format.getString(MediaFormat.KEY_MIME);
                if (TextUtils.isEmpty(sampleMimeType)) {
                    continue;
                }
                if (videoSampleMimeType == null && sampleMimeType.startsWith("video/")) {
                    videoSampleMimeType = sampleMimeType;
                    videoTrackIndex = i;
                } else if (audioSampleMimeType == null && sampleMimeType.startsWith("audio/")) {
                    audioSampleMimeType = sampleMimeType;
                    audioTrackIndex = i;
                }
            }
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "Source probe failed for " + mediaUri + ": " + e.getMessage());
        } finally {
            extractor.release();
        }

        return new SourceProbeResult(
                source,
                mediaUri,
                containerMimeType,
                videoSampleMimeType,
                audioSampleMimeType,
                videoTrackIndex,
                audioTrackIndex,
                Util.inferContentType(mediaUri)
        );
    }

    public Uri resolveUri(String input) {
        Uri parsedUri = Uri.parse(input);
        if (!TextUtils.isEmpty(parsedUri.getScheme())) {
            return parsedUri;
        }
        return Uri.fromFile(new File(input));
    }

    @Nullable
    public String inferMimeType(Uri mediaUri) {
        // Prefer the resolver MIME type for local and content Uris.
        String resolverMimeType = context.getContentResolver().getType(mediaUri);
        if (!TextUtils.isEmpty(resolverMimeType)) {
            if (MimeTypes.APPLICATION_M3U8.equals(resolverMimeType)
                    || MimeTypes.APPLICATION_MPD.equals(resolverMimeType)
                    || MimeTypes.APPLICATION_SS.equals(resolverMimeType)
                    || resolverMimeType.startsWith("video/")
                    || resolverMimeType.startsWith("audio/")) {
                return resolverMimeType;
            }
        }

        // String matching for URL with query parameters
        String uriString = mediaUri.toString().toLowerCase();
        if (uriString.contains(".m3u8")) {
            return MimeTypes.APPLICATION_M3U8;
        }
        if (uriString.contains(".mpd")) {
            return MimeTypes.APPLICATION_MPD;
        }
        if (uriString.contains(".ism") || uriString.contains(".isml")) {
            return MimeTypes.APPLICATION_SS;
        }

        // Check file extension
        String lastPathSegment = mediaUri.getLastPathSegment();
        if (!TextUtils.isEmpty(lastPathSegment)) {
            int lastDotIndex = lastPathSegment.lastIndexOf('.');
            if (lastDotIndex >= 0 && lastDotIndex < lastPathSegment.length() - 1) {
                String extension = lastPathSegment.substring(lastDotIndex + 1).toLowerCase();
                String extensionMimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
                extensionMimeType = MimeTypes.normalizeMimeType(extensionMimeType);
                if (!TextUtils.isEmpty(extensionMimeType)) {
                    return extensionMimeType;
                }
            }
        }

        // Fall back to ExoPlayer's content type inference
        int contentType = Util.inferContentType(mediaUri);
        if (contentType == C.CONTENT_TYPE_HLS) {
            return MimeTypes.APPLICATION_M3U8;
        }
        if (contentType == C.CONTENT_TYPE_DASH) {
            return MimeTypes.APPLICATION_MPD;
        }
        if (contentType == C.CONTENT_TYPE_SS) {
            return MimeTypes.APPLICATION_SS;
        }
        return null;
    }

    public String describeContentType(int contentType) {
        switch (contentType) {
            case C.CONTENT_TYPE_DASH:
                return "DASH";
            case C.CONTENT_TYPE_SS:
                return "SmoothStreaming";
            case C.CONTENT_TYPE_HLS:
                return "HLS";
            case C.CONTENT_TYPE_RTSP:
                return "RTSP";
            case C.CONTENT_TYPE_OTHER:
            default:
                return "Progressive/other";
        }
    }

    public String getCurrentSource() {
        return currentSource;
    }

    @Nullable
    public String getCurrentSourceMimeType() {
        return currentSourceMimeType;
    }

    public String getCurrentContentType(int contentType) {
        return describeContentType(contentType);
    }

    private String currentSource = "";
    @Nullable private String currentSourceMimeType;

    public void setSourceInfo(String source, @Nullable String mimeType, int contentType) {
        currentSource = source;
        currentSourceMimeType = mimeType;
    }

    public static final class SourceProbeResult {
        public final String source;
        public final Uri mediaUri;
        @Nullable public final String containerMimeType;
        @Nullable public final String videoSampleMimeType;
        @Nullable public final String audioSampleMimeType;
        public final int videoTrackIndex;
        public final int audioTrackIndex;
        public final int contentType;

        private SourceProbeResult(
                String source,
                Uri mediaUri,
                @Nullable String containerMimeType,
                @Nullable String videoSampleMimeType,
                @Nullable String audioSampleMimeType,
                int videoTrackIndex,
                int audioTrackIndex,
                int contentType
        ) {
            this.source = source;
            this.mediaUri = mediaUri;
            this.containerMimeType = containerMimeType;
            this.videoSampleMimeType = videoSampleMimeType;
            this.audioSampleMimeType = audioSampleMimeType;
            this.videoTrackIndex = videoTrackIndex;
            this.audioTrackIndex = audioTrackIndex;
            this.contentType = contentType;
        }

        @Nullable
        public String getPlaybackMimeType() {
            return containerMimeType;
        }

        @Nullable
        public String getDecoderMimeType() {
            return videoSampleMimeType;
        }
    }
}

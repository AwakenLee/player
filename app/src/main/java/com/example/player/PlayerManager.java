package com.example.player;

import android.content.Context;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.DefaultAudioSink;
import androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.PlayerView;

public class PlayerManager {

    private final Context context;
    private final PlayerLifecycleCallback callback;
    private ExoPlayer player;
    private boolean startAutoPlay = false;
    private long startPosition = 0L;

    public PlayerManager(Context context, PlayerLifecycleCallback callback) {
        this.context = context;
        this.callback = callback;
    }

    public void initializePlayer(CodecManager codecManager, AnalyticsListener analyticsListener) {
        Log.d("PlayerManager", "Initializing player with decoder selection: "
                + codecManager.getActiveDecoderSignature());

        if (player != null) {
            return;
        }

        DefaultDataSource.Factory dataSourceFactory = new DefaultDataSource.Factory(context);
        DefaultMediaSourceFactory mediaSourceFactory = new DefaultMediaSourceFactory(dataSourceFactory);
        DefaultRenderersFactory renderersFactory = new DefaultRenderersFactory(context) {
            @Override
            protected AudioSink buildAudioSink(
                    Context context,
                    boolean enableFloatOutput,
                    boolean enableAudioOutputPlaybackParams
            ) {
                DefaultAudioSink.AudioTrackBufferSizeProvider bufferSizeProvider =
                        new DefaultAudioTrackBufferSizeProvider.Builder()
                                .setMinPcmBufferDurationUs(500_000)
                                .setMaxPcmBufferDurationUs(1_500_000)
                                .setPcmBufferMultiplicationFactor(6)
                                .build();
                return new DefaultAudioSink.Builder(context)
                        .setEnableFloatOutput(enableFloatOutput)
                        .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
                        .setAudioTrackBufferSizeProvider(bufferSizeProvider)
                        .build();
            }
        }
                .setMediaCodecSelector(codecManager.getMediaCodecSelector())
                .setEnableDecoderFallback(false)
                .setAllowedVideoJoiningTimeMs(500);  // 允许更长时间的视频帧拼接

        player = new ExoPlayer.Builder(context, renderersFactory)
                .setMediaSourceFactory(mediaSourceFactory)
                .build();

        Log.d("PlayerManager", "ExoPlayer created successfully");

        player.addAnalyticsListener(analyticsListener);
        player.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int playbackState) {
                String stateName;
                switch (playbackState) {
                    case Player.STATE_IDLE:
                        stateName = "IDLE";
                        break;
                    case Player.STATE_BUFFERING:
                        stateName = "BUFFERING";
                        break;
                    case Player.STATE_READY:
                        stateName = "READY";
                        break;
                    case Player.STATE_ENDED:
                        stateName = "ENDED";
                        break;
                    default:
                        stateName = "UNKNOWN";
                        break;
                }
                Log.d("PlayerManager", "Playback state changed: " + stateName);

                if (callback != null) {
                    callback.onPlaybackStateChanged(playbackState);
                }
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                Log.e("PlayerManager", "Playback error: " + error.getErrorCodeName() + ", message: " + error.getMessage());

                if (callback != null) {
                    callback.onPlayerError(error);
                }
            }
        });
    }

    public void setPlayerView(PlayerView playerView) {
        playerView.setPlayer(player);
    }

    public void prepareAndPlay(MediaItem mediaItem, boolean autoPlay) {
        Log.d("PlayerManager", "prepareAndPlay: mediaItem=" + mediaItem + ", autoPlay=" + autoPlay);

        if (player == null) {
            Log.e("PlayerManager", "Cannot prepare playback: player is null");
            return;
        }

        player.setMediaItem(mediaItem);
        player.setPlayWhenReady(autoPlay);
        player.prepare();

        Log.d("PlayerManager", "Media item set and prepare() called");
    }

    public void seekTo(long positionMs) {
        if (player != null) {
            player.seekTo(positionMs);
        }
    }

    public long getCurrentPosition() {
        return player != null ? player.getCurrentPosition() : 0L;
    }

    public long getTotalBufferedDuration() {
        return player != null ? player.getTotalBufferedDuration() : 0L;
    }

    public int getPlaybackState() {
        return player != null ? player.getPlaybackState() : Player.STATE_IDLE;
    }

    public boolean getPlayWhenReady() {
        return player != null && player.getPlayWhenReady();
    }

    @Nullable
    public androidx.media3.exoplayer.DecoderCounters getVideoDecoderCounters() {
        return player != null ? player.getVideoDecoderCounters() : null;
    }

    public void removeAnalyticsListener(AnalyticsListener analyticsListener) {
        if (player != null) {
            player.removeAnalyticsListener(analyticsListener);
        }
    }

    public void releasePlayer(boolean rememberPosition) {
        if (player == null) {
            return;
        }

        if (rememberPosition) {
            startPosition = player.getCurrentPosition();
            startAutoPlay = player.getPlayWhenReady();
        } else {
            startPosition = 0L;
            startAutoPlay = false;
        }

        player.release();
        player = null;
    }

    public boolean isInitialized() {
        return player != null;
    }

    public long getStartPosition() {
        return startPosition;
    }

    public boolean getStartAutoPlay() {
        return startAutoPlay;
    }

    public interface PlayerLifecycleCallback {
        void onPlaybackStateChanged(int playbackState);
        void onPlayerError(PlaybackException error);
    }
}

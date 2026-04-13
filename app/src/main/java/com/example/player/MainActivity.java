package com.example.player;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;
import android.util.Log;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.common.util.Util;
import androidx.media3.ui.PlayerView;

import com.google.android.material.appbar.MaterialToolbar;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {

    private static final long STATS_UPDATE_INTERVAL_MS = 500L;

    private PlayerView playerView;
    private EditText mediaUrlInput;
    private TextView statusText;
    private TextView decoderStatusText;
    private TextView sourceProfileText;
    private TextView runtimeStatsText;
    private TextView codecCapabilitiesText;
    private Spinner decoderModeSpinner;
    private Spinner specificDecoderSpinner;
    private Button loadButton;
    private Button pickLocalButton;

    private PlayerManager playerManager;
    private MediaProcessor mediaProcessor;
    private CodecManager codecManager;
    private StatsManager statsManager;
    private AnalyticsListenerHelper analyticsListenerHelper;
    private CodecManager.SourceProbeController sourceProbeController;
    private DecoderSelectionController decoderSelectionController;

    private ActivityResultLauncher<String[]> pickLocalFileLauncher;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService codecInfoExecutor = Executors.newSingleThreadExecutor();

    private long lastTimestampCheckTime = 0;
    private long lastPlaybackPosition = -1;

    private final Runnable statsUpdateRunnable = new Runnable() {
        @Override
        public void run() {
            updateRuntimeStats();
            mainHandler.postDelayed(this, STATS_UPDATE_INTERVAL_MS);
        }
    };

    private final PlayerManager.PlayerLifecycleCallback playerLifecycleCallback =
            new PlayerManager.PlayerLifecycleCallback() {
                @Override
                public void onPlaybackStateChanged(int playbackState) {
                    runOnUiThread(() -> {
                        if (playbackState == Player.STATE_BUFFERING) {
                            statusText.setText(R.string.player_status_buffering);
                        } else if (playbackState == Player.STATE_READY) {
                            statusText.setText(R.string.player_status_ready);
                        } else if (playbackState == Player.STATE_ENDED) {
                            statusText.setText(R.string.player_status_ended);
                        }
                        updateRuntimeStats();
                    });
                }

                @Override
                public void onPlayerError(PlaybackException error) {
                    runOnUiThread(() -> {
                        statusText.setText(getString(R.string.player_status_error, error.getErrorCodeName()));
                        Toast.makeText(MainActivity.this, error.getMessage(), Toast.LENGTH_SHORT).show();
                        updateRuntimeStats();
                    });
                }
            };

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        lastTimestampCheckTime = SystemClock.elapsedRealtime();
        setContentView(R.layout.activity_main);

        initViews();
        initManagers();
        setupDecoders();
        setupClickListeners();
        loadCodecCapabilities();
    }

    private void initViews() {
        MaterialToolbar toolbar = findViewById(R.id.topAppBar);
        setSupportActionBar(toolbar);

        playerView = findViewById(R.id.playerView);
        mediaUrlInput = findViewById(R.id.mediaUrlInput);
        statusText = findViewById(R.id.statusText);
        decoderModeSpinner = findViewById(R.id.decoderModeSpinner);
        specificDecoderSpinner = findViewById(R.id.specificDecoderSpinner);
        decoderStatusText = findViewById(R.id.decoderStatusText);
        sourceProfileText = findViewById(R.id.sourceProfileText);
        runtimeStatsText = findViewById(R.id.runtimeStatsText);
        codecCapabilitiesText = findViewById(R.id.codecCapabilitiesText);
        loadButton = findViewById(R.id.loadButton);
        pickLocalButton = findViewById(R.id.pickLocalButton);
    }

    private void initManagers() {
        codecManager = new CodecManager();
        mediaProcessor = new MediaProcessor(this);
        sourceProbeController = new CodecManager.SourceProbeController(mediaProcessor, mainHandler);
        statsManager = new StatsManager();
        playerManager = new PlayerManager(this, playerLifecycleCallback);
        analyticsListenerHelper = new AnalyticsListenerHelper(
                statsManager, codecManager, mainHandler, new AnalyticsListenerHelper.EventCallback() {
            @Override
            public void onVideoDecoderInitialized(String decoderName, long initializationDurationMs) {
                runOnUiThread(() -> {
                    updateDecoderStatus();
                });
            }

            @Override
            public void onVideoInputFormatChanged(Format format) {
                runOnUiThread(() -> {
                    updateSourceProfile();
                });
            }

            @Override
            public void onRenderedFirstFrame() {
                runOnUiThread(() -> {
                    updateRuntimeStats();
                });
            }

            @Override
            public void onDroppedVideoFrames(int droppedFrames) {
                runOnUiThread(() -> {
                    updateRuntimeStats();
                });
            }

            @Override
            public void onVideoSizeChanged(VideoSize videoSize) {
                runOnUiThread(() -> {
                    updateSourceProfile();
                });
            }
        });
    }

    private void setupDecoders() {
        decoderSelectionController = new DecoderSelectionController(
                this,
                codecManager,
                decoderModeSpinner,
                specificDecoderSpinner
        );
        decoderSelectionController.setup(userVisibleChange -> {
            updateDecoderStatus();
            if (userVisibleChange && hasCurrentSourceText()) {
                analyzeCurrentSourceForDecoderOptions(false);
            }
        });
        updateDecoderStatus();
    }

    private void setupClickListeners() {
        pickLocalFileLauncher = registerForActivityResult(
                new ActivityResultContracts.OpenDocument(),
                this::onLocalFileSelected
        );

        loadButton.setOnClickListener(v -> analyzeCurrentSourceForDecoderOptions(true));
        pickLocalButton.setOnClickListener(v -> pickLocalFileLauncher.launch(new String[]{"video/*", "audio/*", "*/*"}));
    }

    @Override
    protected void onStart() {
        super.onStart();
        initializePlayer();
        String inputUrl = mediaUrlInput.getText().toString().trim();
        if (TextUtils.isEmpty(inputUrl)) {
            decoderSelectionController.resetToFullDecoderList();
            statusText.setText(R.string.player_status_idle);
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        stopRuntimeStatsUpdates();
        releasePlayer();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        sourceProbeController.shutdown();
        codecInfoExecutor.shutdownNow();
    }

    private void initializePlayer() {
        if (playerManager.isInitialized()) {
            return;
        }

        playerManager.initializePlayer(
                codecManager,
                analyticsListenerHelper.createAnalyticsListener()
        );
        playerManager.setPlayerView(playerView);
        startRuntimeStatsUpdates();
        updateDecoderStatus();
    }

    private void prepareAndPlay(String url, boolean autoPlay) {
        Log.d("MainActivity", "prepareAndPlay: url=" + url + ", autoPlay=" + autoPlay);

        if (!playerManager.isInitialized() ||
            !codecManager.buildDecoderSelectionSignature(
                    decoderSelectionController.getSelectedMode(),
                    decoderSelectionController.getSelectedCodecName()
            ).equals(codecManager.getActiveDecoderSignature())) {
            Log.d("MainActivity", "Decoder configuration changed, reinitializing player");
            playerManager.releasePlayer(false);
            initializePlayer();
        }

        if (!playerManager.isInitialized()) {
            Log.e("MainActivity", "Player initialization failed, cannot play");
            return;
        }

        if (TextUtils.isEmpty(url)) {
            statusText.setText(R.string.player_status_empty);
            mediaUrlInput.setError(getString(R.string.player_url_hint));
            return;
        }

        mediaUrlInput.setError(null);
        Uri mediaUri = mediaProcessor.resolveUri(url);
        MediaProcessor.SourceProbeResult sourceProbeResult =
                sourceProbeController.getOrProbe(url, mediaUri);
        String playbackMimeType = sourceProbeResult.getPlaybackMimeType();

        Log.d("MainActivity", "Media info - URI: " + mediaUri
                + ", container MIME: " + sourceProbeResult.containerMimeType
                + ", video decoder MIME: " + sourceProbeResult.videoSampleMimeType
                + ", audio MIME: " + sourceProbeResult.audioSampleMimeType);

        MediaItem mediaItem = mediaProcessor.buildMediaItem(mediaUri, playbackMimeType);

        statsManager.resetPlaybackDebugState();
        statsManager.setPrepareStartRealtimeMs(SystemClock.elapsedRealtime());

        mediaProcessor.setSourceInfo(url, getDisplayMimeType(sourceProbeResult),
                sourceProbeResult.contentType);

        Log.d("MainActivity", "Starting playback: autoPlay=" + autoPlay);

        playerManager.prepareAndPlay(mediaItem, autoPlay);
        statusText.setText(getString(R.string.player_status_loading, url));
    }

    private void analyzeCurrentSourceForDecoderOptions(boolean playAfterAnalysis) {
        String url = mediaUrlInput.getText().toString().trim();
        if (TextUtils.isEmpty(url)) {
            statusText.setText(R.string.player_status_empty);
            mediaUrlInput.setError(getString(R.string.player_url_hint));
            return;
        }

        mediaUrlInput.setError(null);
        sourceProbeController.analyze(url, new CodecManager.SourceProbeController.Callback() {
            @Override
            public String getCurrentSource() {
                return mediaUrlInput.getText().toString().trim();
            }

            @Override
            public void onProbeStarted(String source) {
                statusText.setText(getString(R.string.player_status_analyzing, source));
            }

            @Override
            public void onProbeCompleted(MediaProcessor.SourceProbeResult probeResult) {
                applySourceProbeResult(probeResult);
                if (playAfterAnalysis) {
                    prepareAndPlay(url, true);
                }
            }

            @Override
            public void onProbeStale(String source) {
                Log.d("MainActivity", "Ignoring stale source probe for " + source);
            }
        });
    }

    private void applySourceProbeResult(MediaProcessor.SourceProbeResult probeResult) {
        Log.d("MainActivity", "Source probe result: source=" + probeResult.source
                + ", container MIME=" + probeResult.containerMimeType
                + ", video track #" + probeResult.videoTrackIndex
                + " MIME=" + probeResult.videoSampleMimeType
                + ", audio track #" + probeResult.audioTrackIndex
                + " MIME=" + probeResult.audioSampleMimeType);

        decoderSelectionController.refreshForSource(probeResult);
        mediaProcessor.setSourceInfo(
                probeResult.source,
                getDisplayMimeType(probeResult),
                probeResult.contentType
        );
        updateSourceProfile();
        updateDecoderStatus();
        statusText.setText(getString(R.string.player_status_analyzed, getDisplayMimeType(probeResult)));
    }

    private boolean hasCurrentSourceText() {
        return mediaUrlInput != null
                && !TextUtils.isEmpty(mediaUrlInput.getText().toString().trim());
    }

    private String getDisplayMimeType(MediaProcessor.SourceProbeResult probeResult) {
        if (!TextUtils.isEmpty(probeResult.videoSampleMimeType)) {
            return probeResult.videoSampleMimeType;
        }
        if (!TextUtils.isEmpty(probeResult.containerMimeType)) {
            return probeResult.containerMimeType;
        }
        return "unknown";
    }

    private void onLocalFileSelected(@Nullable Uri uri) {
        if (uri == null) {
            return;
        }

        try {
            getContentResolver().takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
            );
        } catch (SecurityException ignored) {
            // Immediate playback still works with the granted temporary permission.
        }

        String mediaUri = uri.toString();
        mediaUrlInput.setText(mediaUri);
        mediaUrlInput.setSelection(mediaUri.length());
        sourceProbeController.clear();
        statusText.setText(getString(R.string.player_status_selected_local, mediaUri));
    }

    private void updateDecoderStatus() {
        if (decoderStatusText == null) {
            return;
        }

        String status = statsManager.formatDecoderStatus(
                decoderSelectionController.describeSelectedDecoderMode(),
                codecManager.getActiveDecoderSignature(),
                codecManager.getCurrentVideoDecoderName(),
                codecManager.getVideoDecoderInitializationDurationMs()
        );
        decoderStatusText.setText(status);
    }

    private void updateSourceProfile() {
        if (sourceProfileText == null) {
            return;
        }

        String url = mediaUrlInput.getText().toString().trim();
        Uri mediaUri = mediaProcessor.resolveUri(url);
        String profile = statsManager.formatSourceProfile(
                mediaProcessor.getCurrentSource(),
                mediaProcessor.getCurrentSourceMimeType(),
                mediaProcessor.getCurrentContentType(Util.inferContentType(mediaUri)),
                statsManager.getCurrentVideoFormatSummary(),
                statsManager.getCurrentVideoSizeSummary()
        );
        sourceProfileText.setText(profile);
    }

    private void updateRuntimeStats() {
        if (runtimeStatsText == null) {
            return;
        }

        if (!playerManager.isInitialized()) {
            runtimeStatsText.setText(R.string.runtime_stats_idle);
            return;
        }

        String basicStats = statsManager.formatRuntimeStats(
                playerManager.getPlaybackState(),
                playerManager.getPlayWhenReady(),
                playerManager.getCurrentPosition(),
                playerManager.getTotalBufferedDuration()
        );

        // 濡偓濞村妞傞梻瀛樺煈瀵倸鐖?
        long currentPlaybackPosition = playerManager.getCurrentPosition();
        detectTimestampAbnormalities(currentPlaybackPosition);

        androidx.media3.exoplayer.DecoderCounters videoCounters = playerManager.getVideoDecoderCounters();
        String detailedStats = statsManager.formatDetailedRuntimeStats(videoCounters);

        runtimeStatsText.setText(basicStats + "\n" + detailedStats);
    }

    private void startRuntimeStatsUpdates() {
        mainHandler.removeCallbacks(statsUpdateRunnable);
        mainHandler.post(statsUpdateRunnable);
    }

    private void stopRuntimeStatsUpdates() {
        mainHandler.removeCallbacks(statsUpdateRunnable);
    }

    private void releasePlayer() {
        playerManager.releasePlayer(true);
    }

    private void loadCodecCapabilities() {
        CodecCapabilitiesManager capabilitiesManager = new CodecCapabilitiesManager();
        codecCapabilitiesText.setText(R.string.codec_capabilities_loading);
        codecInfoExecutor.execute(() -> {
            final String report;
            try {
                report = capabilitiesManager.buildCodecCapabilitiesReport();
            } catch (RuntimeException e) {
                String message = e.getMessage();
                if (TextUtils.isEmpty(message)) {
                    message = e.getClass().getSimpleName();
                }
                final String errorMessage = getString(R.string.codec_capabilities_failed, message);
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        codecCapabilitiesText.setText(errorMessage);
                    }
                });
                return;
            }

            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) {
                    codecCapabilitiesText.setText(report);
                }
            });
        });
    }

    private void detectTimestampAbnormalities(long currentPlaybackPosition) {
        long currentTime = SystemClock.elapsedRealtime();

        if (lastPlaybackPosition >= 0) {
            if (currentPlaybackPosition < lastPlaybackPosition) {
                long timeSinceLastCheck = currentTime - lastTimestampCheckTime;
                if (timeSinceLastCheck > 1000) {
                    Log.e("MainActivity", "TIMESTAMP RETROGRADE DETECTED: "
                            + lastPlaybackPosition + " -> " + currentPlaybackPosition
                            + " in " + timeSinceLastCheck + "ms");

                    statusText.setText("Timestamp retrograde: video position moved back "
                            + (lastPlaybackPosition - currentPlaybackPosition) + "ms");
                }
            }

            long positionJump = currentPlaybackPosition - lastPlaybackPosition;
            if (positionJump > 10000) {
                Log.w("MainActivity", "TIMESTAMP JUMP DETECTED: " +
                      lastPlaybackPosition + " -> " + currentPlaybackPosition +
                      " (+" + positionJump + "ms)");
            }
        }

        lastPlaybackPosition = currentPlaybackPosition;
        lastTimestampCheckTime = currentTime;
    }
}

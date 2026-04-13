# Player Debug 改造记录

## 背景

这次改造目标是方便调试同一个播放器在不同媒体源、不同解码器策略下的行为，重点观察：

- 实际选择的 video decoder
- 首帧耗时
- 帧渲染、丢帧、跳帧、近似堆积趋势
- 播放源 MIME / 类型 / 视频格式
- app 进程 CPU 粗略占用

改造范围保持在 app 层，没有修改 `third_party/media3` 源码。

## 改动文件

- `app/src/main/java/com/example/player/MainActivity.java`
- `app/src/main/res/layout/activity_main.xml`
- `app/src/main/res/values/strings.xml`

## UI 改动

在播放器控制区下方新增三块调试区域。

### 解码器选择

新增两个 `Spinner`：

- `decoderModeSpinner`
  - `Default`
  - `Prefer software`
  - `Specific codec`
- `specificDecoderSpinner`
  - 枚举当前设备所有 video decoder
  - 仅在 `Specific codec` 模式下启用

新增 `decoderStatusText`，显示：

- 当前选择策略
- 当前生效策略签名
- 实际初始化的 decoder 名称
- decoder 初始化耗时
- fallback 状态

### Source Profile

新增 `sourceProfileText`，显示：

- source 地址
- 推断出的 MIME type
- Media3 content type，例如 HLS / DASH / Progressive
- video format：sample MIME、codecs、分辨率、帧率、码率
- surface video size

### Runtime Stats

新增 `runtimeStatsText`，每 500ms 刷新一次，显示：

- playback state
- playWhenReady
- position / buffered duration
- 首帧耗时
- dropped video frames 事件累计
- app CPU 粗略占用
- `DecoderCounters`
  - decoder init / release
  - queued input
  - rendered output
  - skipped output
  - dropped buffers
  - max consecutive drops
  - approximate backlog
  - average video frame processing offset

## 解码器选择实现

播放器创建从默认构造改为传入 `DefaultRenderersFactory`：

```java
DefaultRenderersFactory renderersFactory = new DefaultRenderersFactory(this)
        .setMediaCodecSelector(buildCodecSelector())
        .setEnableDecoderFallback(false);

player = new ExoPlayer.Builder(this, renderersFactory)
        .setMediaSourceFactory(mediaSourceFactory)
        .build();
```

`buildCodecSelector()` 根据 UI 选择返回不同策略：

- `Default`：使用 `MediaCodecSelector.DEFAULT`
- `Prefer software`：使用 `MediaCodecSelector.PREFER_SOFTWARE`
- `Specific codec`：先取默认 decoder 列表，再按 codec name 精确过滤

当用户修改 decoder 策略后点击播放，如果策略签名变化，会释放并重建播放器，保证新策略真正生效。

## 播放事件采集

新增 `AnalyticsListener` 采集播放过程中的关键事件：

- `onVideoDecoderInitialized`
  - 记录实际 decoder name
  - 记录初始化耗时
- `onVideoInputFormatChanged`
  - 记录视频 MIME、codecs、width、height、fps、bitrate
- `onRenderedFirstFrame`
  - 计算 `prepare()` 到首帧渲染的耗时
- `onDroppedVideoFrames`
  - 累计 dropped frame 事件
- `onVideoSizeChanged`
  - 记录输出视频尺寸

## Runtime Stats 采样

新增一个主线程 `Handler` 定时任务，每 500ms 刷新一次运行时状态。

使用 `player.getVideoDecoderCounters()` 读取 Media3 暴露的 decoder 计数器，并调用 `ensureUpdated()` 保证跨线程可见性。

当前 `approximate backlog` 的计算方式：

```java
queuedInputBufferCount
        - renderedOutputBufferCount
        - skippedOutputBufferCount
        - droppedBufferCount
```

这个值只能作为堆积趋势参考，不是 MediaCodec 内部队列的精确长度。

CPU 粗略占用使用：

```java
Process.getElapsedCpuTime()
SystemClock.elapsedRealtime()
Runtime.getRuntime().availableProcessors()
```

计算结果表示当前 app 进程相对整机 CPU 核心数的近似占用。

## 已知限制

- GPU utilization 没有在 app 内实现。Android 普通 app 很难稳定读取真实 GPU 占用，建议用 Perfetto、`dumpsys gfxinfo`、`dumpsys SurfaceFlinger` 外部采集。
- `approximate backlog` 不是底层 MediaCodec 队列长度。如果要精确帧堆积，需要继续修改 Media3 源码里的 `MediaCodecRenderer` 或相关 video renderer。
- `setEnableDecoderFallback(false)` 是为了 debug 时明确暴露指定 decoder 初始化失败，不自动切到其他 decoder。

## 验证命令

以下命令已通过：

```powershell
.\gradlew.bat assembleDebug
.\gradlew.bat :app:compileDebugJavaWithJavac --rerun-tasks
.\gradlew.bat :app:testDebugUnitTest
```

根任务 `.\gradlew.bat testDebugUnitTest` 未通过，原因是它会编译 `third_party/media3` 源码模块测试，当前工程缺少 Media3 测试依赖，例如 `androidx.media3.test.utils`，不属于本次 app 层改动引入的问题。


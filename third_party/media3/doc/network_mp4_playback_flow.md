# Media3 网络 MP4 播放链路笔记

这份文档聚焦普通网络 MP4，也就是通过 `http` / `https` 播放一个 `.mp4` 或 `video/mp4` 资源时，Media3 内部大致怎么从 URL 走到 demux、decode、render。

这里讨论的是 progressive MP4，不是 HLS / DASH / SmoothStreaming 这类 manifest 播放模型。

---

## 1. 总体链路

无论什么播放，核心都是下面几个大类：
mediaItem、mediaSource、dataSource、Extractor、SampleQueue、MediaCodecVideoRenderer、MediaCodec


普通网络 MP4 的主链路可以先记成：

```text
URL
-> MediaItem
-> DefaultMediaSourceFactory
-> ProgressiveMediaSource
-> ProgressiveMediaPeriod
-> DefaultDataSource / DefaultHttpDataSource
-> BundledExtractorsAdapter
-> FragmentedMp4Extractor 或 Mp4Extractor
-> SampleQueue
-> MediaCodecVideoRenderer / MediaCodecAudioRenderer
-> MediaCodec
-> Surface / AudioTrack
```

一句话概括：

Media3 不是先把整个 MP4 文件下载完再播放，而是把网络资源当作可按字节读取的输入流，先识别容器，再解析轨道和 sample，最后把压缩 sample 按轨道送给 renderer 和 decoder。

---

## 2. App 入口：URL 变成 MediaItem

在当前工程里，入口大致是：

```java
DefaultDataSource.Factory dataSourceFactory = new DefaultDataSource.Factory(this);
DefaultMediaSourceFactory mediaSourceFactory = new DefaultMediaSourceFactory(dataSourceFactory);
player = new ExoPlayer.Builder(this)
        .setMediaSourceFactory(mediaSourceFactory)
        .build();
```

用户输入 URL 后：

```java
MediaItem mediaItem = buildMediaItem(url);
player.setMediaItem(mediaItem);
player.setPlayWhenReady(autoPlay);
player.prepare();
```

对应文件：

- `app/src/main/java/com/example/player/MainActivity.java`

这里最重要的是 `MediaItem`。它携带：

- `uri`
- 可选的 `mimeType`
- DRM 配置
- subtitle 配置
- live 配置等

对普通 MP4 来说，通常关键就是 `uri` 和可选的 `mimeType`。

---

## 3. MediaSource 选择：为什么网络 MP4 会走 ProgressiveMediaSource

Media3 会通过 `DefaultMediaSourceFactory.createMediaSource(mediaItem)` 选择合适的 `MediaSource`。

核心源码：

- `third_party/media3/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/source/DefaultMediaSourceFactory.java`

关键逻辑是：

```java
int type =
    Util.inferContentTypeForUriAndMimeType(
        mediaItem.localConfiguration.uri,
        mediaItem.localConfiguration.mimeType);
```

如果是：

- `.m3u8` / `application/x-mpegURL`
  走 HLS
- `.mpd` / `application/dash+xml`
  走 DASH
- `.ism` / SmoothStreaming MIME
  走 SmoothStreaming
- 普通 `.mp4` / `video/mp4`
  通常走 `C.CONTENT_TYPE_OTHER`

`C.CONTENT_TYPE_OTHER` 会落到：

```java
new ProgressiveMediaSource.Factory(dataSourceFactory, extractorsFactory)
```

所以普通网络 MP4 的入口模型是 `ProgressiveMediaSource`。

注意这里的 `Progressive` 不是容器格式，也不是编码格式。它表示：

> 这个输入不是 HLS / DASH / SS / RTSP 这种专门播放模型，而是按普通连续字节流读取，再交给 extractor 做容器识别。

---

## 4. DataSource：HTTP 字节从哪里来

当前工程创建的是：

```java
new DefaultDataSource.Factory(this)
```

Media3 默认会把 HTTP / HTTPS 交给 `DefaultHttpDataSource`。

相关源码：

- `third_party/media3/libraries/datasource/src/main/java/androidx/media3/datasource/DefaultDataSource.java`
- `third_party/media3/libraries/datasource/src/main/java/androidx/media3/datasource/DefaultHttpDataSource.java`

`DefaultDataSource.open(dataSpec)` 会按 URI scheme 选择具体读取器：

```java
if (Util.isLocalFileUri(dataSpec.uri)) {
  dataSource = getFileDataSource();
} else if (SCHEME_CONTENT.equals(scheme)) {
  dataSource = getContentDataSource();
} else {
  dataSource = baseDataSource;
}
return dataSource.open(dataSpec);
```

HTTP / HTTPS 会走 `baseDataSource`，默认就是 `DefaultHttpDataSource`。

`DefaultHttpDataSource` 会基于 `DataSpec.position` 和 `DataSpec.length` 设置 Range 请求：

```java
String rangeHeader = buildRangeRequestHeader(position, length);
if (rangeHeader != null) {
  connection.setRequestProperty(HttpHeaders.RANGE, rangeHeader);
}
```

这对 MP4 很重要：

- MP4 seek 需要跳到指定字节位置读取 sample
- `moov` 如果在文件尾部，播放器可能需要跳读尾部信息
- sample table 会告诉播放器每个 sample 的 offset / size / timestamp
- 服务器支持 Range 时，播放和 seek 更自然
- 服务器不支持 Range 时，Media3 可能只能顺序读或手动 skip，体验会差很多

所以网络 MP4 的一个关键前提是：

> HTTP 服务最好支持 Range 请求。

---

## 5. ProgressiveMediaPeriod：加载线程和 extractor 的桥

`ProgressiveMediaSource.createPeriod()` 会创建 `ProgressiveMediaPeriod`。

相关源码：

- `third_party/media3/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/source/ProgressiveMediaSource.java`
- `third_party/media3/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/source/ProgressiveMediaPeriod.java`

核心创建逻辑：

```java
DataSource dataSource = dataSourceFactory.createDataSource();
return new ProgressiveMediaPeriod(
    localConfiguration.uri,
    dataSource,
    progressiveMediaExtractorFactory.createProgressiveMediaExtractor(getPlayerId()),
    ...
);
```

`ProgressiveMediaPeriod` 内部会创建 `ExtractingLoadable`，由 `Loader` 在后台线程里读数据：

```java
dataSpec = buildDataSpec(position, etag);
long length = dataSource.open(dataSpec);
...
progressiveMediaExtractor.init(
    extractorDataSource,
    uri,
    dataSource.getResponseHeaders(),
    position,
    length,
    extractorOutput);
```

之后循环调用：

```java
result = progressiveMediaExtractor.read(positionHolder);
```

所以这个类承担了几件事：

- 管理网络读取任务
- 打开 DataSource
- 初始化 extractor
- 接收 extractor 输出的 track / format / sample
- 创建和维护 `SampleQueue`
- 处理 seek、retry、loading 状态

---

## 6. Extractor 选择：sniff 识别 MP4 / fMP4

progressive 路径里，Media3 不只靠 URL 后缀识别容器，而是让 extractor 对字节流做 `sniff()`。

相关源码：

- `third_party/media3/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/source/BundledExtractorsAdapter.java`
- `third_party/media3/libraries/extractor/src/main/java/androidx/media3/extractor/DefaultExtractorsFactory.java`

`BundledExtractorsAdapter` 的核心逻辑：

```java
Extractor[] extractors = extractorsFactory.createExtractors(uri, responseHeaders);
for (Extractor extractor : extractors) {
  if (extractor.sniff(extractorInput)) {
    this.extractor = extractor;
    break;
  }
  extractorInput.resetPeekPosition();
}
```

如果所有 extractor 都认不出来，就抛：

```text
UnrecognizedInputFormatException
```

对 MP4，`DefaultExtractorsFactory` 会添加两个候选：

```java
new FragmentedMp4Extractor(...)
new Mp4Extractor(...)
```

顺序上通常先试 `FragmentedMp4Extractor`，再试 `Mp4Extractor`。

区别可以简单理解为：

| Extractor | 主要处理 |
| --- | --- |
| `Mp4Extractor` | 普通 unfragmented MP4，典型点播 `.mp4` |
| `FragmentedMp4Extractor` | fragmented MP4，常见于 fMP4 / CMAF / 某些分段或流式场景 |

普通 MP4 的 sniff：

```java
Sniffer.sniffUnfragmented(input, ...);
```

fragmented MP4 的 sniff：

```java
Sniffer.sniffFragmented(input);
```

---

## 7. MP4 demux：从 moov 到 Format 和 sample table

普通 MP4 的核心信息通常在 `moov` box 里。

相关源码：

- `third_party/media3/libraries/extractor/src/main/java/androidx/media3/extractor/mp4/Mp4Extractor.java`
- `third_party/media3/libraries/extractor/src/main/java/androidx/media3/extractor/mp4/BoxParser.java`
- `third_party/media3/libraries/extractor/src/main/java/androidx/media3/extractor/mp4/TrackSampleTable.java`

`Mp4Extractor` 读到 `moov` 后会调用：

```java
processMoovAtom(ContainerBox moov)
```

里面会解析所有 track：

```java
List<TrackSampleTable> trackSampleTables =
    parseTraks(...);
```

`BoxParser` 会沿着 MP4 的 box 结构往下读：

```text
moov
-> trak
-> mdia
-> minf
-> stbl
```

关键 box 包括：

| Box | 作用 |
| --- | --- |
| `stsd` | sample description，描述编码格式 |
| `stsz` / `stz2` | 每个 sample 的大小 |
| `stco` / `co64` | chunk 偏移 |
| `stsc` | sample 到 chunk 的映射 |
| `stts` | decode timestamp |
| `ctts` | composition timestamp offset |
| `stss` | sync sample，也就是关键帧索引 |

解码最关心的是 `Format`。

视频 H.264 会解析 `avcC`：

```java
AvcConfig avcConfig = AvcConfig.parse(parent);
initializationData = avcConfig.initializationData;
out.nalUnitLengthFieldLength = avcConfig.nalUnitLengthFieldLength;
```

视频 H.265 会解析 `hvcC`：

```java
HevcConfig hevcConfig = HevcConfig.parse(parent);
initializationData = hevcConfig.initializationData;
out.nalUnitLengthFieldLength = hevcConfig.nalUnitLengthFieldLength;
```

这些 `initializationData` 通常就是 decoder 初始化需要的：

- H.264 SPS / PPS
- H.265 VPS / SPS / PPS
- AAC AudioSpecificConfig
- Opus / FLAC / ALAC 等 codec-specific config

最后会构造类似这样的 `Format`：

```java
new Format.Builder()
    .setSampleMimeType(mimeType)
    .setCodecs(codecs)
    .setWidth(width)
    .setHeight(height)
    .setInitializationData(initializationData)
```

对 decoder 来说，最关键的不是“这是 MP4 文件”，而是：

- `Format.sampleMimeType`
- `Format.codecs`
- `Format.initializationData`
- 视频宽高、帧率、颜色信息
- 音频采样率、声道数
- DRM 信息

---

## 8. SampleQueue：demux 和 decode 的交界面

Extractor 不直接把数据塞进 `MediaCodec`。

在 progressive 路径里，中间有 `SampleQueue`。

相关源码：

- `third_party/media3/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/source/SampleQueue.java`
- `third_party/media3/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/source/ProgressiveMediaPeriod.java`

`ProgressiveMediaPeriod.track()` 会为每条轨道创建一个 `SampleQueue`：

```java
SampleQueue sampleQueue =
    SampleQueue.createWithDrm(allocator, drmSessionManager, drmEventDispatcher);
```

`SampleQueue` 接收三类核心数据：

```java
format(Format format)
sampleData(...)
sampleMetadata(...)
```

含义分别是：

| 方法 | 含义 |
| --- | --- |
| `format()` | 当前轨道的格式信息 |
| `sampleData()` | 压缩 sample 数据 |
| `sampleMetadata()` | 时间戳、flags、size、crypto 信息 |

后面 renderer 会通过 `SampleStream` 从 `SampleQueue` 读：

```java
read(formatHolder, buffer, readFlags, loadingFinished)
```

所以 demux 和 decode 的边界可以理解为：

```text
demux 输出:
  Format + compressed samples + sample metadata

decode 输入:
  Format + DecoderInputBuffer
```

---

## 9. MP4 NALU 格式转换：length prefix -> start code

MP4 里的 H.264 / H.265 NALU 通常是 length-prefixed 格式：

```text
[NAL length][NAL bytes][NAL length][NAL bytes]...
```

Android decoder 常见输入则需要 Annex-B 风格 start code：

```text
00 00 00 01 [NAL bytes] 00 00 00 01 [NAL bytes]...
```

所以 `Mp4Extractor` 读视频 sample 时会做转换：

```java
// NAL units are length delimited, but the decoder requires start code delimited units.
trackOutput.sampleData(nalStartCode, 4);
```

这一步很关键。

如果这个转换不正确，常见表现是：

- decoder configure 成功，但首帧不出
- `MediaCodec` 报 malformed bitstream
- 花屏、黑屏、解码错误

---

## 10. Renderer 和 MediaCodec：根据 Format 选 decoder

默认 renderer 来自 `DefaultRenderersFactory`。

相关源码：

- `third_party/media3/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/DefaultRenderersFactory.java`
- `third_party/media3/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/video/MediaCodecVideoRenderer.java`
- `third_party/media3/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/audio/MediaCodecAudioRenderer.java`
- `third_party/media3/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/mediacodec/MediaCodecRenderer.java`
- `third_party/media3/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/mediacodec/MediaCodecSelector.java`
- `third_party/media3/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/mediacodec/MediaCodecUtil.java`

视频 renderer 创建逻辑：

```java
new MediaCodecVideoRenderer.Builder(context)
    .setMediaCodecSelector(mediaCodecSelector)
    .setEnableDecoderFallback(enableDecoderFallback)
```

`MediaCodecVideoRenderer.supportsFormat()` 会先看：

```java
String mimeType = format.sampleMimeType;
if (!MimeTypes.isVideo(mimeType)) {
  return FORMAT_UNSUPPORTED_TYPE;
}
```

然后查询 decoder：

```java
getDecoderInfos(
    context,
    mediaCodecSelector,
    format,
    requiresSecureDecryption,
    false);
```

默认 selector 是：

```java
MediaCodecSelector.DEFAULT = MediaCodecUtil::getDecoderInfos;
```

`MediaCodecUtil.getDecoderInfos()` 本质上会查系统 codec 列表，并按：

- mime type
- secure decoder
- tunneling decoder
- profile / level
- resolution
- device workaround

等条件筛选和排序。

如果是 DRM 内容，`MediaCodecRenderer` 还会判断是否必须 secure decoder：

```java
codecDrmSession.requiresSecureDecoder(inputFormat.sampleMimeType)
```

普通网络 MP4 通常不需要 secure decoder，所以大概率会选普通硬解，比如：

- `c2.*.avc.decoder`
- `c2.*.hevc.decoder`
- `OMX.*.AVC.decoder`
- `OMX.*.HEVC.decoder`

具体名字取决于设备。

---

## 11. 真正喂 decoder：Renderer 从 SampleQueue 读 sample

`MediaCodecRenderer` 初始化 codec 后，会不断尝试给 codec 输入 buffer：

```java
feedInputBuffer()
```

核心读取逻辑：

```java
FormatHolder formatHolder = getFormatHolder();
readSource(formatHolder, buffer, 0);
```

可能读到三种结果：

| 结果 | 含义 |
| --- | --- |
| `RESULT_FORMAT_READ` | 读到新的 `Format`，可能需要初始化或重配 decoder |
| `RESULT_BUFFER_READ` | 读到一个压缩 sample，准备送入 decoder |
| `RESULT_NOTHING_READ` | 当前还没数据，继续 buffering |

视频输出 buffer 最后由 `MediaCodecVideoRenderer.processOutputBuffer()` 处理，根据时间戳决定：

- 立即渲染
- 等待合适时间渲染
- 丢帧
- 跳过 decode-only buffer

最终输出到 Surface。

音频类似，只是输出走 audio sink / AudioTrack。

---

## 12. 普通 MP4 和 fragmented MP4 的差别

普通 MP4 更依赖完整 sample table。

典型结构：

```text
ftyp
moov
mdat
```

或：

```text
ftyp
mdat
moov
```

如果 `moov` 在前面，通常可以更快起播。

如果 `moov` 在尾部：

- 本地文件没太大问题
- 网络播放需要 Range 支持
- 不支持 Range 时，可能要读很多数据才能拿到 track 信息

fragmented MP4 更像：

```text
ftyp
moov
moof
mdat
moof
mdat
...
```

`FragmentedMp4Extractor` 会解析：

- `moov` 里的 track 声明
- `moof` / `traf` / `trun` 里的 fragment sample 信息
- 可能的 cenc 加密信息

它更适合分段式、流式、CMAF 类内容。

---

## 13. 常见问题定位

### 13.1 认不出输入

常见异常：

```text
UnrecognizedInputFormatException
```

优先看：

- URL 返回的到底是不是 MP4 字节
- 是否返回了 HTML 错误页
- 是否需要鉴权 token / header
- `Content-Type` 是否异常
- extractor sniff 是否失败
- URL 是否其实是 HLS / DASH manifest

### 13.2 能识别 MP4，但不能解码

优先看 `Format`：

- `sampleMimeType` 是否正确，比如 `video/avc` / `video/hevc`
- `initializationData` 是否有 SPS/PPS/VPS
- width / height 是否合理
- profile / level 是否超过设备能力
- 是否误走 secure decoder

### 13.3 黑屏但有声音

可能原因：

- 视频轨 Format 异常
- 视频 decoder 初始化失败
- H.264 / H.265 NALU 转换问题
- profile / level / 分辨率设备不支持
- Surface 生命周期问题
- 只选中了音频轨

### 13.4 起播慢

优先看：

- `moov` 是否在文件尾部
- 服务器是否支持 Range
- 首次请求是否被重定向很多次
- 网络带宽和 read timeout
- MP4 sample table 是否很大

### 13.5 seek 慢或失败

优先看：

- HTTP Range 是否支持
- `SeekMap` 是否 seekable
- `stss` 关键帧表是否正常
- seek 目标附近是否有关键帧
- 服务器对 Range 请求是否返回 `206 Partial Content`

---

## 14. 最小心智模型

如果只记一张图，可以记这个：

```text
MediaItem.uri
  |
  v
DefaultMediaSourceFactory
  |
  v
ProgressiveMediaSource
  |
  v
DefaultHttpDataSource 读取 HTTP 字节
  |
  v
BundledExtractorsAdapter sniff
  |
  v
Mp4Extractor / FragmentedMp4Extractor
  |
  v
BoxParser 解析 moov/trak/stbl/stsd
  |
  v
Format + SampleQueue
  |
  v
MediaCodecRenderer
  |
  v
MediaCodec decoder
```

最核心的判断点是：

```text
容器是否识别成功？
轨道是否解析成功？
Format 是否完整？
sample 是否按正确时间戳和格式输出？
设备是否有匹配 decoder？
```

这条链路里，demux 侧最终交给 decode 侧的不是“MP4 文件”，而是：

```text
每条轨道的 Format
+ 按时间戳排列的压缩 sample
+ keyframe / EOS / crypto 等 sample metadata
```

也就是：

> MP4 是输入容器，Format 和 SampleQueue 才是 decoder 真正消费的接口。

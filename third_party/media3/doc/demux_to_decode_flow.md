# Media3: 从 Demux 到 Decode 的流程

这份文档整理的是 Media3 里从 `setMediaItem()` 到真正创建解码器之前的主链路。

## 1. 先对齐音视频层级和 Media3 类

如果从音视频开发的视角看，这条链路更适合先按“媒体本身的层级”来理解，再映射到 Media3。

### 1.1 媒体层级 -> Media3 映射

可以先对照下面这张表：

| 音视频层级 | 典型例子 | Media3 里更接近的对象 | 它解决什么问题 |
| --- | --- | --- | --- |
| 播放入口 / 会话层 | `HLS`、`DASH`、`RTSP` | `MediaSource` | 播放器该按什么模型组织这个输入 |
| 传输取流层 | `file`、`http`、`rtmp`、`udp` | `DataSource` | 字节流从哪里来、怎么读 |
| 封装 / 容器层 | `MP4`、`TS`、`WebM`、`FLV` | `Extractor` | 怎么 demux，里面有哪些 track |
| 轨道格式层 | 视频轨、音频轨、字幕轨 | `Format` | 这条 track 的元信息是什么 |
| 压缩码流层 | `H.264`、`HEVC`、`AAC`、`Opus`、`WebVTT` | `Format.sampleMimeType` | 这条 track 的 sample 属于什么编码/文本格式 |
| 解码器层 | `MediaCodec` decoder | `Renderer` + `MediaCodec` | 选哪个 decoder，怎么喂 sample |

先记住一个核心点：

`MediaSource` 对应的是“播放入口模型”，不是容器层；  
`DataSource` 对应的是“取流方式”，不是 demux 层；  
`Extractor` 才是最贴近你熟悉的 demux / 容器识别那一层。

### 1.2 MIME 在这些层里分别代表什么

`MIME` 在 Media3/Android 里不是一个只属于某一层的概念，而是跨层复用的“类型标签”。

在不同层里，它可能代表完全不同的东西：

- `application/dash+xml`
  更接近播放入口层，表示这是 DASH manifest
- `application/x-mpegURL`
  更接近播放入口层，表示这是 HLS 播放列表
- `video/mp4`
  更接近容器层，表示这是 MP4 封装
- `video/avc`
  更接近码流层，表示视频 sample 是 AVC/H.264
- `audio/mp4a-latm`
  更接近码流层，表示音频 sample 是 AAC
- `text/vtt`
  更接近字幕轨格式层

所以在播放器里，`MIME` 不是“封装层的别名”，而是一个跨层通用标签。

对这条链路最重要的是区分两类：

- `MediaItem.mimeType`
  偏入口层提示，帮助 `DefaultMediaSourceFactory` 选择 `MediaSource`
- `Format.sampleMimeType`
  偏轨道/码流层提示，帮助 renderer 选择 decoder

### 1.3 Progressive 到底落在哪一层

`Progressive` 落在“播放入口 / 会话层”，也就是 `MediaSource` 这一层。

它的含义不是：

- 某种传输协议
- 某种容器
- 某种编码

它真正表达的是：

“这个输入不按 `HLS / DASH / SS / RTSP` 这类专门播放模型处理，而是按普通连续字节流来处理。”

一旦走到 `ProgressiveMediaSource`，后面的工作才继续分层：

- `DataSource` 去把字节流读出来
- `Extractor` 去识别容器或裸流
- `Format` 描述各条 track
- `sampleMimeType` 驱动 decoder 选择

所以从音视频链路的角度看，`Progressive` 更像是：

“demux 之前的一种播放器入口策略”，而不是媒体格式本身的一层。

## 2. 入口分流

典型流程是：

1. App 调用 `player.setMediaItem(mediaItem)`。
2. App 调用 `player.prepare()`。
3. `ExoPlayer` 通过当前配置的 `MediaSource.Factory` 创建 `MediaSource`。

如果使用的是 `DefaultMediaSourceFactory`，Media3 会先根据 `MediaItem` 的 `Uri` 和可选 `mimeType` 选择一条 `MediaSource` 路径。

- `DASH` -> `DashMediaSource`
- `HLS` -> `HlsMediaSource`
- `SmoothStreaming` -> `SsMediaSource`
- `RTSP` -> `RtspMediaSource`
- `OTHER` -> `ProgressiveMediaSource`

这里的重点不是“严格按网络协议分类”，而是“播放器该采用哪种播放模型”。

- `DASH / HLS / SmoothStreaming / RTSP` 有专门 `MediaSource`，因为它们带有 manifest、分片调度、live 窗口或会话控制等专门语义
- 其他很多输入即使底层传输方式不同，也可能统一走 `ProgressiveMediaSource`
- 例如 `RTMP` 在 Media3 里主要体现为 `DataSource` 扩展，而不是单独的 `MediaSource`

## 3. ProgressiveMediaSource 的创建

`ProgressiveMediaSource.Factory` 会创建 `ProgressiveMediaSource`，而播放器真正需要可播放 period 时，会继续创建 `ProgressiveMediaPeriod`。

这一步 source 已经知道：

- 目标 `Uri`
- `DataSource`
- DRM session 处理
- 加载失败策略
- extractor 工厂

但它还不知道具体容器格式。

## 4. Demux / Sniff

`ProgressiveMediaPeriod` 打开 `DataSource` 后，会交给 `ProgressiveMediaExtractor`。

默认实现会走 `BundledExtractorsAdapter`，它的逻辑是：

1. 创建一组候选 `Extractor`。
2. 对每个 `Extractor` 调用 `sniff()`。
3. 选中第一个返回 `true` 的 extractor。
4. 如果都不匹配，就抛 `UnrecognizedInputFormatException`。

这就是 progressive 路径里最关键的兜底机制。

这里可以顺手记一个容易混淆的点：

- `HLS / DASH / RTSP` 不一定走本地 `Extractor.sniff()` 这条路
- 但它们在进入 renderer 之前，最终也要收敛成“按轨道组织的 sample + `Format`”这类统一下游接口

也就是说，source 层的分流方式可以不同，但 demux 之后交给 decode 的抽象会尽量统一。

## 5. 轨道发现

选中 extractor 之后，它会开始读取容器并通过 `ExtractorOutput` 暴露轨道。

每条轨道通常会经历：

- `ExtractorOutput.track(...)` 拿到 `TrackOutput`
- `TrackOutput.format(format)` 上报编码和轨道元数据
- `TrackOutput.sampleData(...)` / `sampleMetadata(...)` 推送压缩后的 sample

这里最重要的输出是 `Format`。

`Format` 通常会带着：

- `sampleMimeType`，例如 `video/avc`、`video/hevc`、`audio/mp4a-latm`
- codec-specific initialization data
- `width` / `height`
- `sampleRate` / `channelCount`
- DRM 信息

它就是“封装层 -> 解码器选择”的桥梁。

## 6. SampleQueue

在 progressive 管线里，轨道数据会先进入 `SampleQueue`。

`SampleQueue` 保存：

- 最新的上游 `Format`
- 压缩 sample
- 时间戳
- keyframe 和 EOS 标记

后面 renderer 会通过 `SampleStream` 从 `SampleQueue` 里读取数据。

## 7. 选轨

period 准备完成后，`TrackSelector` 会决定哪些轨道应该播放。

renderer 会检查每个可用的 `Format`，判断自己是否支持。

这一步会把音频轨、视频轨映射到真正的 renderer。

这一步为什么重要：

- decoder 不是在“看到容器”时选的
- 而是在“某条具体 track 被选中，且其 `Format` 已知”之后才选

所以 decoder 决策依赖的是“选中的轨道格式”，而不是“原始输入大概像什么”。

## 8. 解码器初始化

当 renderer 收到选中的 `Format` 后，就开始初始化 codec。

常见流程是：

1. Renderer 从 `FormatHolder` 里拿到 `Format`。
2. `MediaCodecRenderer` 发现输入格式变化。
3. 它使用 `Format.sampleMimeType` 查询候选 decoder。
4. `MediaCodecUtil` / `MediaCodecSelector` 返回匹配的解码器列表。
5. Renderer 尝试初始化一个 `MediaCodec`。

如果启用了 decoder fallback，Media3 可以在第一个 codec 初始化失败时继续尝试下一个。

### 8.1 decoder 选择时真正参与决策的条件

`Format.sampleMimeType` 很重要，但通常不是唯一条件。

实际筛选时通常还会一起看：

- 是否要求 `secure decoder`
- 是否要求 `tunneling decoder`
- 当前 `Format` 的 profile / level / 分辨率 / 采样率 / 声道数等是否被支持
- 平台返回的 codec 优先级

所以经常会出现这种情况：

- mime 对了
- 但 decoder 仍然不能用

根因往往不是“没这个 codec”，而是“这个具体 `Format` 超出了它的能力范围”。

### 8.2 `secure` 在链路里是怎么进入选择条件的

`secure` 不是一种新的编码格式，而是 decoder 选择时附带的约束条件。

当轨道携带 DRM 相关信息，并且 DRM session 要求 secure path 时：

- renderer 查询 decoder 时会带上“需要 secure decoder”这个条件
- 候选列表就会优先落到 `.secure` 变体

所以从链路上看：

- `sampleMimeType` 决定大类
- DRM / secure 要求进一步收紧候选集
- 最终还要再过一遍 `Format` 能力匹配检查

## 9. 兜底层次

这里其实有三层不同的兜底：

1. `MediaSource` 选择兜底
   - 依赖 URI 和显式 MIME type。
   - 主要决定走 DASH / HLS / SS / RTSP / Progressive 哪条 source 路径。
   - 这一步更像“播放入口模型选择”，不应简单理解成“传输协议层分类”。

2. 容器 sniff 兜底
   - 发生在 progressive 播放内部。
   - 通过 `sniff()` 选择 extractor。

3. 解码器兜底
   - 在 `Format.sampleMimeType` 已知之后发生。
   - 用来为同一种媒体类型选择具体 codec。

## 10. 一句话模型

简化成一条线就是：

`MediaItem -> MediaSource -> ProgressiveMediaPeriod -> Extractor sniff -> Format -> SampleQueue -> TrackSelection -> MediaCodecRenderer -> MediaCodec`

记住这三个判断点就够了：

- `URI / MIME` 决定高层 source 路径
- `Extractor.sniff()` 决定容器
- `Format.sampleMimeType` 决定 codec 家族

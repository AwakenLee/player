# Media3 Demux / Decode 底层笔记（以 vivo V2509A 为例）

这份文档不再重复“从上层到 decode”的完整主链路，那部分已经在 `demux_to_decode_flow.md` 里单独展开。

这里聚焦两件事：

1. demuxer 真正需要向 decoder 提供哪些关键信息。
2. 结合这台 vivo 设备实际枚举出的 codec 能力，看 decoder 侧有哪些特性和设备差异。

---

## 1. Demux 侧真正重要的输出

从 demuxer 视角，最重要的不是“上层怎么一路走下来”，而是最终有没有把 decoder 真正需要的信息产出来。

对 decoder 最关键的输出是 `Format`，尤其是：

- `sampleMimeType`
- codec init data，例如 SPS/PPS/VPS、`AudioSpecificConfig`
- 视频宽高、帧率线索
- 音频采样率、声道数
- 可选 DRM 信息

其中最关键的桥梁是：

- `sampleMimeType` 决定 decoder 家族
- init data 决定 decoder 能不能正确 `configure`

所以对 demux 问题，更值得关心的是：

- 容器有没有被正确识别
- 轨道有没有被正确发现
- `Format` 有没有完整
- 压缩 sample 和时间戳有没有按正确语义输出

### 1.1 Progressive 场景下 demuxer 的关键特征

在 progressive 路径里，容器识别不是靠文件后缀硬编码，而是靠 extractor 对字节流做 `sniff()`。

默认实现通常是 `BundledExtractorsAdapter`：

1. 准备一组候选 `Extractor`
2. 逐个调用 `sniff()`
3. 选择第一个返回 `true` 的 extractor
4. 用选中的 extractor 持续 demux 并产出轨道数据

这里真正体现 demuxer 特性的点是：

- 它能不能从字节流里认出容器
- 它能不能从容器里提取出正确的 track 信息
- 它能不能生成 decoder 足够使用的 `Format`

### 1.2 `SampleQueue` 对 demux / decode 交界面的意义

extractor 并不是直接把压缩数据塞进 codec。

中间还有 `SampleQueue` 作为 demux 和 decode 之间的缓冲与接口层。它缓存：

- 当前轨道的 `Format`
- 压缩 sample
- 时间戳
- keyframe / EOS / crypto 等元信息

所以从交界面看，demux 侧最终交出去的不是“容器文件”，而是“按轨道整理好的压缩样本流 + 对应 `Format`”。

---

## 2. Decoder 侧真正看的是什么

decoder 选择不是只看一个 mime 字符串，而是看一组能力匹配条件。

Media3/ExoPlayer 最终会基于这些条件去筛 decoder：

- `sampleMimeType`
- 是否要求 `secure decoder`
- 是否要求 `tunneling decoder`
- 当前 `Format` 是否被该 decoder 真正支持
- 平台给出的 codec 列表优先级

默认入口是 `MediaCodecSelector.DEFAULT`，本质上就是调用 `MediaCodecUtil.getDecoderInfos(...)`。

对 decoder 来说，真正重要的是“能力匹配”，不是名字好不好看：

- 这个 mime 有没有可用 decoder
- 目标 profile/level 是否支持
- 目标分辨率/帧率/码率是否支持
- 是否需要 secure path
- 是否需要 tunneling

### 2.1 `secure` / `tunneling` / `lowlatency` 的真实含义

#### 普通 decoder

例如：

- `c2.mtk.hevc.decoder`
- `c2.mtk.avc.decoder`

它们是常规明文路径 decoder，用于普通本地/网络视频播放。

#### `secure` decoder

例如：

- `c2.mtk.hevc.decoder.secure`
- `c2.mtk.avc.decoder.secure`

它们不是“更强的普通解码器”，而是：

- 给 DRM/加密内容使用
- 要求 secure decode path
- 解密后的内容不能以普通方式暴露给 app

通常只有在 DRM session 指出“必须 secure”时才会选。

#### `tunneling` decoder

它和 `secure` 是另一条维度，不是一个意思。

- `tunneling` 是音视频直通/隧道播放能力
- 常用于特定硬件直通优化路径
- 一般不是普通 app 默认使用

#### `lowlatency` decoder

例如：

- `c2.mtk.hevc.decoder.lowlatency`
- `c2.mtk.avc.decoder.lowlatency`

它通常是厂商额外暴露的低时延变体：

- 更适合 RTC、云游戏、低时延直播、预览
- 目标是降低 decode pipeline latency
- 不保证是普通点播场景的默认最优选择

它不是 Media3 默认显式筛选的标准 feature，更多是厂商通过 codec 名称和能力集来表达差异。

### 2.2 alias 为什么看起来也重复

你会同时看到：

- `c2.mtk.avc.decoder`
- `OMX.MTK.VIDEO.DECODER.AVC`

这通常不是两套完全不同的硬件，而是：

- `c2.*`：Codec2 体系命名
- `OMX.*`：OpenMAX 体系命名

系统全量枚举时会一起出现，但 Media3 实际查询时会跳过 alias，尽量只保留 canonical 版本。

所以“页面上看起来很多重复”并不意味着播放器真的会一个个都拿来试。

---

## 5. 以这台 vivo V2509A 为例的 demux / decoder 观察

以下内容来自当前工程首页对设备 `MediaCodecList` 的实际枚举结果。

### 5.1 总体画像

这台设备共枚举到：

- `131` 个 codec
- `103` 个 decoder
- `28` 个 encoder

从命名看，厂商栈主要是：

- `c2.mtk.*`
- `c2.vivo.*`
- `c2.android.*`
- `OMX.*`

可以粗略理解为：

- `c2.mtk.*`：MTK 硬件路径主力
- `c2.vivo.*`：vivo 自带软件/扩展 codec
- `c2.android.*`：AOSP/系统软件 codec
- `OMX.*`：兼容/别名层

### 5.2 这台机子的视频 decoder 侧重点

主流视频硬解能力是完整的，至少包括：

- `AVC / H.264`
- `HEVC / H.265`
- `VP9`
- `AV1`

并且常见都能看到：

- 普通版 decoder
- `secure` 版 decoder
- 某些格式还有 `lowlatency` 版

例如 `HEVC` 和 `AVC` 都出现了：

- 普通版
- `lowlatency`
- `secure`

这说明设备厂商在视频硬解上至少区分了：

- 普通点播路径
- 低时延路径
- 受保护输出路径

### 5.3 `secure` 在这台机子上的实际意义

以 `HEVC` 为例：

- `c2.mtk.hevc.decoder`
- `c2.mtk.hevc.decoder.lowlatency`
- `c2.mtk.hevc.decoder.secure`

这三者最重要的区别不是“都能解 HEVC，只是快慢不同”，而是用途不同：

- 普通版：默认明文播放
- `lowlatency`：偏低时延
- `secure`：偏 DRM/受保护路径

所以如果播放的是普通本地 MP4、普通 HLS、普通 DASH：

- 大概率走普通版

如果是 Widevine L1 之类的 secure 路径内容：

- 会优先找 `secure` 版

### 5.4 这台机子为什么会出现很多 `vivo` 音频 decoder

你这台机子除了常见音频 codec，还枚举到了大量扩展 decoder，例如：

- `APE`
- `ALAC`
- `WMA`
- `RA`
- `DSD`
- `ADPCM`

这说明：

- 设备厂商在音频兼容上做了额外增强
- 某些格式并不依赖 AOSP 默认 codec，而是通过 vivo 自带实现提供

对 demux 来说，这意味着：

- extractor 只要能把容器拆开并正确产出 `Format.sampleMimeType`
- 后续就有机会落到这些厂商扩展 decoder 上

### 5.5 这台机子上一个实际踩到的坑

在首页打印能力时，曾经遇到：

- `Attempt to get length of null array`

根因不是 codec 不支持，而是某些 `AudioCapabilities`：

- `getSupportedSampleRates()` 返回 `null`
- 但 `getSupportedSampleRateRanges()` 是有值的

这说明在设备枚举层，不能假设“所有音频 codec 都一定返回离散采样率数组”。

对底层兼容性来说，这个例子很典型：

- 平台接口给你的不一定是单一表达方式
- 有的设备返回精确枚举
- 有的设备返回范围

上层做能力探测时必须做空值和多分支处理。

---

## 6. 对 demux / decode 问题排查时，建议优先看什么

### 6.1 如果怀疑是 demux 问题

先看：

- 走的是哪条 `MediaSource`
- progressive 场景下最终选中了哪个 extractor
- extractor 是否正确上报了 `Format.sampleMimeType`
- 是否抛了 `UnrecognizedInputFormatException`

常见表现：

- 根本认不出容器
- 轨道数不对
- `Format` 缺少关键 init data

### 6.2 如果怀疑是 decode 问题

再看：

- `Format.sampleMimeType`
- DRM 是否要求 secure decoder
- 最终初始化的是哪个 codec name
- 失败的是“找不到 decoder”还是“codec configure/init 失败”

常见表现：

- mime 对了但 profile/level 不支持
- secure 内容误走普通 decoder
- 平台优先选中的厂商 codec 有兼容性问题

### 6.3 如果看到很多“重复 codec”

不要先把它理解成 bug。

先判断它属于哪种重复：

1. 普通版 / secure 版 / lowlatency 版
2. C2 名称 / OMX 名称的 alias
3. 同 mime 但 feature 集不同的实现

真正要看的不是名字数量，而是：

- Media3 最后选中了哪个
- 为什么选中它
- 它是否真的支持当前 `Format`

---

## 7. 一页纸结论

对这条链路，可以这样记：

### Demux 侧

- `MediaSource` 负责协议/播放模型
- `Extractor.sniff()` 负责 progressive 容器识别
- `Format` 是 demux 向 decode 传递关键信息的桥

### Decode 侧

- `sampleMimeType` 决定 decoder 家族
- `secure` / `tunneling` 是标准筛选维度
- `lowlatency` 更多是厂商扩展变体
- 实际优先级一般由平台 + Media3 共同决定

### 这台 vivo 设备

- 视频硬解能力完整，`AVC / HEVC / VP9 / AV1` 都具备
- `secure` 变体齐全，说明 DRM 路径准备充分
- `lowlatency` 变体存在，说明厂商对低时延场景做了专门优化
- 音频扩展格式很多，vivo 自带 codec 比较丰富
- 做设备能力探测时不能假设所有 capability 接口都返回同一种数据形态

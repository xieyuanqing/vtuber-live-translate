# 流式翻译服务接入边界

当前版本：2.8.0 / 41，本地内测。

## 现在如何分工

`LiveTranslationProvider` 集中服务能力、设置字段说明、独立凭据存取、握手测试、启动配置冻结和客户端创建。设置下拉直接来自服务列表；当前顺序为默认 **Gemini 4**（`models/gemini-4-live-translate`，TEXT 模态），其次 **千问 3.8**（`qwen3.8-livetranslate-flash-realtime`）。

`LiveTranslationClient` 是音频管线实际使用的接口：`start()`、`feedChunk(ByteArray)`、`stop()`，以及状态、原文、译文、输出结束回调。输入是 PCM16 little-endian / 16 kHz / mono，每块 100 ms。具体服务如果需要不同格式，应在对应客户端内转换，不改麦克风与内录权限流程。

`CaptureService` 管采集、字幕与历史，通过所选服务的工厂创建客户端，不解释供应商 WebSocket 消息。客户端负责各自的鉴权、建连、队列、协议事件、重连和主动轮换。

## 配置与冻结

- Gemini：Base URL + 一把或多把 API Key，以及同语种复述与轮换参数。
- 千问：业务空间域名 + 一把 API Key，120 秒轮换。
- 各自使用原有独立设置键与 Android Keystore。切换前保存当前字段，随后加载另一个服务的配置。
- 新安装默认 Gemini 4（`LIVE_GEMINI`）；已有明确选择保留。空 Key 不会加密写入，避免真机产生非空密文。
- `SessionCoordinator` 在权限流程前冻结 provider、endpoint、Key 密文、语言、场景、完整 prompt、实际 setup、词对和断句参数。Bundle 与 Service Intent 只带凭据密文；重连沿用冻结内容。
- 背景分析文字服务独立选择，不把千问实时 Key 自动用于其他文字端点。

## 千问本场辅助资料

千问实时请求只发送目标语言及支持的 `translation.corpus.phrases`，不发送自由文本场景或背景。

主页本场输入支持明确的词对，每行 `原词 = 译词`，最多 12 对，每侧最多 80 字符。普通文字不推测为词对。AI 整理结果包含背景与词对，先预览，确认后追加到当前模式的输入框；已有手写内容和已有译名保留，可撤销。没有另建术语库，不写入场景库。

主页按能力显示自动源语言、不可用的语言交换与不支持的目标语言。切换服务不会覆盖原语言草稿，回到 Gemini 可恢复原源语言。

千问按协议标识去重，保留自然复读；计划轮换先发 `session.finish`，继续收尾句，收到 `session.finished` 或关闭后换连接，最长等 3 秒。采集队列仍为 200 块，异常重连仍回填约 1 秒。

协议依据：[阿里云客户端事件](https://help.aliyun.com/zh/model-studio/live-translator-client-events)、[服务端事件](https://help.aliyun.com/zh/model-studio/live-translator-server-events)。3.8 处理 `input_audio_transcription.delta`；其他型号的 `text/stash` 事件没有冒充为已接入能力。

## 以后接微软、豆包

1. 新增实现 `LiveTranslationClient` 的客户端，按真实供应商协议处理音频和输出完成事件。认证、连接寿命与失败策略归该客户端。
2. 在 `LiveTranslationProvider` 注册服务，填写真实能力、配置提示、设置存取、握手测试、冻结 setup 与客户端工厂。
3. 在 `SettingsStore` 添加该服务实际需要的独立配置；凭据继续加密。若有 region、App ID 等新字段，再增加确实需要的 UI，不预建占位字段。
4. 用模拟服务端覆盖鉴权、音频握手、流式输出、尾句、重连和旧回调失效，再做真实手机音频及供应商联调。

不预装供应商 SDK，不展示未接入服务，不把不同流式协议当成 OpenAI 文本接口。文字服务兼容性与实时音频协议是两条独立边界。

## 验证边界

单测与模拟器可以验证存取、能力展示、协议消息和会话竞态。设置里的连接测试仅检查握手，不发送音频。真实手机麦克风/内录、百炼账号与长时间翻译质量需单独实测；本地 APK 不代表已发布 GitHub Release。

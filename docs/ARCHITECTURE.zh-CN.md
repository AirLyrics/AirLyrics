# 项目架构

[English](ARCHITECTURE.md) · [简体中文](ARCHITECTURE.zh-CN.md)

Android 应用以 Kotlin 编写，通过 JNI 调用 Rust 核心查询、解析和匹配歌词。 [Rust 核心](../lyrics-core/)

Android 模块的构建和检查命令见[贡献指南](CONTRIBUTING.zh-CN.md#提交-pr-前)。

## Android 主要职责

| 包 | 职责 |
| --- | --- |
| `app` | 依赖组装、生命周期、ViewModel 和用户操作协调 |
| `ui` | 页面、组件及面向界面的接口 |
| `media` | 媒体会话监听、播放器选择和播放状态 |
| `lyrics` | 歌词查询、导入、解析和存储 |
| `floating` | 前台服务、悬浮窗控制和歌词渲染 |
| `settings` / `displayscope` | 设置持久化 / 按应用控制显示范围 |
| `core` / `design` / `feedback` / `i18n` | 共享模型、设计参数、反馈契约和本地化 |

## 运行流程

```text
音乐应用 → media → 主界面 / FloatingLyricsService
                        → LyricsRepository → 本地存储 / JNI → Rust 歌词源
                        → FloatingLyricsRenderer → 悬浮窗
```

主界面处理用户操作，悬浮服务跟随所选播放器更新歌词。AirLyrics 丢弃过期的媒体快照和查询结果，手动搜索进行时优先采用手动结果。

导入、编辑或删除歌词后，`LyricsChangedBroadcast` 通知界面和悬浮服务刷新。跨组件使用的 action 和 extra 由专用广播或命令对象定义。

`app/update/` 查询带有 `v<version>` 标签的 GitHub 正式发布，验证对应的 `AirLyrics-v<version>.apk` 后交给 Android 安装器。「关于」页面通过 `AppUpdateUi` 获取版本信息及更新操作。

## 包边界

下表由 `scripts/architecture/policy.json` 生成，列出允许的依赖。

<!-- architecture-policy:start -->
```text
core         -> (none)
design       -> core.model
displayscope -> (none)
feedback     -> (none)
settings     -> core.model, core.prefs, core.color
lyrics       -> core, apple
i18n         -> core.model, core.prefs
i18n.lyrics  -> lyrics.LyricsLookupErrorType, lyrics.LyricsLookupException, lyrics.storage.LyricsStorage
media        -> core.model, core.prefs, i18n.LocalizedServiceContext
ui           -> core.model, core.color, core.text, design, feedback.AirFeedback, i18n, apple
floating     -> core, design, displayscope, feedback, i18n, i18n.lyrics, lyrics, media, settings
app          -> core, design, displayscope, feedback, i18n, i18n.lyrics, lyrics, media, settings, floating, ui, apple
apple        -> (none)
benchmark    -> core.model.SongIdentity, lyrics.importer.BatchLyricsMatcher, lyrics.parser.LrcLine, lyrics.parser.LrcParser, lyrics.providers.LyricsNativeCancellation, lyrics.providers.LyricsNativeLibrary
```
<!-- architecture-policy:end -->

应用层通过面向界面的接口组装功能。

使用 JDK 17 和 Python 3.10+ 运行 `./scripts/check_architecture_boundaries.sh`，检查源码、JVM 依赖和规则。仅检查源码时加上 `--source-only`。添加包或允许新依赖时，在规则中记录原因，再运行脚本并加上 `--update-docs`，生成中英文表格。反射、原生代码和外部库的内部实现需另行检查。

## 状态与存储

- `MainActivity` 创建 `MainGraph`，由后者组装依赖并处理界面副作用。
  `MainViewModel` 管理界面状态，`SavedStateHandle` 保存可恢复的操作。
- `LyricsStorage` 管理应用目录或通过 SAF 选择的目录中的歌词和索引。它串行写入，同时更新逐字歌词和生成的普通 LRC，并在写入失败时尝试回滚。
- AirLyrics 分别记录悬浮窗的开启设置和实际可见状态。暂停、锁屏或显示范围规则可以隐藏已开启的悬浮窗。
- `settings/store/` 负责读写设置。界面文字使用 Android 字符串资源，较长的帮助和更新记录存放在 `assets/`。

## 歌词来源限制与匹配

### Spicy Lyrics

Spicy Lyrics 支持逐行、逐字和纯文本歌词，需手动启用。歌词和编辑内容最多在应用内保留 30 天，从获取时起算。文件导出、分享和备份均排除这些歌词。AirLyrics 显示来源和贡献者署名，并遵守请求频率限制。 [Spicy API 使用条款](https://developers.spicylyrics.org/terms)

要在构建中启用 Spicy Lyrics，在未跟踪的 `local.properties` 或用户 Gradle 配置中设置 `airlyrics.spicy.clientKey`，也可设置环境变量 `AIRLYRICS_SPICY_CLIENT_KEY`。构建只接受已启用客户端访问的 `sl_pk_` 公开密钥。实际密钥应留在仓库之外。

### 手动逐字歌词搜索

网易云音乐、酷狗音乐和 QQ 音乐提供分页逐字歌词目录。AirLyrics 在用户点击应用时才写入所选歌词。 [目录协议](../lyrics-core/MANUAL_WORD_LYRICS.md)

### 歌词匹配

手动导入优先于缓存和在线歌词。来源优先级、匹配评分与同步及纯文本兜底见[歌词匹配说明](lyrics-matching.md)。

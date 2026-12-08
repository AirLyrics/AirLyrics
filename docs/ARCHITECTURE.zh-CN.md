# 项目架构

[English](ARCHITECTURE.md) · [简体中文](ARCHITECTURE.zh-CN.md)

AirLyrics 使用 Kotlin 实现 Android 应用，Rust 核心负责联网歌词查询，通过 JNI 与应用交互。

原生歌词查询、解析和匹配位于 [`lyrics-core/`](../lyrics-core/)。Android 模块的构建与检查见[贡献指南](CONTRIBUTING.zh-CN.md#提交-pr-前)。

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

主界面处理用户操作，悬浮服务跟随所选播放器更新歌词。旧媒体快照和过期查询结果会被丢弃；手动搜索期间，自动查询不能覆盖其结果。

导入、编辑或删除歌词后，通过 `LyricsChangedBroadcast` 通知界面和悬浮服务刷新。跨组件操作使用专用广播或命令对象，避免重复定义 action 和 extra。

`app/update/` 查询带有 `v<version>` 标签的 GitHub 正式发布，验证对应的 `AirLyrics-v<version>.apk` 后交给 Android 安装器。「关于」页面通过 `AppUpdateUi` 获取版本信息及更新操作。

## 包边界

依赖规则由 `scripts/architecture/policy.json` 维护，以下为自动生成的允许依赖表：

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
```
<!-- architecture-policy:end -->

应用层通过面向界面的接口组装功能。使用 JDK 17 和 Python 3.10+ 运行 `./scripts/check_architecture_boundaries.sh`，检查源码、JVM 依赖和规则。`--source-only` 用于源码检查。新增包或依赖授权时，在规则中登记理由，再用 `--update-docs` 生成中英文表格。反射、原生代码和外部库的内部实现仍需审查。

## 状态与存储

- `MainActivity` 创建 `MainGraph` 组装依赖；`MainViewModel` 管理界面状态，`SavedStateHandle` 保存需要恢复的操作，UI effect 交由 `MainGraph` 执行。
- `LyricsStorage` 统一管理应用目录或 SAF 自定义目录中的歌词和索引。写入串行执行；逐字歌词与生成的普通 LRC 协调更新，失败时尝试回滚。
- 悬浮窗的“期望显示”与实际可见性分开保存，暂停、锁屏或显示范围限制不会清除用户的开启意图。
- 设置通过 `settings/store/` 读写；界面文案使用 Android 字符串资源，较长的帮助和更新记录放在 `assets/`。

## 歌词来源限制与匹配

### Spicy Lyrics

Spicy 支持逐行、逐字和纯文本歌词，需手动启用。歌词和编辑内容仅保留在应用内，获取 30 天后到期，不提供文件导出、分享或备份。显示时保留来源和贡献者署名；请求受限流约束。具体要求见 [Spicy API 使用条款](https://developers.spicylyrics.org/terms)。

构建时，在未跟踪的 `local.properties` 或用户 Gradle 配置中设置 `airlyrics.spicy.clientKey`，或使用环境变量 `AIRLYRICS_SPICY_CLIENT_KEY`。使用已启用客户端访问的 `sl_pk_` key，不要使用 `sl_sk_` secret key 或将实际 key 提交到仓库。未配置时，Spicy 显示为不可用。

### 手动逐字歌词搜索

网易云音乐、酷狗音乐和 QQ 音乐使用独立的分页目录。预览保持只读，应用时沿用手动选择事务。 [协议、取消与错误隔离](../lyrics-core/MANUAL_WORD_LYRICS.md)

### 歌词匹配

手动导入优先于缓存和在线歌词。来源优先级、匹配评分与同步及纯文本兜底见[歌词匹配说明](lyrics-matching.md)。

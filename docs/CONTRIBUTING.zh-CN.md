# 贡献指南

[English](CONTRIBUTING.md) · [简体中文](CONTRIBUTING.zh-CN.md)

AirLyrics 仍在维护，更新以稳定性和兼容性为主。

## 反馈问题或建议

欢迎通过 [GitHub Issues](https://github.com/AirLyrics/AirLyrics/issues) 反馈问题或提出建议。
已有相关 Issue 时，可以在原讨论中补充信息。

- 反馈 Bug 或兼容性问题时，请附上 AirLyrics 版本、设备型号、Android 版本、复现步骤、预期结果和实际结果。
  可按需补充音乐应用、歌词来源、截图或短视频。
- 提出建议时，请描述遇到的使用场景和希望达到的结果。
- 反馈翻译或文档问题时，请指出涉及的语言、页面或文档，以及有问题的文字。

## 本地化贡献者

感谢为 AirLyrics 贡献本地化的人！

| 语言 | 贡献者 |
| --- | --- |
| 繁体中文（台湾，`zh-TW`） | [bingxyz](https://github.com/bingxyz) |
| 西班牙语（`es`） | [NokiaXP](https://github.com/NokiaXP) |

<a name="提交-pr-前"></a>

## 维护检查

提交 PR 前，请自行审阅全部改动，验证其行为；AI 生成的代码也一样。可参考 Simon Willison 的[《反模式》](https://simonwillison.net/guides/agentic-engineering-patterns/anti-patterns/)。

通过项目脚本执行 Android lint。

```bash
bash scripts/check_android_lint.sh
```

Gradle 检查使用 JDK 17。

```bash
./gradlew :app:testDebugUnitTest -Pairlyrics.skipRustBuild=true
./scripts/check_localization.sh
./scripts/check_architecture_boundaries.sh
```

构建 Debug APK 时可以跳过 Rust 编译。

```bash
./gradlew :app:assembleDebug -Pairlyrics.skipRustBuild=true
```

Rust 歌词核心通过 Cargo 检查格式、静态分析和测试。

```bash
cd lyrics-core
cargo fmt --check
cargo clippy --all-targets -- -D warnings
cargo test
```

验证歌词解析、存储、导入、权限或 SAF 行为时，使用 `--fast` 设备测试套件。
在允许替换 AirLyrics 安装并清除应用数据的测试设备上运行。[设备测试分组](instrumentation-tests.md)

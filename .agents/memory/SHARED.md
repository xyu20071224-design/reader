# LinguaReader 共享工程指南

2026-12-19 核对。先看[当前状态](../STATUS.md)和[项目规则](../../AGENTS.md)，按需查[问题清单](../ISSUES.md)。本机扩展记忆可选，未随仓库分发。

## 按改动找到入口

| 任务 | 主要入口 | 重点回归 |
| --- | --- | --- |
| Android 界面或平台适配 | [应用模块](../../src/app/)、[Manifest](../../src/app/src/main/AndroidManifest.xml) | 资源一致性、最小 SDK 兼容、操作反馈 |
| 翻页、点词和高亮 | [共享阅读脚本](../../src/shared/src/main/java/com/linguareader/shared/reader/ReaderScripts.kt) | 原文偏移、重排定位、手动接管不抢页 |
| 听书、跨页及恢复 | [播放服务](../../src/app/src/main/java/com/linguareader/app/tts/TtsPlaybackService.kt)、[状态机](../../src/shared/src/main/java/com/linguareader/shared/tts/TtsPlaybackEngine.kt) | 页面跟随播放，避免页面位置反复拉回朗读 |
| 离线音频 | [听书管线契约](../../src/shared/src/main/java/com/linguareader/shared/tts/TtsPipelineContract.kt) | 缓存键、历史音频、断网播放和重复合成 |
| 数据与同步 | [同步引擎](../../src/shared/src/main/java/com/linguareader/shared/sync/SyncEngine.kt)、[数据规约](../../FEATURE_SPEC.md#L563) | 用隔离数据核对账户、书籍归属和失败恢复 |

## 日常交付

在仓库根用 Node.js 22+ 运行[交付工具](../../scripts/reader-apk.mjs)。Windows 需要 PowerShell 7（`pwsh.exe`）、项目 JDK 17、Android Build Tools 35.0.0 和原签名环境。按[验收场景](../../FEATURE_SPEC.md#L675)选择测试，Windows 单测用 `src/gradlew.bat`，打包用项目签名脚本。

| 命令 | 用途 |
| --- | --- |
| `node scripts/reader-apk.mjs init` | 首次建立本地记录及目录。有旧包但无记录时先核对来源 |
| `node scripts/reader-apk.mjs check` | 核对记录、保护状态、文件名、摘要和保留数量 |
| `node scripts/reader-apk.mjs plan` | 通过原签名环境离线预演 Gradle 任务，不打包或轮换 |
| `node scripts/reader-apk.mjs build` | Android 改动提交后由主 Agent 调用。离线构建日常包、验签、登记及轮换。只改文档或工具时免打包 |
| `node scripts/reader-apk.mjs archive-release v2.5.0` | 从已发布版本的本地归档核对标签、发布记录及证书，复制原包到永久保留区，不上传、不发布 |
| `node --test scripts/reader-apk.test.mjs` | 在隔离目录测试交付与失败保护，不操作实际交付目录 |

保留 `deliveries/apk/latest/` 的 1 个及 `history/` 的 9 个普通开发包。指定保留时先停止交付，将本地记录对应项的 `protected` 设为 `true`，再执行检查。`release/` 永久排除在清理外。[热修复](../../src/tools/native-hotfix/README.md)需要原始基础包、同次 mapping 和构建资料，复制 APK 不替代完整原始归档。

发现不一致时保留实物和旧记录，停止轮换，先对照摘要与来源。不得删记录重新初始化、手改摘要认领文件或以旧包充当新构建。

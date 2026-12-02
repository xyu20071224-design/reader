# LinguaReader / 语境阅读

面向中文母语学习者的 Android 和桌面英文阅读器。导入、查词、收藏和复习都可以离线使用。AI 翻译、云端朗读和自托管同步按需启用。

两端都可以导入可重排 EPUB、TXT、FB2 和未加密的 DOCX。Android 还可以提取 PDF 的文字层。阅读时点词查看语境释义，收藏例句后可间隔复习并导出 CSV。Android 听书默认使用系统语音，也可以选择小米 MiMo 或自建的 OpenAI 兼容语音服务。

### 在 Android 上体验离线听书

从空书架点「浏览阅读资源」→「体验离线听书」，即可打开两章英文短篇 *The Harbor Light* 并播放随书录音。示例随应用提供，飞行模式下也能使用，无需配置语音服务。已有书籍可以从「本书离线音频」查看各章的录音覆盖情况；缺段时可选择系统朗读，或使用自己已配置的云语音。

## 审查报告（后续迭代的基础）

- [第四轮审查报告](审查报告-第四轮.md)记录 v1.7.0 的 57 项发现。确定后续工作时，请对照[验证日志](VALIDATION.md)中的修复和复测结果。
- 更早一轮已归档：[`归档-历史文档/审查报告-第三轮.md`](归档-历史文档/审查报告-第三轮.md)（被第四轮取代）。

## Windows 本地开发

安装 JDK 17 和 Android SDK Platform 35，配置 `JAVA_HOME` 和 `ANDROID_HOME`。在仓库根目录打开 PowerShell，使用仓库自带的 Gradle Wrapper 构建独立验证包并运行单测。

```powershell
cd .\src
.\gradlew.bat :app:assembleDebug -PverifyBuild
.\gradlew.bat :app:testDebugUnitTest :shared:test
```

从同一目录运行 `.\gradlew.bat :desktopApp:run` 可启动桌面版。维护者为已有用户构建可覆盖安装的 Android 包时，从仓库根目录使用已配置签名环境的 `.\toolchain\build.ps1 assembleDebug`。[项目构建约定](AGENTS.md)

## 文档

- `FEATURE_SPEC.md` — 功能规约（权威）：3.x 逐功能规约、数据存储、质量门槛、§6 变更记录判断「某功能有没有做」
- `VALIDATION.md` — 滚动验证日志：每轮验证结论与真机记录
- `AGENTS.md` — 仓库工作约定（构建事实、Git 工作流、验证纪律）

当前版本 2.3.1（versionCode 26），minSdk 23 / targetSdk 35，Kotlin 2.1 / Jetpack Compose。词典数据来自 [ECDICT](https://github.com/skywind3000/ECDICT)。

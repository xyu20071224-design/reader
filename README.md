# LinguaReader / 语境阅读

开发和验收先查[功能规约第 2–5 节](FEATURE_SPEC.md)，再按提交核对[v2.4.0 发布验证](VALIDATION.md#release-v240-20261215)、[点按汉字解释与按书设置](VALIDATION.md#reader-explain-20261215)、[P2 修复记录](VALIDATION.md#p2-20261214)及[更早的主线与集成候选实测结果](VALIDATION.md#reader-baselines-20261212)。同一 Android 版本号可以对应不同提交，桌面支持的格式和听书缓存兼容性也可能不同。

面向中文母语学习者的 Android 和桌面英文阅读器。导入、查词、收藏和复习都可以离线使用。AI 翻译、云端朗读和自托管同步按需启用。

两端都可以导入可重排 EPUB、TXT、FB2 和未加密的 DOCX。Android 还支持文字版 PDF。桌面 PDF、指定章节缓存及选段解释等能力按[功能规约](FEATURE_SPEC.md)中的提交和平台区分。阅读时点词查看语境释义，收藏例句后可间隔复习并导出 CSV。Android 听书默认使用系统语音，也可以选择小米 MiMo 或自建的 OpenAI 兼容语音服务。

### 在 Android 上体验离线听书

从空书架点「浏览阅读资源」→「体验离线听书」，即可打开两章英文短篇 *The Harbor Light* 并播放随书录音。示例随应用提供，飞行模式下也能使用，无需配置语音服务。已有书籍可以从「本书离线音频」查看各章的录音覆盖情况；缺段时可选择系统朗读，或使用自己已配置的云语音。

在资源页点「选择章节缓存」，选书后勾选章节并确认。应用会复用可用音频，合成缺失片段可能产生费用。

## 历史审查报告

- [第四轮审查报告](审查报告-第四轮.md)记录 v1.7.0 的 57 项发现。确定后续工作时，请对照[验证日志](VALIDATION.md)中的修复和复测结果。
- 更早一轮已归档：[`归档-历史文档/审查报告-第三轮.md`](归档-历史文档/审查报告-第三轮.md)（被第四轮取代）。

## Windows 本地开发

安装 JDK 17 和 Android SDK Platform 35，配置 `JAVA_HOME` 和 `ANDROID_HOME`。在仓库根目录打开 PowerShell，使用仓库自带的 Gradle Wrapper 构建独立验证包并运行单测。

```powershell
cd .\src
.\gradlew.bat :app:assembleDebug -PverifyBuild
.\gradlew.bat :app:testDebugUnitTest :shared:test --continue
.\gradlew.bat :desktopApp:test
.\gradlew.bat :app:lintDebug
```

从同一目录运行 `.\gradlew.bat :desktopApp:run` 可启动桌面版。维护者为已有用户构建可覆盖安装的 Android 包时，从仓库根目录使用已配置签名环境的 `.\toolchain\build.ps1 assembleDebug`。[项目构建约定](AGENTS.md)

## 开发与验收

- [功能规约](FEATURE_SPEC.md) 第 2–4 节定义各平台的目标行为和数据兼容要求，第 5 节列出验收步骤。先确认提交和平台，再按功能编号选用例。第 6 节保留历次变更。
- [验证日志](VALIDATION.md) 记录具体构建的实测结果、失败、跳过与未验证范围。主线、集成分支和本机工作树分开判断。
- [开发约定](AGENTS.md) 说明工具链、签名、提交与设备验证要求。桌面应用成功启动后，还要单独验证 JCEF 渲染和 JS 桥接。

Android 版本号及 SDK 范围见 [应用构建配置](src/app/build.gradle.kts)。内置词典数据来自 [ECDICT](https://github.com/skywind3000/ECDICT)。

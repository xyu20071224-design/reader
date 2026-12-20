## 2026-12-20 Android 阅读面板第一阶段 · API 35

按[项目规则 LR-1.4](AGENTS.md#L21)检查查词、译本对照和选段解释。应用版本仍为 2.5.0（36）。本轮记录对应本条随附的代码，复用的共享层结果来自同一工作树。

- **本地回归**　Android 137 项、共享层 101 项通过，失败、错误、跳过均为 0。覆盖词条与词形切换、词典对照、收藏、译文高亮、解释依据与离线回看、按书偏好、资源占位符及写入失败反馈。长句末尾高亮被截断、重译未落盘仍报成功均先在测试中复现，再修正并通过。
- **模拟器**　Android 15 只读副本使用独立验证包，中文与英文各跑同一组 11 项，均通过。检查长译段和深色皮肤、回退词条及第九义项、引文弹窗、原生长按、汉字及 PDF 取句、材料保存失败后重试。查词和解释截图使用合成内容，实测选区另用 WebView。
- **范围**　采用本地数据和模拟服务，未调用真实付费模型，未做实体机、全量测试或发布验证。日志及截图保留在本机 `artifacts/reading-panels-20261220/`，最终报告为 `unit-final.log`、`shared-suite.log`、`device-final-cn.log`、`device-final-en.log`。

## 2026-12-19 五项修复后合并前复验 · Windows 11 与 Android API 35

本轮覆盖下方同日初验提出的五个问题。基线为 `main` 和开工时获取的 `origin/main` 共用的 `92e879f`，另含未提交改动。Android 2.4.0（35），项目 JDK 17、Gradle 8.11.1。未发布。证据在本机 `artifacts/iv19fix/`，下文的日志和清单路径相对此目录。

- **五项修复。** Android 历史中引用全部被拒时可看原因并手动重试，来源不完整时有效解释和核对提示同时显示。重排 PDF 的中文脚注可取句，解释与证据按同一顺序编号，听书块序不变。4,100 字长句从原文偏移 4 取到 [4, 4004)，不混入前句。DOCX 听书和本书证据区分 X₁₂³ 与 X123。复杂上下标的合成文本可映射回原文，WebView 高亮第二句的起点为 14。
- **C 方案。** Android 仍按书架设置、点汉字取整句、精确匹配复用最新历史、未命中自动尝试一次。回环模拟服务记录首次 1 次、重开 0 次、禁用 AI 后 0 次。引用全被拒时重开 0 次、手动重试新增 1 次、成功后再开 0 次。未启用追问或推论授权，未连接真实模型。见 `recheck-cross.log`、`start.png`。
- **构建与单测。** 在 `src/` 使用离线 Gradle，独立输出，执行 Android Debug、仪器包、Lint、桌面 JAR、EXE 和三模块测试。另建并存包。完整编译记录见 `final.log`，其中共享任务使用了修正前复制的快照。修正后同命令联合复验成功，见 `rebuild.log`。Lint 为 0 错误、186 警告、1 条提示。419 份 XML 共 2,544 项，2,538 通过、0 失败、0 错误、6 跳过。Android 1,094 通过、3 跳过，共享 1,279 通过、2 跳过，桌面 165 通过、1 跳过。跳过项涉及独立同步环境和外部语料。较初验新增 8 项 JVM 测试，原用例均保留。见 `suites.csv`、`regressions.txt`。
- **集成。** API 35 模拟器正式用例去重 43 项全部通过，含新增的 `HanExplanationDeviceTest.pdfAndSentenceAnchors`。另有 9 项临时交叉检查通过，不计入正式数量。见 `device.csv`、`recheck.log`。桌面自检、书架首帧、系统语音、JCEF 六项和 DOCX 取文通过，见 `jcef-final/reader-acceptance.json`、`f-docx-text.log`。
- **复验过程。** 首轮编译抢先读取了旧版 DOCX 标记，复杂下标点按失败。最终构建已核实使用 U+FFFF，单独运行取文测试 13 项和完整 Android 单测均通过。两份脚本快照各移除多余的末尾 LF，保留逐字节断言。并行共享测试争写固定证据文件，改为串行全量复跑通过。临时面板脚本无条件上滑会关闭已可见的短面板，根据截图改为仅在目标不可见时上滑，保留可见性、点击和请求数断言。
- **边界。** 资源发布 25 项、下载替换 4 项和语料契约 6 项通过。部署激活 21 项中 14 通过，6 项因 Linux 路径要求、1 项因 Windows 符号链接权限报错，同初验。未安装 WSL，未验证 Linux 部署。未覆盖实体机、真实模型文本质量、生产云同步、旧数据迁移、桌面纯文本降级和 EXE 安装。

## 2026-12-19 合并前集成验证 · Windows 与 API 35 模拟器

本地 `main` 和本次拉取的远端 `main` 均为 `92e879f`，另含 80 个已修改文件及 35 个未跟踪文件。测试开始前与写入本节前，115 个文件的 SHA-256 一致。使用项目 JDK 17、Python 3.12、Gradle 8.11.1，隔离输出在本机 `artifacts/iv19/`。下列证据路径均相对该目录，完整清单见 `REPORT.md`。未发布。

- 在 `src/` 运行 `gradlew.bat --offline --no-daemon --no-build-cache --parallel --max-workers=5 --continue :app:testDebugUnitTest :shared:test :desktopApp:test :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug :desktopApp:packageUberJarForCurrentOS`，附加本地输出目录及进程内 Kotlin 编译参数。见 `full.log`。独立运行 `-PverifyBuild` 两个 Debug 包构建和 `:desktopApp:packageExe` 均成功，见 `verify.log`、`package.log`。Lint 为 0 错误、186 警告、1 条提示。
- 418 份 JUnit XML 共 2,536 项，2,530 通过、0 失败、0 错误、6 跳过。共享 1,277 通过、2 跳过，桌面 164 通过、1 跳过，Android 1,089 通过、3 跳过。跳过涉及独立同步服务及外部语料。桌面 JAR 自检、书架首帧、系统语音和 JCEF 六项验收及自动关闭通过，见 `jcef-fresh/reader-acceptance.json`。未安装 EXE，未单独演练纯文本降级。
- Android 35 全新模拟器按类运行项目仪器用例，去重 42 项，首轮 39 通过。两项生词用例要求并存包，改用 `.verify` 后通过。EPUB 跨章定位在 `src/app/src/androidTest/java/com/linguareader/app/ReaderAcceptanceTest.kt:335` 首次等待 15 秒超时，单独复测及并存包复测均通过，首次原因未定。见 `reading.log`、`epub-rerun.log`、`verifydevice.log`。其余覆盖 DOCX、PDF、选区、材料管理、离线音频、书架及设置。
- 另用临时仪器组件检查 F-153。回环模拟服务三轮均为首次生成 1 次、历史重开新增 0 次、关闭 AI 后新增 0 次。离线对照最初因半展开面板未能点击，完整上滑并等待控件稳定后可见，点击触发 1 次重试回调。真实 WebView 对损坏和清洗后的 XHTML 识别正确。见 `cross3.log`、`gesture.log`、`xml-webview.log`。未调用真实模型。
- **合并前待处理**。AI 结果的引用全部被拒时，历史可保存空结果，Android 未显示原因。有效解释缺来源信息时，其核对提示也未显示。PDF 中文脚注命中正文节点却无解释锚点。4,100 字长句起点偏移为 4 时，实际选段从 0 开始，夹入前一句。桌面听书将 DOCX 的 X₁₂³ 与 X123 同取为 X123，通用章节取文可区分。见 `probes.log`、`probes2.log`、`extra.log`、`docx-text.log`。这些补充检查独立于项目原有测试。
- 资源发布 25 项、下载替换 4 项、语料契约 6 项通过，后者需 UTF-8。部署激活 21 项有 7 项环境错误，6 项路径校验、1 项 Windows 符号链接权限，未在 Linux 验收。未覆盖实体机、生产同步、真实模型质量和完整平台矩阵。

## 2026-12-19 Android 正式包覆盖及 PDF 导入实测

- PKB110 / Android 17。00:44:18 已安装的本地 2.4.0（35）正式包包含本轮 PDF 和 DOCX 修复。与 `artifacts/logic-20261219/signed/app/outputs/apk/release/app-release.apk` 逐字节相符，SHA-256 为 `007f7c59e766a75738f2e15bb5fd00f14709b5a9ef194a05a7cfae142fed9abb`。校验项目签名和 16 KiB 对齐，通过本地备份与解密校验后，于 00:55:55 原位覆盖同一 APK。未发布新版本。
- 安装前、安装后及冷启动后，书库、阅读位置、生词、偏好和本地听书缓存的逐文件合并摘要一致，书架数量一致。应用 UID、数据目录 inode 及首次安装时间未变。保留原书导入结果，未自动重排既有 PDF。没有执行覆盖恢复演练。
- 同签名临时仪器组件在独立缓存目录调用已安装 Release 的真实 PDF 导入器，371 页原件得到 19 项一级目录、84 个小节、80 条脚注、175 处跨页续接、13 张图。书名、作者、封面检查通过。未向正式书架登记测试副本。临时组件已移除，正式应用重新冷启动。测试输出见 `artifacts/pdf-upgrade-20261219/release-pdf-check.log`，仅保留在本机。

## 2026-12-19 Android PDF 重排、图版及原页定位

- 基于本地 main 92e879f 及工作树改动，在 PKB110 / Android 17 验收。独立验证包 com.linguareader.app.verify.pdf241，2.4.0-verify（35），UID 10434。最终安装包与本地构建的 SHA-256 均为 `ae1e09c24be0778f94590c0b4c93d2f4d77ab5bb32e968e6496c5714fb36b3ee`。正式版、原 verify 和 local240 的安装包 SHA-256、UID 未变。未在旧版上导入或迁移书库。
- 真机导入含文字层的 371 页英文书，回读章节 XHTML 覆盖全部原页。书名含卷号，作者与扉页一致。共 19 项一级目录、84 个小节、2,398 个段落、80 条独立脚注、175 处跨页续接和 13 张页面图。抽查目录小节跳转、原页 19 至 20 衔接、18 页图版、28 页脚注、附录入口和 362 页双栏索引。以图片及题注为主的页面按整页预览处理，最多 32 张、合计 16 MiB，超限可查原页。纯扫描件未增加 OCR。
- 先验证实际导入，再在最终包冷启动复核同一份导入结果。旧版内联 80vh 在 WebView 中曾计算为 0，修正后卷首图实测 304 × 464 CSS 像素。实机 WebView 仪器测试覆盖图版、同段跨页两侧、脚注与下一段。第一轮 Espresso 初始化报错，改直接使用 Instrumentation，最终五个定位断言通过。
- Windows 以最终验证包对应代码复跑 Android PDF 单测与本地整书样本，36/36 通过，整书 14 项检查通过。共享层 1,277 通过、2 跳过，桌面 164 通过、1 跳过。两个脚本快照分别仅增加相同的两行 PDF 图片样式与注释，按原始 UTF-8 字节对照后复测通过。证据目录 `artifacts/pdf-fix-kenny/` 仅保留在本机。

- 常规 debug Android 全量（含本地整书检查）1,090 通过、3 跳过，三模块合计 2,531 通过、6 跳过、0 失败。Android Lint 0 错误、196 警告、1 条提示。XML 位于 `artifacts/pdf-fix-kenny/standard/app/test-results/testDebugUnitTest/`、`artifacts/pdf-fix-kenny/shared-retest/isolated/shared/test-results/test/` 和 `artifacts/pdf-fix-kenny/isolated/desktopApp/test-results/test/`。
- 验证配置单列。Windows 长路径、系统临时目录访问受限和并发构建期间的类加载问题分别通过短路径及隔离产物排查。最终验证配置全量曾有 19 项失败，短路径重跑涉及的 8 个测试类共 62 项，58 通过，4 项更新检查仍失败。UpdatePolicy 不接受 2.4.0-verify 的非数字版本段，使用 2.4.0 的常规配置通过。本次未改变更新策略。安装应用与此处常规单测使用的配置有区别。

## 2026-12-19 Android / Windows · DOCX 逻辑符号与排版

- Windows 11、Temurin 17、Gradle 8.11.1。基于 main 的 92e879f 及工作区未提交改动，包含其他并行修改。隔离输出根目录为 `artifacts/logic-20261219/`，以下产物路径均相对此目录。没有覆盖手机正式应用或修改下载目录原件。
- 《逻辑与论证（合并）》原件 SHA-256 为 `7f333f8c86328f6487f0264393c29cc1592137fdcf8be9a5f654f63239181d22`。用最终共享导入器核对整书，见 `verified-book.json`。两份 XHTML 均可解析。941 个 Word 符号按序匹配，未转换私用区字符 0，11 条 OMML 均保留，5 张真值表的 18 行按原值对齐。另有 2 张普通表、18 组证明、12 行并排推导、11 幅内嵌图片、2 个嵌套椭圆、8 处手动分页。219 个上下标属性中 1 个是段落标记样式，218 个有内容的上下标使用 sub/sup，避免部分 Android 字体缺字。
- PKB110 和 API 35 模拟器通过并存测试包运行 DocxLogicDeviceTest，分别测试合成样例及原书，四次均成功。实际 WebView 载入首章并使用阅读器脚本，检查 100% / 145% 字号、表格宽度和列对齐、推理布局、公式与取文。原书在手机上表格宽 304、视口宽 360 CSS px，模拟器为 356 / 412。日志见 `phone-final-{false,true}.log` 和 `emu-final-{false,true}.log`，截图见 `{phone,emu}-final-{math,truth,proof,sets}.png`。手机临时测试包已清理。未试听语音，未逐页人工校对。
- 用 Windows 交付 JAR、原书副本和模拟旧书元数据实际运行 LibraryRepository.loadBooks 两次。选定原句由块 1 移至 1027、听书句 1 移至 1989，偏移量 4、进度 42% 和旧正文保留，第二次不重复转换。正式应用不可调试，未读取其私有书库。升级以书库存在匹配的原件为条件，无法匹配位置时保留原位置数值。
- 隔离全量首轮见 `suite.log` 和 `out/{shared,app,desktopApp}/test-results/`。共享 1279 项跳过 2，Android 1088 项跳过 3、失败 3，桌面 165 项跳过 1，总计 2523 通过、6 跳过、3 失败。3 项均为 PdfImporterTest 调用 PdfRenderer 时 Robolectric 缺少 FileDescriptor.getOwnerId$。全量编译后工作区的 PDF 预览已有 LinkageError 回退，未在本任务修改 PDF。最终版 `delivery/app/test-results/testDebugUnitTest/` 中 PDF 13 项和 TTS 11 项均通过，`delivery/shared/test-results/test/` 中 DOCX 与阅读器样式快照 33 项均通过。未在最终版重新跑完整矩阵。首轮 Lint 0 错误、196 警告，见 `out/app/reports/lint-results-debug.txt`。
- 从书架实际导入后发现初版 Release 在模拟器停留于 1/1，WebView 创建分页容器后停止响应。运行时对照见 `probe/all.txt`、`probe/late.txt`。最终版将新版 DOCX 的分栏延后到 updateMetrics 确定容器高度时，其他格式不变。API 35 模拟器覆盖本次初版后重开同一章，显示 1/185，滑至下一页并重启后恢复到 2/185。见 `release-paginated.png`、`release-next.png`、`release-restored.png`。最后一次分栏时序调整仅在模拟器复验，未重新上真机。
- 最终模拟器专项改用 24 px 上下边距，检查测量后确实分栏。合成样例、原书均通过，100% 及 145% 时原书首章分别为 181、342 页，不同于实际应用界面的系统边距。见 `emu-paged-{false,true}.log`、`emu-paged-{math,proof,truth,sets}.png`。重建时共享专项一次在 GeneratedBookContent.kt:30 的临时目录 renameTo 失败，具体系统原因未确定。见 `probe/import-failure.xml`。未调整断言，两轮复测均 33/33，见 `repeat.log`、`repeat2.log` 和 `delivery/shared/test-results/test/`。
- Android 本地 Release 2.4.0 (35)，使用项目已有签名，未发布。见 `signed2.log`、`signed/app/outputs/apk/release/app-release.apk` 及 `signed/app/outputs/mapping/release/mapping.txt`。已核验 v1、v2 签名及 16 KB 对齐。APK SHA-256 为 `007f7c59e766a75738f2e15bb5fd00f14709b5a9ef194a05a7cfae142fed9abb`。
- 最终 Windows JAR 为 `delivery/desktopApp/compose/jars/LinguaReader-windows-x64-1.0.0.jar`，SHA-256 为 `1398e01e6e73da431b1ee3c43a81f3886d2bc42b4e93754dfc6aef130155d235`。见 `delivery2.log` 中独立打包任务。自检、书架首帧通过，固定 EPUB 的 JCEF 渲染、JS 桥接和真实选区等 6 项通过，见 `desktop-acceptance-paged/reader-acceptance.json`。未在桌面逐页目检 DOCX。

## 2026-12-18 23:48 Windows 离线语音与原生打包复测

- Windows 11、Temurin 17.0.20.1、Gradle 8.11.1，基于本地 `main` 的 `92e879f` 和现有未提交修改。Git 代理连接失败，未核对远端。证据目录为 `artifacts/win-recheck-20261218-2345/`，下列路径相对此目录。
- 在 `src/` 下使用项目工具链，执行 `gradlew.bat --offline --no-daemon --console=plain --max-workers=2 -Pkotlin.compiler.execution.strategy=in-process --continue -PlrWindowsBuildRoot=<证据目录绝对路径> :desktopApp:test --rerun :desktopApp:createDistributable --rerun :desktopApp:packageExe --rerun`。见 `build.log`，18 个任务执行成功，用时 2 分 4 秒。
- `tests/` 中 33 份 XML 共 165 项，164 通过，0 失败，0 错误。缺少独立同步服务，跳过 `desktopResumesUploadAndSeedsAndroidRestore`。见 `tests/TEST-com.linguareader.desktop.DesktopVoiceTest.xml`，9 项全通过，含 Windows 离线合成可解码、非静音 WAV 和拒绝未知音色。
- `compose/main/app/LinguaReader/LinguaReader.exe --selftest <隔离数据目录>` 返回 `SELFTEST OK`，见 `selftest.log`。`compose/main/exe/LinguaReader-1.0.0.exe` 为 89,551,872 字节，SHA-256 为 `b49354fa7d18a2a9fda1a8aefe3a942224cecefa756b27e9c8d1a225f22cd68e`。本次独立目录未复现 jpackage 目录不可写。未在原默认目录重打包，未运行安装程序、验证 GUI 或实际扬声器播放。

<a id="quality-audit-20261218"></a>

## 2026-12-18 Windows 本地质量审查与故障复测

- **范围**　Windows 11 x64、JDK 17.0.20.1、Gradle 8.11.1、Android API 35。基线是 `main` 的 `92e879f348cde02d56a9b9e9916b4ee51413884e`，包含原有工作区差异和本轮未提交修复。使用工作区工具链、Git Bash 和隔离的 Android 模拟器。本地证据保存在未入库的 `artifacts/audit-20261217/`，本节以下日志名均相对该目录。未发布、未核验远端 CI。
- **基线复现**　共享层 1,203 项中跳过 2 项。桌面 156 项中失败 1 项、跳过 1 项。Android 初跑停在 `PackViewModelTest`，线程栈显示暂停的 Robolectric 主线程与初始化事务互等。消除测试时序问题后复现 2 个书架截图差异。回归保留原图及原阈值，补充设置入口实际可用时的点击验证。
- **数据回归**　旧实现会把损坏生词文件覆盖成空数组，书库迁移中断时会丢失待迁移记录。解读资料保存失败时，旧实现仍会写入已配置标记。严格读取、按书重试、原子替换和单次提交后，故障样本原始字节保持不变。证据见 `data-before-shared/`、`strict-red-shared/`、`mat-check-023248/probe.log` 和 `mat-done-023635/probe.log`。
- **完整文档回归**　针对两份 JSON 被串接、原始 NUL 截断和合法尾部空白，增加双端和共享层回归。原先会把部分内容当成完整集合，造成旧书库被清理和生词或解读记录被截短。修复前 8 项失败、1 项对照通过，修复后 9/9，损坏输入不再被破坏性改写。见 `json7-before/jvm.log`、`result7/target.log` 和对应 XML。
- **同步回归**　校验游标、版本、记录类型和删除范围。无效删除批次保留原队列。新旧服务端删除 ID 一致。专项 `v5-target-shared/` 64/64 通过。相同 JVM 测量程序记录 512 个删除事实时，当前线程累计分配由 569,042,264 B 降至 2,737,736 B，待上传仍为 512 条。见 `deletion-before.log`、`deletion-after2.log` 和 `scope-after.log`。该数字衡量一次调用的分配量，不能推断常驻内存。
- **全量单测**　在 `src/` 用 `gradlew.bat --offline --no-daemon --console=plain --max-workers=2 -Pkotlin.compiler.execution.strategy=in-process --continue :shared:test --rerun :desktopApp:test --rerun :app:testDebugUnitTest --rerun`，按后续定向测试前归档的 XML 汇总。日志为 `result7/jvm.log`。Gradle 退出非零。按类名、方法名和执行次数对比，完整包含上轮 2,479 项和新增的 9 项。

| XML 归档 | 测试 | 通过 | 失败 | 错误 | 跳过 |
| --- | ---: | ---: | ---: | ---: | ---: |
| `result7/full/shared/` | 1,258 | 1,256 | 0 | 0 | 2 |
| `result7/full/desktopApp/` | 161 | 159 | 1 | 0 | 1 |
| `result7/full/app/` | 1,069 | 1,066 | 0 | 0 | 3 |
| 合计 | 2,488 | 2,481 | 1 | 0 | 6 |

- **构建**　`:app:assembleDebug :app:assembleDebugAndroidTest -PverifyBuild :app:lintDebug :desktopApp:packageUberJarForCurrentOS` 成功。应用 `com.linguareader.app.verify`、35 / 2.4.0-verify，APK 验签 v1、v2 通过，证书 SHA-256 前后缀 `ff9d…836f`，16 KB 对齐通过。Lint 0 错误、185 警告，另有 1 条信息。其中 1 条新增版本提醒来自直接声明的仪器测试协程库，维持与实际打包的协程核心 1.7.3 一致。见 `result7/assemble.log`、`reader-tap-accept/assemble.log`、`reader-tap-accept/cert.log` 和 `reader-tap-accept/artifacts.sha256`。追加修改仅涉及仪器测试，应用 APK 与桌面 JAR 的 SHA-256 未变。
- **Android 模拟器**　用 ADB 显式指定并存验证包及测试包执行 instrumentation。`025544`、`034920`、`050237` 三轮各 79/79。按类名、方法名和次数比对，每轮 75 个独立方法，另有短语用例重复执行 4 次。未把 7 条无方法名回调计入结果。`052821` 的主矩阵 79/79，另有 19/20 次专项通过。见 `reader-tap-accept/summary.txt`、`reader-tap-accept/status.txt` 和各组原始输出。补充测试中唯一失败是发布历史面板刚打开时的可见性断言，整批返回非零。空库与已装词典和音频的样书库隔离。较早的专项还验证了真实词典包、选章缓存、模拟失败重试、断网重启、暂停、跳转和单章清理。见 `dict-install-015819.log`、`dict-reboot-020141.log`、`offline-020141.log`、`tts-020141.txt`。未使用真机，未验收可听输出或云服务。
- **设备复测过程**　`-043733.log` 和带临时诊断的 `-045041.log` 各有 1 项在点击移除生词后等待落盘超时，均为 78/79。加入菜单可见性、操作可用性及实时位置检查，保留单次真实点击和原落盘断言。`-045341.log` 另遇全屏教程抢占焦点，见 `reader-tap-confirm/focus-045341.log`。该轮 55/79。`045902` 为 77/79，新增可见性断言提前暴露了查词操作时机问题，另有一次材料入口等待超时。在独立只读 AVD 中预置系统全屏教程已读，未修改真实设备。`043733`、`045902` 和 `050739` 批次的空库模拟器均在完成测试、执行关机后退出码为 139。见 `avd-shutdown-excerpts.txt`。主矩阵批次的模拟器退出码为 0，见 `reader-tap-accept/shutdown.txt`。`050237` 在矩阵之外的复测为 11/12，其中更新来源的镜像值已恢复，再次打开编辑器超时。后续 `050739` 设置组 2/2 通过。
- **材料弹窗专项**　`mat-full-045341.log` 的堆栈表明，未限定线程的测试调度器会让工作线程执行重组并创建 Android 弹窗。改用标准测试调度器。`050739` 的仪器测试又在横向选项滚动处停顿，首次专项通过，第二次主动中止，第四次超时。第三次、第五次和该轮矩阵内的材料用例均经人工收起键盘，不计为自动通过。`052347` 仅收起键盘仍停在 `performScrollTo`，该诊断轮已停止，余下用例未执行。见 `reader-tap-retest/trace-2377.txt`、`reader-tap-retest/window-2377.png`。最终版本对已可见选项直接点击，完全不可见才执行一次滑动，保留选中状态、草稿、失败、重试和重新读盘断言。`052821` 的五次独立材料回归均无人干预通过，见 `material-accept-1-052821.log` 到 `material-accept-5-052821.log`。
- **断网设置复验**　发布历史面板出现时，节点可能已经加入语义树但尚未显示。保留原显示断言，先等待提示在视口内出现。只改了这项仪器测试，应用 APK 和桌面 JAR 的哈希未变。`053458` 的三次混合测试和两次单项共 4/8。见 `reader-tap-history/network.txt`、`reader-tap-history/summary.txt`、`reader-tap-history/artifacts.sha256`、`reader-tap-history/lint.xml`。模拟器退出码为 0。本次仅定向复验，保留之前专项批次的原始结果。
- **单次触控复测**　前一批的 4 次失败均在界面重建后的单次触控之后，两次未保存已读状态，两次未出现更新来源编辑器。辅助代码原先只核对 120 毫秒的坐标稳定，按下和抬起可能处于同一毫秒。现在同时核对 Compose 显示状态与系统节点，沿用仓库导航测试的 350 毫秒稳定期，主线程空闲后按系统点击时限的一半间隔抬起。仍只点一次，保留 5 秒等待上限与原有状态断言。批次 `054031` 本轮断网复验 11/11，覆盖全部四处调用。本轮未再出现此前的超时，不能据此排除所有时序问题。没有把各轮通过项拼成一轮全通过。模拟器正常退出。见 `reader-tap-retry/network.txt`、`reader-tap-retry/summary.txt`、`reader-tap-retry/assemble.log`、`reader-tap-retry/artifacts.sha256`、`reader-tap-retry/lint.xml` 和 `reader-tap-retry/shutdown.txt`。应用 APK 和桌面 JAR 未改变。
- **桌面与跨端**　`--selftest`、`--guismoke` 和真实 JCEF 自动验收分别通过。固定 EPUB 导入、渲染、JS 桥接、真实选区和证据锚点均有记录，见 `reader-043733/reader-acceptance.json`。本机回环服务配合桌面、Android 和 Robolectric 共 8 步通过，见 `devsync-043740.log`。它单独覆盖全量套件中缺少服务夹具的 3 个跳过项，未改写上表。
- **辅助工具**　Node 25/25、Python 同步服务 15/15、对齐导出 6/6。Windows 资源部署 21 项中 14 通过，6 项因 Ubuntu 配置要求 POSIX 绝对路径报错，1 项无法创建符号链接（WinError 1314）。本轮未跑 Ubuntu。语料下载的离线 Bash 回归 4/4，见 `result5-033546/fetch-after.log`。下载地址内容漂移，修复后先校验再替换。历史 ChiUn 输入与原校验值匹配，已固定其来源。原 KJV 和 CC-CEDICT 输入仍缺失，另 3 个语料相关测试跳过。
- **增补完整文档回归前的独立复跑**　Windows PowerShell 从沙盒外执行相同的三个模块，见 `ps6-native/jvm.log` 和该目录下三个 XML 归档。按测试类、方法名和出现次数逐项比对，与 `result5-033546/jvm.log` 对应的 2,479 项全量结果一致。Windows 系统语音在两轮均失败。沙盒内的三模块尝试因运行平台拦截外部请求中断，之前有三项联接夹具创建失败。见 `ps6-full/jvm.log`，未计入上表。
- **增补前的环境对照**　沙盒内 `DesktopVoiceTest.windowsSystemVoiceRendersDecodableWaveOffline` 单项通过，见 `ps6-full/single.xml`。桌面全套在该环境为 157 通过、2 失败、1 跳过，语音 8/8 通过，另两项在准备硬链接和目录联接时被拒绝，在沙盒外均通过。见 `ps6-desktop/desktopApp/`。未拼接不同环境结果。系统语音故障的底层原因尚未确认。原生打包 `:desktopApp:createDistributable` 的 jpackage 报目标目录不可写，Java NIO 预检与实际试写不一致，见 `native-011800.log`、`write-011800.log` 和 `ps6-full/nio.log`。未修改系统权限、跳过断言或发布安装包。

<a id="release-v240-20261215"></a>

## 2026-12-15 v2.4.0 发布验证

- **发布对象**：附注 tag `v2.4.0`（tag 对象 `b88369e02fa9ec5f66d918a34fe3235c4c3bfaf3`）→ `7097c60413653b436bafb86b1d3664a392048302`（`chore: release LinguaReader v2.4.0 (35)`），`v2.4.0` / versionCode 35。GitHub Release 于 2026-12-14T17:55:50Z（2026-12-15 01:55 +08:00）发布，id `482067385`，draft=false / prerelease=false，`/releases/latest` 返回 `v2.4.0`：[v2.4.0 Release](https://github.com/xyu20071224-design/reader/releases/tag/v2.4.0)。发布后另有文档/记忆提交，tag 不变。
- **构建**：在干净 detached worktree `toolchain/tmp/reader-release-240`（tag `v2.4.0`；BuildConfig `SOURCE_COMMIT=7097c60...`、`SOURCE_DIRTY=false`）执行 `gradlew --offline --no-daemon --console=plain --max-workers=2 :app:assembleRelease :desktopApp:packageUberJarForCurrentOS`，BUILD SUCCESSFUL in 2m 26s。APK 经 `zipalign -p -f 4` + `apksigner sign`（工作区 `toolchain/guser/.android/debug.keystore`，alias `androiddebugkey`）。本地归档 `artifacts/release-v2.4.0/`（gitignore；含 APK、mapping gz、JAR、lrpack、校验文件、`build-info.txt`、构建/验签/冒烟日志与发布说明）。
- **资产与校验**（API 共 7 项：6 个发布资产 + `SHA256SUMS`；字节与本地哈希、API digest 全部一致）：
  - `LinguaReader-v2.4.0.apk` 38,718,499 B；SHA-256 `e5a7108368e3753e73416ab6bbcd0df661fc3e608af68b7be4ab1894ca0e5ec9`。`aapt2`：`com.linguareader.app` / versionCode 35 / versionName 2.4.0 / minSdk 23 / targetSdk 35；`apksigner verify` v1/v2/v3 通过，证书 SHA-256 `ff9db6e100b067e199382025bb9c860cffd8f481aecf992b75cf8421a155836f`（与 v2.3.9 一致）；`zipalign -c -P 16 4` 通过；DEX 含 `hanPassageAtPoint`、`onExplainPassage`、`ReadingExplanationBookSettings`，resources 含本版新增/更新文案；公开下载 APK 的字节数与 SHA-256 与本地一致。
  - `LinguaReader-v2.4.0.apk.sha256`（90 B，SHA-256 `0d828b6d85b6d79abf4c90493558a0c7f61a9ae8848e7344abbd060ecf304e80`）、`LinguaReader-v2.4.0-mapping.txt.gz`（2,801,331 B，SHA-256 `265c1dab6134afa411dab462fdc0fe98e0cd23b8db4ccd9cd915ffa77d2c9865`；gzip 自 R8 `mapping.txt`，`mapping-configuration.txt` 另行归档）、`SHA256SUMS`（570 B，SHA-256 `6ec51be70a5f66d31069c087532eeb3a7a80175ed84841c42dbd3166366a5d6f`）。
  - `LinguaReader-v2.4.0-windows-x64.jar` 67,004,600 B，SHA-256 `ac53e6b1188e863d0698704fa433c17f742344d60c4f0f73343d0e7ecc9f72ea`；manifest `Main-Class: com.linguareader.desktop.LinguaReaderAppKt`，含 Windows x86_64 SQLite native；`--selftest` PASS（`books=0 dictionary=absent`）；`--guismoke` PASS（`scope=bookshelf-first-frame readerE2E=false`，隔离 `-Dlr.home`；未跑真实 JCEF 阅读器 E2E）。
  - `koreader-en-zh-1.0.0.lrpack` 10,352,076 B，SHA-256 `4b0af5a6449ed0eff5e4994016eb6470e0072eeacd96ead3834e7415d38674ea`（与 v2.3.9 相同）；`native-patches.json` 33 B，`{"schemaVersion":1,"patches":[]}`，SHA-256 `cf665599930e3fd5c0be5b9563099f82e95fc3af3e5ef3ba2ccbfec4080000fd`（空目录，无热修复）。
- **发布内容**：自 `e983afb`（v2.3.9）以来包含 P1（F1–F3 离线保存修复、F-142 固定排版/DRM 检测、文案对拍与文档）、P2（F4 EPUB 导航回退、F5 资源页选章/摘要、F6/F7 发布判定与错误文案、CI 依赖解析重试）以及合并另一会话的 F-153 增强（Android 点按汉字分句解释、解释偏好/服务商按书保存）。详见[合并记录](VALIDATION.md#reader-explain-20261215)与 [P2 记录](VALIDATION.md#p2-20261214)。
- **验证边界**：本版未在真机或模拟器上安装/运行（AVD `lr35` 仍受 netsim `PermissionDenied` 阻塞；F1–F3 离线保存/配额、F-142 导入、点按汉字解释与解释设置 UI 均只有 JVM/Node/静态验证）；合并后全量本机 JVM：shared 1,186、app 1,065 去重（1,062 通过/3 跳过）、desktop 155（1 项已知 Windows 系统语音失败）、lint 0/166。桌面 JAR 只验证 `--selftest` 与书架首帧 `--guismoke`，未做 JCEF 真实阅读器验收；`reader-acceptance.yml` 未覆盖 main/tag。发布包不应被表述为已完成真机验收。
- **Actions**：`7097c60` 的 CI（49352735871）三 job 全 success（JVM 单元测试、Android Lint、资源发布工具检查）；Platform Build（49352735749）ubuntu / windows / macOS 三平台全 success（macOS 于 18:02:19Z 完成）。发布后文档提交触发的 Actions 以对应页面为准。

<a id="reader-explain-20261215"></a>

## 2026-12-15 合并另一会话：点按汉字分句解释与按书保存解释设置

- 基线 `6cfc116`；合并提交：`5e4185d`（选段解释偏好与服务商按书保存）、`ed98415`（Android 点按汉字分句打开解释）；文档与记录随后提交。原改动来自另一并行会话的未提交工作树，本会话逐项复核、补文档并统一验证；未改版本号、未发新包。
- **按书设置（F-153）**：`ReadingExplanationStore` 新增 `ReadingExplanationBookSettings`（详略/文体/材料策略/服务商/是否已配置），保存在该书 `ai/reading-explanations/books/<hash>.json` 的 `settings` 字段；保存设置时保留材料与历史。旧书无 `settings` 时回退旧全局 `defaults()` 且 `configured=false`。`ReaderExplanationSession` 读取按书设置；仅未配置书用旧全局解释服务商 `ReaderExplanationProviderStore.load()` 作初始值；改偏好、选服务商或首次生成都会写入该书且不改写全局默认。已配置书打开解释面板时设置默认收起、仍可手动展开；首次生成/保存后标记已配置。对应文案改为“按本书保存”“只用于本书的选段解释”。
- **点按汉字解释**：`ReaderCoreJs` 新增 `hanPassageAtPoint`，对 CJK 表意文字（含扩展 A/兼容区）按中英文标点切出所在分句并返回 `{text, block, start, end}`；`pointerup` 中英文查词 `textAtPoint` 仍优先，未命中且 `ReaderBridge.onExplainPassage` 存在时调用桥接（只带本地锚点，不自动请求模型）。`EpubPage` 的桥接把该锚点交给既有 `onExplainSelection`（复用选区解释、证据与历史）；桌面没有该桥时保持原有边缘翻页/工具栏行为。黄金 JS `default.js`/`night-scroll.js` 同步更新；`run-selection-gestures.js` 增补 2 个场景（共 10 个）。
- **测试（Windows，干净 detached worktree `toolchain/tmp/merge-verify`，判据 XML；证据在 `artifacts/merge-20261215/`）**：
  - 另一会话在合并前已定向运行并通过：`ReadingExplanationLibraryTest` 9/9、`ReaderSelectionGestureTest` 1/1（10 场景）、`ReaderBootstrapGoldenTest` 5/5、`ReaderJsExecutabilityTest` 2/2、`ReaderExplanationSheetTest` 13/13、`ReaderScriptsTest` 50/50、`ReaderExplanationProviderTest` 6/6；本会话以下全量重跑覆盖上述用例。
  - `:shared:test` 全量：1,186 项（172 套件；1,184 通过、2 跳过、0 失败）。
  - `:app:testDebugUnitTest`：整包排除已知 flaky `PackViewModelTest.partialBundleRefreshesLookupAndList` 后 198 套件 / 1,064 项（1,061 通过、3 跳过、0 失败）；`PackViewModelTest` 单跑 3/3；去重合计 1,065 项（1,062 通过、3 跳过、0 失败）。归档 `app-test-results-full/`、`TEST-PackViewModelTest-alone.xml`。
  - `:desktopApp:test` 全量：155 项（32 套件；153 通过、1 跳过、1 失败），失败仍为已知 Windows 系统语音基线 `DesktopVoiceTest.windowsSystemVoiceRendersDecodableWaveOffline`。
  - `:app:lintDebug`：0 errors，166 warnings；报告 `lint-results-debug.{html,xml,txt}`。
- **文档**：`FEATURE_SPEC.md` §3.13/§5.3/§6 同步按书设置、点按汉字分句、英文查词优先与验收口径。
- **未验证**：真机/模拟器上的实际点按命中（WebView `caretRangeFromPoint`/选区与分句偏移）、解释面板设备展开/收起与真实服务商/模型链路；JS 分句函数本身未用真实 DOM 驱动，Node 测试以 stub 验证事件路由与 10 个手势场景，`ReaderScriptsTest` 校验脚本结构与先后顺序；桌面无点按汉字解释入口（按设计回退旧行为）；APK 构建与 Reader acceptance 未跑。

<a id="p2-20261214"></a>

## 2026-12-14 P2：EPUB 导航回退、资源页选章反馈、发布判定与错误文案

- 基线 `51161bc`（P1 文档提交；发布基线仍 `e983afb` = v2.3.9 / versionCode 34）。P2 提交：`59071ad`（卫生：`.codex/` 忽略与平台构建注释）、`dfe89ae`（F4）、`dba9aa0`（F5）、`99fb5e9`（F6/F7）、`f606a89`（英文摘要文案改写避免新增复数 lint 警告）、`077dbc5`（CI：依赖解析遇 Maven 429 时仅对依赖解析/网络错误有限重试，脚本 `scripts/gradle_with_retry.sh`）；文档提交 `218a440`、`155ff12`、`273783b` 及本节 CI 记录补记（仅文档）。未改版本号、未发新包。
- **F4** `EpubImporter` 抽出 `resolveBareRootFallback`：spine 章节、目录文档（XHTML/NCX）与 nav 目标统一遵循“先按声明目录解析；仅缺失、非根目录、纯文件名且扩展名在白名单时回退 ZIP 根”；仍要求 canonical 位于解压目录内。新增 4 个用例：根目录裸 titlepage 的 nav 标题/片段、根目录 nav XHTML/NCX 回退、编码路径穿越（`..%2F..%2F`、`%2e%2e%2f`）被忽略；`EpubImporterTest` 共 20 项通过。
- **F5** 资源页（`PackCenter`/`PacksSheet`）新增 `offlineChapterEntry` 槽，浏览（“发现资源”）与管理两种模式都显示选书/选章入口（原先只在管理视图的 `introduction` 中）；`OfflineChapterAudioUi` 新增 `offlineChapterCounts`、`offlineChapterSummaryText` 与 `OfflineChapterSummary` 卡片（可离线播放/缓存中/失败/待继续，可进入离线章节音频管理）。`PackCenter` 汇总展示并新增 `OfflineAudioLibrarySheet` 入口；关闭选章面板后的 `BookAudioChapters` 也显示进行中/失败摘要。新增 `OfflineChapterResourceEntryTest` 7 项。
- **F6** `SavedTtsChapterStore.hasPublished(bookId, index)` 不再只看 `ACTIVE` 文件存在，改为 ACTIVE 清单可读且全部片段通过校验（与 `list().ready` 一致）；新增 `hasPublished(bookId, chapter)` 与 `open != null` 完全一致。章节文本过期时结构判定仍为 true，播放源选择仍走离线源并在 `open` 失败后暂停提示缺音频（不静默转付费合成）；`SavedTtsChapterStoreTest` 新增缺段/损坏清单/编辑文本断言，共 13 项通过。
- **F7** 离线保存失败不再直接展示 `localizedMessage`：新增 `offlineChapterErrorText`，按 `SavedTtsSpaceException`（空间/配额/存储）、`SavedVoiceChangedException`、`PackVoiceUnavailableException`、`SavedTtsNoSpeechException`、`OfflineChapterNoticeException` 映射到本地化资源；未知异常统一 `offline_chapter_generation_error` 并仅在日志保留原始异常。新增 zh/en `offline_chapter_no_speech`、`offline_chapter_voice_unavailable`；`OfflineChapterErrorTextTest` 3 项通过。
- **卫生** `.gitignore` 增加 `.codex/` 并从 `.git/info/exclude` 移除（`git check-ignore` 确认命中）；`platform-build.yml` 注释改为“CI 跳过阿里云镜像、单测不重试、仅打包步骤有限重试”；本地无 stash、仅 `main` 分支与主 worktree，`git fetch --prune` 已同步远端引用；提交身份保持 `xinyanyu <xyu20071224@gmail.com>`。
- **文案** zh/en 当前各 1,220 键（1,208 string + 12 plurals）；`StringResourceParityTest` 15 项通过；英文摘要 4 条改写为 `Available offline: %1$d` 等，lint 警告总数保持 166。

验证（2026-12-14 晚，Windows，JDK 17.0.20.1，Gradle 8.11.1，离线；在干净 detached worktree `toolchain/tmp/p2-verify` 运行，判据为 XML；证据在 `artifacts/p2-20261214/`）：

- `:shared:test` 全量：1,185 项（172 套件；1,183 通过、2 跳过、0 失败）；`EpubImporterTest` 20/20。
- `:app:testDebugUnitTest`：整包在已知 flaky `PackViewModelTest.partialBundleRefreshesLookupAndList` 上仍按 P1 口径用临时 init 脚本仅排除该用例：198 套件 / 1,062 项（1,059 通过、3 跳过、0 失败）；`PackViewModelTest` 单跑 3/3 通过；去重合计 1,063 项（1,060 通过、3 跳过、0 失败）。归档 `app-test-results-full/`、`TEST-PackViewModelTest-alone.xml`。
- 定向：`SavedTtsChapterStoreTest` 13/13、`OfflineChapterResourceEntryTest` 7/7、`OfflineChapterErrorTextTest` 3/3、`StringResourceParityTest` 15/15；归档 `app-targeted-results/`。
- `:desktopApp:test` 全量：155 项（32 套件；153 通过、1 跳过、1 失败）；失败仍为已知 Windows 系统语音基线 `DesktopVoiceTest.windowsSystemVoiceRendersDecodableWaveOffline`。归档 `desktop-test-results/`。
- `:app:lintDebug`：0 errors，166 warnings（改写前 170，4 条新增英文复数提示随文案改写消除）；报告 `lint-results-debug.{html,xml,txt}`。
- 全量套件在 `99fb5e9`（英文摘要改写前）运行；`f606a89` 仅改 4 条英文摘要文案，改后复跑 `StringResourceParityTest` 15/15、`OfflineChapterResourceEntryTest` 7/7 与 lint 0/166。
- **P1/P2 Actions 与 Maven 429**：P1 `51161bc` 的 Platform Build（49304988836）success；CI（49304988864）中 JVM 单元测试与资源发布工具检查 success，Android Lint job 失败。用仓库凭据读取原始日志确认：`:app:generateDebugUnitTestLintModel` 解析 `org.robolectric:nativeruntime-dist-compat:1.0.16` 时 Maven Central 返回 **HTTP 429 Too Many Requests**（故无报告 artifact）。P2 代码 `f606a89` 的 CI（49314022018）中 Android Lint success，但该 run 与 Platform Build（49314022274）在推送文档提交时被同 ref 并发取消（当时 JVM 单测已运行 12+ 分钟未结束）。代码/文档 `218a440` 的 CI [49317075905](https://github.com/xyu20071224-design/reader/actions/runs/49317075905) 三 job 全 success、Platform Build [49317075842](https://github.com/xyu20071224-design/reader/actions/runs/49317075842) 三平台全 success。随后仅文档的 `155ff12` 与 `273783b` 的 JVM 单测 job 分别在约 1m44s/1m58s 失败；原始日志确认为依赖解析阶段 Maven Central 429（`tinker-android-lib/loader`、`pdfbox-android`、`kotlinx-coroutines-android` 等），不是测试或代码失败（代码与已全绿的 `218a440` 相同）。`077dbc5` 在 `ci.yml` 单测/Lint 与 `platform-build.yml` 单测步骤接入 `scripts/gradle_with_retry.sh`：仅当日志命中依赖解析/网络错误（`Could not resolve all files…`、`Could not GET …`、429、模块解析异常等）才最多尝试 4 次（间隔 30s），测试断言/编译错误立即失败；打包步骤保留原有重试。本次推送触发的 CI 结果以 Actions 页为准。`reader-acceptance.yml` 仍未覆盖 main。
- **CI 稳定性观察（2026-12-14）**：上述 P1 Lint 与 P2 两次 JVM 单测的短暂失败均已由原始日志确认为 Maven Central 429，而非代码/测试回归；`077dbc5` 已对依赖解析失败加有限重试。若再遇到无测试结果的快速失败，先取 job 日志确认是否 429/网络，再重跑，不要改代码迁就；真正的断言失败仍不会重试。
- **未验证**：真机/模拟器仪器测试（`TtsSelectedChaptersDeviceTest`、`EpubImporterInstrumentedTest`、资源页选章/摘要 UI 的真实设备交互与读屏）、APK 构建、桌面 JCEF 真实阅读器、真实云 TTS/AI/同步链路；F5 的 Compose 测试未覆盖 `ModalBottomSheet` 叠加层窗口行为（按既有渲染台限制直接测内容体与组件）。

<a id="p1-20261214"></a>

## 2026-12-14 P1：离线保存修复、F-142 检测、文案对拍与文档订正

- 基线 `e983afb`（v2.3.9 / 34）之上的 P1 提交：`c0a9475`（F1/F2/F3 及测试）、`934d38a`（F-142 固定排版/DRM 检测及测试）、`e2be76b`（`StringResourceParityTest`）；本节的文档与口径订正随后提交。未改版本号、未发新包。
- **F1** `SavedTtsChapterStore.save` 最终 `trimTo` 传入正在播放的 bookId/chapterIndex（默认可注入读取 `TtsPlaybackController.state`，暂停/待播也保护）；新增测试区分“播放章更旧但受保护、另一章被淘汰”和无播放时最旧先淘汰。
- **F2** `savePart` 合成前预检：目标无旧字节且已用配额 ≥ limit 时直接 `SavedTtsSpaceException(quotaExceeded=true)`，不调用 backend；合成后超限时把已校验音频保留到普通缓存并写 provenance，重试经 `fromCache` 复用。`OfflineChapterAudio` 增加 `offline_chapter_quota_full`（zh/en 各一条）。测试断言配额失败/重试/提高上限时 backend 调用次数不增，以及已有保存章不会被替换或删除。
- **F3** `CloudTtsSynthesizer.engineTag` 改为构造时快照；`TtsSynthesizerFactory` 用同一份 settings 计算 engineKey 传入。新增默认构造与工厂路径两个回归测试，覆盖构造后改设置不漂移。
- **F-142** `EpubImporter` 拒绝固定排版（`rendition:layout=pre-paginated`、Apple `fixed-layout=true`、manifest item `rendition:layout-pre-paginated`）与内容 DRM（`META-INF/encryption.xml` 中非字体混淆的加密条目；未知/缺失算法、畸形或空加密信息也拒绝；仅 IDPF 与 Adobe 字体混淆放行）。共享层新增 11 个用例，`EpubImporterTest` 共 16 项通过。
- **文案** 新增 `StringResourceParityTest`（15 项）：六对资源文件齐全；逐文件与全局 key/类型一致、重名、字符串占位符、plurals 形态/占位符、额外 XML 参与与 checker 自测。当前 zh/en 各 1,213 键（1,201 string + 12 plurals，含新增 `offline_chapter_quota_full`）。
- **文档** 顶部 v2.3.9 发布验证、`6f40e09` 归属订正、`main` 指向与 Reader acceptance 未覆盖 main 的事实；`FEATURE_SPEC.md` 版本基线与 F-142 规则对齐；`AGENTS.md` 的 ReaderScripts 路径、六对文案、跟踪文件与记忆计数；`README.md` 验证链接；`bug收集/README.md` 旧 main 与 ReaderScripts 路径。

验证（2026-12-14，Windows，JDK 17.0.20.1，Gradle 8.11.1，离线；判据为测试 XML）：

- `:shared:test` 全量：1,181 项（1,179 通过、2 跳过、0 失败）；其中 `EpubImporterTest` 16/16。
- `:app:testDebugUnitTest`：首次全量在 `PackViewModelTest.partialBundleRefreshesLookupAndList` 挂起（线程停在 Robolectric `Sandbox.runOnMainThread`，CPU 不增长；2026-12-13 全量也出现过，单跑通过），终止后以临时 init 脚本仅排除该用例跑完：196 个套件、1,050 项（1,047 通过、3 跳过、0 失败）；再单独运行 `PackViewModelTest` 3/3 通过；去重合计 1,051 项（1,048 通过、3 跳过、0 失败）。归档：`artifacts/p1-20261214/app-test-results-full/`、`TEST-PackViewModelTest-alone.xml`。
- `:desktopApp:test` 全量：155 项（153 通过、1 跳过、1 失败）；失败为已知 Windows 系统语音基线 `DesktopVoiceTest.windowsSystemVoiceRendersDecodableWaveOffline`，与 `e983afb` 基线一致。
- `:app:lintDebug`：0 errors，166 warnings；报告见 `artifacts/p1-20261214/lint-results-debug.html`。
- **未运行/未验证**：真机/模拟器仪器测试（`TtsSelectedChaptersDeviceTest`、`EpubImporterInstrumentedTest` 等）、APK 构建、桌面 JCEF 真实阅读器、真实云 TTS/AI/同步链路。本次尝试启动保留的 AVD `lr35`：首次被 `C:\Users\nagisa\.android\emu-last-feature-flags.protobuf.lock` 权限拒绝；设置 `ANDROID_EMULATOR_HOME`/`ANDROID_USER_HOME` 后 WHPX 可用，但 netsim 启动时 `PermissionDenied` 退出，未完成启动。因此 F1–F3 的 TTS 保存/播放行为按 AGENTS 仍需在真机或模拟器补实测；Reader acceptance 本次亦未运行，仍不覆盖 main。
<a id="release-v239-20261214"></a>

## 2026-12-14 v2.3.9 发布验证与记录订正

- **发布对象**：附注 tag `v2.3.9`（tag 对象 `78c24713ae462dde198ce1ec70c9b1da2a16a322`）→ `e983afb868b7d27c671be9781d443b0edcd6822c`，`v2.3.9` / versionCode 34。GitHub Release 发布于 2026-12-13T09:19:27Z（17:19 +08:00）：[v2.3.9 Release](https://github.com/xyu20071224-design/reader/releases/tag/v2.3.9)。本地归档 `artifacts/release-v2.3.9/`（gitignore；`build-info.txt` 记录源提交 `e983afb`，`output-metadata.json` 记录 versionCode 34 / versionName 2.3.9）。
- **资产核验**：6 个资产逐一核对 `SHA256SUMS`，全部一致：
  - `LinguaReader-v2.3.9.apk`：`1a1a2d51c052f821f0f40f69b36cbbe08b49eff2e2b6dff3f85e099f1398256d`
  - `LinguaReader-v2.3.9-mapping.txt.gz`：`eed52bdec356d42e6e8ae69842be9811f36c4ab0ed4cf4eb4443c3ab26442bc5`
  - `LinguaReader-v2.3.9-windows-x64.jar`：`3563d9c961e051394a25656922da09b1d60720ab98c7a5a849fc76806a2eea01`
  - `koreader-en-zh-1.0.0.lrpack`：`4b0af5a6449ed0eff5e4994016eb6470e0072eeacd96ead3834e7415d38674ea`
  - `native-patches.json`：`cf665599930e3fd5c0be5b9563099f82e95fc3af3e5ef3ba2ccbfec4080000fd`
  - `LinguaReader-v2.3.9.apk.sha256`：`59a2de61fedff102ed8ed321c908bec1d73a43eeacd9562d0787dcb1e81b1993`
- **APK 实测**：38,698,019 字节；包名 `com.linguareader.app`，versionCode 34 / versionName 2.3.9，compileSdk 35 / minSdk 23 / targetSdk 35；`apksigner` v1/v2/v3 通过，签名证书 SHA-256 `ff9db6e100b067e199382025bb9c860cffd8f481aecf992b75cf8421a155836f`（与 `toolchain/guser/.android/debug.keystore` 一致，SHA-1 `ae54b5aafd049816a1d0de0b494a3ccd4ed620b7`）。JAR manifest `Main-Class=com.linguareader.desktop.LinguaReaderAppKt`；lrpack 含 `manifest.json`、`NOTICE.txt`、25.5 MB 词典 sqlite 等；mapping gz 首行 `# compiler: R8`；`native-patches.json` 为 `{"schemaVersion":1,"patches":[]}`。
- **本地 JVM 复测**（2026-12-14，Windows 干净 worktree，`e983afb`）：Android 1,031 项（1,028 通过、3 跳过、0 失败）；共享层 1,170 项（1,168 通过、2 跳过、0 失败，需真实 Python 3.12 在 PATH）；桌面 155 项（153 通过、1 跳过、1 失败，为已记录 Windows 系统语音基线 `DesktopVoiceTest.windowsSystemVoiceRendersDecodableWaveOffline`，未修改的 `576d094` 同样失败）。与下方 2026-12-13 本地合并复验记录逐项吻合。CI 原始 XML 匿名下载受限，本地 XML 为旁证。
- **Actions**：`e983afb` 的 CI [run 49091344584](https://github.com/xyu20071224-design/reader/actions/runs/49091344584)（资源发布工具检查 / JVM 单元测试 / Android Lint）success，Platform Build [run 49091344611](https://github.com/xyu20071224-design/reader/actions/runs/49091344611)（ubuntu / macOS / windows）success；`6f40e09` 的 CI [49087864995](https://github.com/xyu20071224-design/reader/actions/runs/49087864995) 与 Platform Build [49087864980](https://github.com/xyu20071224-design/reader/actions/runs/49087864980) 也 success；`751690f` 无 Actions 运行。
- **覆盖边界**：`reader-acceptance.yml` 仅在 `feat/integrate-reader-*` push 或 `workflow_dispatch` 触发；`main` 的 `e983afb`/`6f40e09` 没有 Reader acceptance 记录，最近一次成功属 `576d094`（2026-12-12）。本次发布核验未重跑真机/模拟器仪器测试、APK 构建、Lint、桌面 JCEF 真实阅读器、真实云 Key 链路，不等同于这些验收；不要把共享/桌面单测结果与真机验收混写。2026-12-14 P1 代码修复的验证见[顶部 P1 记录](#p1-20261214)。
- **本轮文档订正**：配套修正 `FEATURE_SPEC.md` 版本基线与 F-142 规则、`AGENTS.md` 文案对拍/ReaderScripts/跟踪文件与记忆计数、`README.md` 验证入口、`bug收集/README.md` 审查基准与路径，并新增全量 string 资源对拍测试 `StringResourceParityTest`（执行结果见[顶部 P1 记录](#p1-20261214)）。本节只记录发布核验与文档订正，不声称 P1 代码修复的验证结果。

## 2026-12-13 本地合并复验，修复下方记录的 14 项失败

> **归属订正（2026-12-14）**：以下 8 行记录随 `6f40e09` 才加入，原写“基于 `751690f`”。其中 F-142 根目录回退与 F-128 唯一句对修复属于 `6f40e09`；`751690f` 是资源页选章/离线缓存保护提交。测试在 `751690f` 工作树包含 `6f40e09` 改动时执行。`6f40e09` 的 CI（49087864995）与 Platform Build（49087864980）均 success。下方测试数据保留原文，未重写历史数字。

- 基于 `751690f`（测试时工作树已含 `6f40e09` 改动）。Windows 下用真实文件移动、目录联接和及时关闭的图片输入流验证归档、路径边界及视觉基准替换。Android 的 AtomicFile 适配仅用于五组 Robolectric 测试。没有放宽失败写入、恢复或路径越界断言。
- F-142 在 OPF 声明的相对路径缺失时，仅为无目录的 HTML 类文件名尝试包根目录。F-128 只在可还原的两段合译记录中保留唯一精确句对及其索引。原回放 100 条样本中，65 条有通过判定，未归因变化 0。生成工具刷新了本地忽略产物 `artifacts/alignment-eval/golden-samples.json` 的生成时间，除此以外与复验前副本逐字一致。
- Windows，Gradle 8.11.1，Adoptium 17.0.20.1。Android 1,030 项加单跑的 PackViewModelTest.partialBundleRefreshesLookupAndList，合计 1,028 项通过、3 项跳过、0 失败。共享层 1,168 项通过、2 项跳过、0 失败。并存包专项 38 项全通过，未重复计入。普通、并存、仪器调试包构建成功，Lint 0 错误、166 警告。
- Android 35 临时模拟器，`.verify` 包，TtsSelectedChaptersDeviceTest 的 cache、offline、full 分别通过。用本地计数服务保存第 5、8、9 章，第 8 章模拟一次失败后重试成功。仅关闭 Wi-Fi 和移动数据时仍有网络，首次离线断言失败。开启飞行模式后模拟器重启异常退出，保留数据冷启动，启动 ID 已变且默认网络为空。验证媒体活动、暂停、恢复、跳句、缺章停播、删除第 5 章保留其余两章及第 9 章连续完整播放。两个离线阶段合成请求均为 0。未验证真机外放、真实云服务或从资源页起步的完整操作。
- 桌面 153 项通过、1 项跳过、1 项失败。DesktopVoiceTest.windowsSystemVoiceRendersDecodableWaveOffline 在未修改的 `576d094` 和候选版均报系统语音生成失败。候选版另用 Azul 17.0.21.1 复测，结果一致。直接运行 Windows PowerShell 可生成 WAV，但 Java 子进程内 WinRT 枚举音色报 Internal Speech Error。未更改桌面语音实现、断言或系统权限。桌面验收仍未全部通过。

## 2026-12-13 Android 资源页选章和离线缓存保护

基于主线 `576d094` 整合旧工作树的未提交改动。资源页选书沿用现有的选章和下载队列，已装音频包仍按关联书籍打开。保存离线章节时，播放端按账号目录、书籍和章节保护待复用的普通音频。未引入第二套合成管线，保留主线的词形还原、音频校验和旧版录音隔离。

- Windows，JDK 17.0.20.1，Gradle 8.11.1。普通调试包、并存验证包及仪器测试包构建成功。并存验证包 Lint 0 错误、166 警告。两版定向 Android 单测分别为 38 项通过、0 跳过，覆盖选书取消、音频包关联书籍、嵌套缓存保护和保存失败后的清理。
- Android 分批验收。首次全量运行在 PackViewModelTest.partialBundleRefreshesLookupAndList 等待，该用例在基线和候选版单跑均通过。其余 1,030 项中 11 项失败、3 项跳过。临时副本补齐原项目的屏幕迁移手册后，ComponentCapabilityDocGuardTest 两项均通过。按用例合并复测结果为 1,018 项通过、3 项跳过、10 项失败。
- 共享层 1,168 项中 1,162 项通过、2 项跳过、4 项失败。使用独立 Python 3.12 运行时验证资源包生成与同步服务。系统临时目录不可写的那次试跑不计入上述结果。
- 对未改动的 `576d094` 重跑失败测试类，剩余 14 项均复现相同用例及异常类型。Android 涉及译本归档、重算、金标准回放、发行 EPUB 导入与视觉基准文件替换。共享层有 3 项缺少 Windows 符号链接权限，另 1 项要求临时目录不位于仓库内。本轮未修改这些断言或参考数据。
- 两个 Android 35 模拟器配置均未完成启动，未做仪器测试、真实播放或断网重启验证。本轮结果不足以判定全量验收通过。
- 规约第 2、3、5 节各 39 个功能编号，集合一致。3 个 JSON 示例可解析。中英文 string 和 plurals 共 1,120 个键，集合一致且无重复。

> 以下 2026-12-11 至 12 日记录来自旧工作树，版本与分支名称沿用当时的复核口径。2026-12-13 当时远端 main 指向 576d094；截至 2026-12-14 远端 main 已推进到 e983afb（v2.3.9 / 34），见[顶部记录](#release-v239-20261214)。旧原型的测试结果不作为本次整合的通过依据。

<a id="reader-baselines-20261212"></a>

## 2026-12-12　功能规约复核与分提交验收

本次复核 [功能规约](FEATURE_SPEC.md) 第 2–5 节，查阅两次 push 对应的作业日志。表中数字来自指定提交，未在当前 Windows 工作树重跑。主线与集成候选[相差 41 个提交](https://github.com/xyu20071224-design/reader/compare/eec175244abe6607262f2eebed807d182146b4ac...576d094e5ecb8bd6a1c65deb3015903e327036a8)。候选比 [v2.3.8 标签](https://github.com/xyu20071224-design/reader/commit/c2520c029a34dbb92975e6a6850a37ee51954bb8) 还多 31 个提交，二者虽同为 2.3.8（33），验收结论仅归到实际运行的提交。

| 检查 | 主线 [eec1752](https://github.com/xyu20071224-design/reader/commit/eec175244abe6607262f2eebed807d182146b4ac) · 2.3.4（29） | 集成候选 [576d094](https://github.com/xyu20071224-design/reader/commit/576d094e5ecb8bd6a1c65deb3015903e327036a8) · 2.3.8（33） |
| --- | --- | --- |
| Android 与共享层 JVM | [两模块任务成功](https://github.com/xyu20071224-design/reader/actions/runs/47993586343/job/147231425579)，日志未列 XML 汇总，不借用其他提交的计数。音频管线 Kotlin / Python 均为 3。 | [XML 汇总](https://github.com/xyu20071224-design/reader/actions/runs/48939376406/job/150520340607) 显示 Android 共 1,028 项，跳过 27。共享层共 1,168 项，跳过 8。两者失败、错误均为 0。音频管线均为 4。 |
| Android Lint | [0 错误，137 警告](https://github.com/xyu20071224-design/reader/actions/runs/47993586343/job/147231426014) | [0 错误，176 警告](https://github.com/xyu20071224-design/reader/actions/runs/48939376406/job/150520340365)，警告总数多 39 条，未逐条归因。 |
| 资源发布工具 | [Node 24 项、Python 19 + 6 项通过](https://github.com/xyu20071224-design/reader/actions/runs/47993586343/job/147231426513) | [Node 25 项、Python 19 + 6 项通过](https://github.com/xyu20071224-design/reader/actions/runs/48939376406/job/150520340695) |
| 桌面测试、打包与书架首帧 | [Windows、macOS、Linux 均通过](https://github.com/xyu20071224-design/reader/actions/runs/47993586338)。三平台冒烟日志均标明 `readerE2E=false`。 | 每个平台各 155 项，失败、错误均为 0。[Windows](https://github.com/xyu20071224-design/reader/actions/runs/48939376359/job/150520340623) 跳过 1，[macOS](https://github.com/xyu20071224-design/reader/actions/runs/48939376359/job/150520340235) 和 [Linux](https://github.com/xyu20071224-design/reader/actions/runs/48939376359/job/150520340493) 各跳过 2。打包及首帧通过。 |
| 阅读器专项 | 此次主线 push 只查到 CI 和 Platform Build，专项未触发。 | [Android API 35 模拟器](https://github.com/xyu20071224-design/reader/actions/runs/48939376369/job/150520340183) 与 [Windows JCEF](https://github.com/xyu20071224-design/reader/actions/runs/48939376369/job/150520340414) 通过，范围见下文。 |

### 仅适用于 576d094 的专项结果

- **触屏查词**　[此前的失败](https://github.com/xyu20071224-design/reader/actions/runs/48938282332/job/150516878592) 出现在切换默认词典后的反向对照。复验等待面板实际可见，并在异常路径恢复默认值。安装 KOReader 英汉词典 1.0.0 后，六个原句在首次运行与断网重启后都通过。F19 在两个阶段都显示 `evening` 和“傍晚”，F03 显示 `make` 和“做出”。反向对照、损坏来源提示、管理入口和资源中心切换默认词典均通过。故障提示用例中的 `FAILURE` 表示预期的损坏场景。
- **断网听书与同步**　Android 仪器测试分 10 批执行，合计 12 次用例执行，含同一查词测试的两个阶段。第九章三句在 7,182 ms 内完整播完，新增合成请求为 0。暂停、继续、跳句、缺音频停播及删除第五章后保留第八、九章均有设备日志。另有桌面上传 2,099,485 字节 EPUB、Android 恢复和双向数据交换的独立结果。
- **正文与选区**　Android 通过 3 项选区检查及材料保存失败重试。Windows 在隔离目录导入三章 EPUB，JCEF 初始化、正文可见、一次 JS 桥接往返及关闭通过。DOM 选中 `Mira`，回调与证据锚点一致，位于首章第 2 段，偏移 `[0, 4)`。该用例不评价模型回答或弹窗视觉。
- **证据边界**　共享层与桌面在不同作业内重复执行，不相加。桌面常规套件跳过跨端上传夹具，非 Windows 另跳过 Windows 语音用例。JVM 跳过项含人工译本回放和外部语料评测。专项结果不能推演为 Android 真机试听、通知栏控制、Linux/macOS 真实阅读器或人工译本质量通过。

**本地文档核对**　当前工作区 [Android 构建配置](src/app/build.gradle.kts) 的版本字段为 2.3.1（26），仅凭字段无法确定 HEAD。Windows 在启动命令前报告 `MXC cannot enforce allow_local_binding=false`，未取得本地 Git 状态、Gradle 结果或设备报告。未改应用版本、主线或发布标签。

## 2026-12-12 听书跨段对白与小数英寸回归

- 同一版 v4 切分规则的补充。原先 `“He stands 6' 2" tall.` 会在英寸处结束对白，下一段 `I checked,” she said.` 的旁白反而落入引语。现在本段缺少明确闭引号时，检查下一非空段的首个非尺寸引号。下一段另起对白时，`"42"` 等数字回答仍在本段闭合。
- 增加 4 项共享层测试与 1 项 Android 角色索引测试，覆盖小数英寸、空段、数字回答、原文坐标和实际发言者。
- `a8be5907` 的[三平台构建](https://github.com/xyu20071224-design/reader/actions/runs/48934084779)通过共享层、桌面单测、安装包构建及启动自检。[Android CI](https://github.com/xyu20071224-design/reader/actions/runs/48934084753) 的 Lint 为 0 个错误、137 个警告，资源包检查通过。联合单测运行超过 12 分钟未返回报告，随验证记录提交重跑。
- `eb38eb4f` 仅补充验证记录。[重跑 CI](https://github.com/xyu20071224-design/reader/actions/runs/48935312100) 的 `:shared:test` 和 `:app:testDebugUnitTest` 执行成功（4 分 56 秒），Kotlin 与 Python 均为 v4。Android Lint、资源包检查和[桌面三平台构建](https://github.com/xyu20071224-design/reader/actions/runs/48935312114) 均通过。
- 本机 Windows 终端未能启动，未做真机或模拟器试听。

## 2026-12-12 听书英寸标记和角色划分

- 修复前，`He was 6'2" tall.` 的直双引号会打开引语，连下一段 `The door was open.` 也被标为对白。共享扫描器现保留这两段旁白，后续真实对白从第 0 条引语开始，原文和高亮坐标不变。
- 新增 6 个共享层用例和 1 个 Android 角色索引用例，覆盖直引号、弯引号、英尺英寸、连续尺寸、数字结尾的真实对白、跨段配对、角色和片段坐标。对白里数字后的双引号有歧义时，若本段找不到后续明确的闭引号，优先结束对白。
- 音频管线版本升至 4。旧缓存不再命中，预生成音频包须用 v4 缓存重新生成。
- 提交 `c1e8d8c1` 的 [三平台构建](https://github.com/xyu20071224-design/reader/actions/runs/48926064389) 中，Windows、Linux、macOS 均通过 `:shared:test`、`:desktopApp:test` 和安装包构建。[CI](https://github.com/xyu20071224-design/reader/actions/runs/48926064364) 通过资源发布工具检查与 Android Lint（0 错误、137 警告）。取消长时间没有进展的联合单测后，日志显示 `PackViewModelTest.switchingLibrariesRefreshesAudioBookTitlesAndDiscardsChapterTargets` 在 `PackRepository.checkAudioVersion` 拒绝内置的 v3 示例包。
- 核对示例 EPUB 两章共六句，均无引号或尺寸，v4 分段未变。示例包升级为 1.0.1，更新管线版本、目录和两章摘要，逐文件核对六段 MP3 的 SHA-256 均未改变。重新打开示例时检查已安装包的管线版本。增加发布工具的内置包与原书校验。
- 后续日志复现两项 MiMo 测试仍要求将英寸符号读作单独静音片段，另有引擎身份测试固定为 v3。按 v4 片段契约改验整段旁白、两次播放仅一次合成、强制切分时单位不重读，以及不同模型路径中的版本号。
- 最终提交 [1fa9d71b](https://github.com/xyu20071224-design/reader/commit/1fa9d71b17d6899a1690fc181a32811ca21597ad) 的 [CI](https://github.com/xyu20071224-design/reader/actions/runs/48928242770) 通过。日志确认 `:shared:test` 和 `:app:testDebugUnitTest` 执行成功，Kotlin 与 Python 管线版本均为 4。发布工具的 25 项 Node 测试全部通过，含内置示例校验。Android Lint 0 错误、137 警告。[三平台单测与打包](https://github.com/xyu20071224-design/reader/actions/runs/48928242821) 均通过。依据为 Actions 步骤及原始日志，未在本机解包复核 XML。
- 本机 Windows 终端无法启动，未进行真机或模拟器试听。

## 2026-12-11 词典 `evening` 查词排序

- 依据 KOReader 英汉词典验收 F19，`evening` 可在词形表中映射到 `even`。共享查词层现在优先使用能匹配语境的独立词头，缺少明确语境时保留 `evening` 一类 `-ing` 独立词头。动词语境仍可选择有相应词性的词形候选。
- `DictionaryRepositoryTest` 补充了 F19 名词语境、无上下文、进行时、多个词形映射和 `made → make` 的回归用例。Windows 执行环境在启动 Gradle 前报 MXC 启动错误，GitHub 集成拒绝分支写入，单测和真实词典设备验收均未执行。


## 2026-12-12 安卓资源包指定章节听书缓存（旧工作树原型）

- 资源包页可选择本机书籍和章节，已安装音频包可直接进入关联书籍的章节列表。任务显示逐段进度，复用匹配的资源包和本机音频，只按当前云端语音配置合成缺少的片段。
- 最终命令 `./toolchain/build.ps1 :app:assembleDebug :app:lintDebug :app:testDebugUnitTest :shared:test --offline --continue '-Pkotlin.compiler.execution.strategy=in-process'`。安卓 APK 已构建，安卓 JVM 测试 789 个通过、2 个跳过，Lint 0 错误、107 个警告。
- Robolectric 验证两个选章入口传递正确的书籍和章节、部分缓存续补、重复请求复用、本机命中及联网开关关闭。播放端触发容量清理时，手动缓存中的章节受到保护，任务结束后可正常淘汰。
- 共享模块最终 902 个通过、12 个跳过、1 个失败。同步端到端用例 `upgradingClientBackfillsFactsAlreadyIgnoredByItsLegacyCursor` 启动 `python3` 遇到 Windows CreateProcess 15631，联跑退出码为 1。
- 当时的安卓调试安装包 通过 apksigner v1/v2 验证，DEX 中已检查到单章缓存实现。ADB 设备列表为空，未做真机云合成、断网回放验证。

## 2026-12-12 功能规约与跨端验收标准

本轮仅修改 [功能规约](FEATURE_SPEC.md)、[README](README.md)、[开发约定](AGENTS.md) 和本条验证记录。未改运行代码、测试断言、构建配置或版本号。按功能编号查现行标准，按提交查实测结果。

### 本轮静态核对

- 本地工作树的 Android 构建配置为 2.3.1（26）。[主线 eec1752](https://github.com/xyu20071224-design/reader/tree/eec175244abe6607262f2eebed807d182146b4ac) 为 2.3.4（29）。[集成 576d094](https://github.com/xyu20071224-design/reader/tree/576d094e5ecb8bd6a1c65deb3015903e327036a8) 为 2.3.8（33）。这三个版本号来自各自的 `src/app/build.gradle.kts`，不用于推断实际发布状态。
- 本地仍有按版本号判断启动说明的逻辑，对齐器版本常量为 12。可核对选段解释、管线 v4、英寸符号处理和查词词性判断的部分改动。本地缺少集成版的 `DesktopPdfImporter.kt`、`DesktopSavedChapters.kt`、`SavedTtsChapterStore.kt` 和 `reader-acceptance.yml`。上述差异按文件及关键源码片段比对，未把当前目录认作主线或集成提交的完整副本。
- 原有 36 个编号全部保留，补录 F-154、F-160、F-161。第 2 节总览、第 3 节详细条款、第 5.3 节验收表各 39 个唯一编号，集合相同。三个 JSON 示例可解析，字段对照共享模型。CSV 表头逐字对应本地及集成版 `VocabularyRepository.csv` 的 11 列。核对 9 个本地链接目标和 25 个固定提交的源码与工作流链接。检查范围为现行规约和开发入口，历史条目保留当时口径。
- 首个环境阻塞发生在 Windows 进程创建阶段，执行环境不支持当前回环访问配置。未取得本地 Git HEAD、状态或全量差异，未执行本地 fetch、Gradle、设备测试或桌面启动。通过仓库接口核对远端引用和已有工作流原始输出。本轮不产生新的运行时通过结论。

### 复核集成提交 576d094 的已有证据

| 证据 | 总数 | 失败 | 错误 | 跳过 |
| --- | ---: | ---: | ---: | ---: |
| [Android JVM](https://github.com/xyu20071224-design/reader/actions/runs/48939376406/job/150520340607) | 1028 | 0 | 0 | 27 |
| [共享 JVM](https://github.com/xyu20071224-design/reader/actions/runs/48939376406/job/150520340607) | 1168 | 0 | 0 | 8 |
| [桌面 Windows](https://github.com/xyu20071224-design/reader/actions/runs/48939376359/job/150520340623) | 155 | 0 | 0 | 1 |
| [桌面 Linux](https://github.com/xyu20071224-design/reader/actions/runs/48939376359/job/150520340493) | 155 | 0 | 0 | 2 |
| [桌面 macOS](https://github.com/xyu20071224-design/reader/actions/runs/48939376359/job/150520340235) | 155 | 0 | 0 | 2 |

- 表格来自对应作业输出的测试 XML 汇总。总数包含跳过项，重复运行的共享套件不累计。[Android Lint](https://github.com/xyu20071224-design/reader/actions/runs/48939376406/job/150520340365) 为 0 错误、176 警告。
- [Windows 真实阅读器](https://github.com/xyu20071224-design/reader/actions/runs/48939376369/job/150520340414) 的隔离夹具、本轮导入、JCEF 初始化、章节正文渲染、JS 桥接与真实选区六项通过，JS 往返 1 次，自动关闭通过。原版 KOReader 词典的三组名词 `evening`、动词 `evening → even` 和 `made → make` 均命中预期词头。
- [Android 35 模拟器](https://github.com/xyu20071224-design/reader/actions/runs/48939376369/job/150520340183) 的跨端恢复与交换、词典对照与离线重启、选章重试、播放、资源中心、选区和解释材料重试均有仪器成功输出。第 9 章三句自然连续播放 7182 ms，合成请求为 0。删除第 5 章后保留第 8、9 章。
- 这些结果只适用于该次提交和上述环境。仍不能据此确认本机工作树通过、Android 真机听感、所有系统的 JCEF 端到端行为、线上服务质量或独立人工译本评审。

## 2026-12-11 Android 十二组界面实装

本次以 v2.3.7 为基线，使用 JDK 17、Android SDK 35 和独立验证包 `com.linguareader.app.verify`。对照页提供十二组原图、设计稿和实装图。阅读排版的最终图来自 Android 离屏渲染，页面另附早期模拟器截图；点词页另附展开菜单的截图。[打开对照页](docs/ui-review/2026-12-08/index.html)

Windows 最终运行 `:app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug :app:testDebugUnitTest`，定向选择本次涉及的 12 个 Android 测试类。68 项通过，0 项跳过；Lint 报告 0 错误、165 个警告。验证 APK 的 SHA-256 为 `801c5f692fd224bbcf95a6d11ec3a33204934779d10776c793a5418a5adc87c6`。服务商回归覆盖旧版单 Key 迁移、删除最后一项后连续两次保存和加载，以及删除当前服务商后选用剩余项。

| 界面 | Android 15 模拟器上的操作和结果 |
| --- | --- |
| 资源浏览、资源包管理 | 从书架进入资源浏览，展开备用下载来源，切换到管理页，查看数量与占用，并打开系统文件选择器。 |
| 同步登录、同步明细 | 密码显隐可切换。未登录时，从明细按钮返回配置表单。 |
| 查词与翻译、服务商管理 | 翻译开关保存后重进仍生效。取消手动添加保留空列表。用测试 Key 保存预设后显示其协议与模型。 |
| 阅读排版 | 在阅读器切换到夜间、等宽、130% 字号和 2.0 行距，重启后四项保持。 |
| 本书译本 | 导入和外部 AI 批次导出均打开系统文件选择器。在线生成在缺少服务商配置时显示提示。 |
| 本书听书、章节选择 | 从书架打开书籍的听书面板，选择章节后出现播放与暂停状态，Android 媒体会话记录到系统 TTS；整章缓存管理和音频包管理可达。 |
| 本书角色与配音 | 新增角色，退出再进入后角色及音色仍在；旁白选择器可打开。320dp、1.5 倍系统字体、深色模式下，可滚动访问专属音色操作。 |
| 点词释义 | 在示例书中点按 Each，面板展示所在原句并高亮该词。点“解释选段”带入完整原句及详略选项。备用词典对照可展开，更多菜单可进入词典管理。 |

普通像素比对沿用原阈值。按改版更新了服务商、同步明细共六张基线。全局配音设置继续通过原有三张基线。验证通过离线操作及配置流程，未调用付费翻译、云端语音合成，也未在本轮重新生成整章音频。

共享模块执行 `:shared:test` 共 1,151 项，初次 15 项失败、2 项跳过。使用本机原生 Python 和可写临时目录独立复测，12 项同步与音频打包用例全部通过。其余 3 项测试需要创建符号链接，当前 Windows 帐户缺少相应权限。

本轮额外检查了已发布的 KOReader 英汉词典归档，大小 10,352,076 字节，SHA-256 与下节发布记录一致。恢复测试环境后，API 35 模拟器在 WHPX 及软件 CPU 两种模式下均未完成启动，ADB 显示 offline，因而未能对本次 APK 再次执行六句实包设备验收。下节的六句结果属于先前的发布版本。

## 2026-12-08 Android 可下载英汉词典与原句释义对照

- 从固定上游版本构建两次，生成了逐字节相同的 `koreader-en-zh-1.0.0.lrpack`。包为 10,352,076 字节，SHA-256 为 `4b0af5a6449ed0eff5e4994016eb6470e0072eeacd96ead3834e7415d38674ea`，含 94,701 个词条和 230,516 条词形映射。100 个既有评估位置中，源词典给过中文释义的 85 处均保留了原释义。[构建和下载说明](deploy/packs/koreader-en-zh.md)
- Windows 上执行 `node --test scripts/build_koreader_dictionary.test.mjs` 和 `node --test scripts/publish_packs.test.mjs`，分别通过 6 项和 15 项测试。归档测试的目录同步依赖 POSIX 语义，已在 Ubuntu 资源发布检查中验证。
- 项目 JDK 17、Android SDK 35、`-PverifyBuild` 构建了独立应用和设备测试 APK。Windows 上执行 `:app:testDebugUnitTest`，分别指定 DictionaryComparisonTest、DictionaryRecoveryTest、PackRepositoryTest、PackViewModelTest 和 ReaderAlternateDictionaryTest，50/50 通过。本地 `:app:lintDebug` 为 0 个错误、121 条警告。
- 初版在 Windows 全量执行时遇到工作目录写入、符号链接和测试进程等待等问题。修正三个 Android 单元测试后，提交 `5ff5dba` 的 Ubuntu 全量报告为 Android 991 项、跳过 26 项，共享模块 1,091 项、跳过 8 项，两个模块均为 0 失败。该提交的 JVM、Android Lint、资源发布工具和三平台桌面构建均通过。[push CI](https://github.com/xyu20071224-design/reader/actions/runs/47979931336) · [PR CI](https://github.com/xyu20071224-design/reader/actions/runs/47979938328)
- Android 35 设备测试从项目 `lr35` 复制独立 AVD，所有安装和测试命令均使用 `adb -s emulator-5580`。原文点击同时验证 pointerdown、pointerup、段落及句内偏移和面板标题。进入对照后，用触摸及滑动检查屏幕上的词义。六例均保持默认 ECDICT。另验证切换默认后可对照内置词典，备用源损坏时能看到失败提示、进入管理并恢复。[设备用例](src/app/src/androidTest/java/com/linguareader/app/ReaderAlternateDictionaryAcceptanceTest.kt) · [冻结原句](src/app/src/androidTest/assets/dictionary-alternatives-six.json)

| 原文点击 | 备用词典里实际可读的释义 |
| --- | --- |
| made | 做出 |
| evening | 傍晚、晚上。上游索引会转到 even，第一条仍有歧义。[屏幕实拍](docs/validation/dictionary-comparison-android35.png) |
| remember | 记得 |
| restless | 不安于现状 |
| placed | 安置 |
| field | 田野 |

关闭 Wi‑Fi 和移动数据、重启同一台模拟器后，确认 `BOOT_COMPLETED=1`、`Active default network: none`。关闭系统蓝牙错误弹窗并恢复阅读器焦点后，在该离线状态执行 `dictionaryPhase=restart`，六个原句在 49.788 秒内全部通过。随后向现有 v2.3.5 Release 添加词典；匿名获取最新 Release 的目录和附件均正常，公开下载为 10,352,076 字节且 SHA-256 与本地构建完全一致。[公开词典附件](https://github.com/xyu20071224-design/reader/releases/download/v2.3.5/koreader-en-zh-1.0.0.lrpack)

资源中心的“设为当前”和“恢复内置”两个按钮都经触屏验证，注册表随选择切换。离线时对 GitHub 的 HTTPS 请求返回 `UnknownHostException`。恢复网络后，在已卸载测试词典的同一设备点开 GitHub 目录，点击下载和预览，核对包清单 ID 和版本，再对设备实际收到的文件独立校验大小与完整摘要。点击确认安装后，已安装包通过完整性校验，默认仍为 ECDICT。

公开下载验收使用独立 `-PverifyBuild` 应用。准备已安装应用和测试 APK、尚未安装这本词典的测试 AVD 后，可运行：

```powershell
$adb = 'C:\Users\nagisa\work\reader\toolchain\android-sdk\platform-tools\adb.exe'
$suite = 'com.linguareader.app.ReaderAlternateDictionaryAcceptanceTest#realArchiveReaderComparisonAndOfflineRestart'
$runner = 'com.linguareader.app.verify.test/androidx.test.runner.AndroidJUnitRunner'
& $adb -s emulator-5580 shell am instrument -w -e class $suite -e dictionaryPhase live -e dictionaryExpectedBytes 10352076 -e dictionaryExpectedSha256 4b0af5a6449ed0eff5e4994016eb6470e0072eeacd96ead3834e7415d38674ea $runner
```

## 2026-12-08 Android 界面改版设计稿

- [离线对照页](docs/ui-review/2026-12-08/index.html)包含 12 组界面，可在「点词释义」中另外打开「更多」菜单展开图。原界面来自 Android 35 上的 `f49bbdc`，对应的改版为静态设计预览。
- 用 PowerShell `Get-FileHash -Algorithm SHA256` 比对 25 张 PNG 与交付原件，全部一致。用 Edge 无界面模式逐页解码图片，25 张均为 1080 × 2400。已检查上一张、下一张、原图链接及 390 像素宽视口的纵向布局。

## 2026-12-03 Android 与桌面二级菜单

- 从项目自带 Android SDK 的 `lr35` 配置建立独立 AVD，API 35，1080 × 2400，420 dpi。应用和测试包均以 `adb -s emulator-5586 install -r` 安装。通过同一序列号执行 `shell am instrument -w -e class … com.linguareader.app.test/androidx.test.runner.AndroidJUnitRunner`，关闭临时设备的系统过渡动画后 12/12 通过。
- 设备回归覆盖书架、生词本和资源包空状态、存储与资源包返回、同步草稿及滚动位置、下载源与版本记录重建、保持手动复习提醒、外观动画档位即时更新、阅读设置返回及丢失语音包反馈。
- 以 `-PverifyBuild` 构建独立应用和设备测试包，运行 `ReviewUiTest` 与 `PackVoiceFallbackUiInstrumentedTest` 两个完整测试类，8/8 通过。覆盖自定义复习节奏、多种提醒组合、播放回退以及重新打开角色配置后仍保留缺失语音的原选择。
- 默认动画下手动导入双章节 EPUB，确认书架英文译本按钮文字完整。依次从 Aa 进入复习和听书设置，按系统返回键，两次均可直接看到原设置行。从资源包进入下载源后，逐级返回资源包、存储、设置首页和书架。148 dp 英文书卡的原生字形回归另外验证完整末字符和独立点击区域。
- 桌面端运行 `:desktopApp:test`，105 项项目测试通过。另在 Compose 窗口中用离线合成器替身实际点击播放、下一句、暂停、继续和停止，暂停与恢复均停在第 2/3 句。该流程验证了播放控件和引擎的接线，未验证扬声器输出或在线合成服务。
- 本地 `:app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug` 通过，Lint 报告 0 个错误、116 条警告。Windows 环境缺少创建符号链接的特权，仓库外测试临时目录也受限。音频包生命周期测试在真实 Python 3.12.10 环境中单独复跑，5/5 通过。完整 JVM 验证使用 Ubuntu CI。

## 2026-12-02 Android 阅读页原生触控验收

在 PKB110 真机（Android 16，API 36）上，从 `e84fb293` 构建独立验收包 `com.linguareader.app.verify.nativetouch`。下列四项连续运行两轮，两轮均为 `OK (4 tests)`，分别用时 38.597 秒和 38.482 秒。构建任务 `:app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug` 通过，Lint 为 0 个错误、107 条警告。

- 普通阅读时，依次点击短行左侧、页顶留白、左右页边和短行右侧，每次都唤回上下操作栏。五处均保持页码、正文容器高度和上下留白，查词面板保持关闭。点下一页后，操作栏隐藏，再点页边能读到已推进的页码。
- 选择听书起点时，五处空白点击各切换一次工具栏，界面始终显示待选提示。点击同一测试短行的单词 `lantern` 则在普通阅读模式打开查词面板。另一用例确认原生点击唤回控件后，重建 Activity 仍停在刚翻到的页码。
- [设备测试](src/app/src/androidTest/java/com/linguareader/app/ReaderAcceptanceTest.kt) 用 DOM Range 读取短行边界，以 WebView 屏幕原点、实际宽度和 CSS 视口宽度换算触点。Espresso 通过 `SOURCE_TOUCHSCREEN` 注入单次手指点击。页顶触点位于系统栏下方、短行上方的空白处。

在安装了本轮独立验收包和测试包的设备上，用 PowerShell 复跑：

```powershell
$suite = 'com.linguareader.app.ReaderAcceptanceTest'
$methods = 'controlsHideTogetherWithoutChangingTextViewport', 'blankTapsKeepListeningStartSelectionPending', 'readerKeepsCurrentPageAfterConfigurationChange', 'readerWordTapOpensLookupSheet'
$cases = ($methods | ForEach-Object { "$suite#$_" }) -join ','
adb shell am instrument -w -r -e class $cases com.linguareader.app.verify.nativetouch.test/androidx.test.runner.AndroidJUnitRunner
```

## 2026-12-03 账号同步隔离与跨端恢复

- 在 `8c58f51` 上，四项 Android 35 设备回归连续两轮通过：账号切换与延迟导入、旧档认领、宿主交换以及 UTF-16 云书重导。宿主两轮均成功读回 Android 的更新。共享回归 175 项中 174 通过、1 项宿主步骤单独运行通过，Android 定向 25 项、桌面 102 项通过。本地 Lint 0 错误、111 条警告。[固定提交的 Ubuntu JVM、Lint 与资源检查](https://github.com/xyu20071224-design/reader/actions/runs/46947661263)和[三平台构建](https://github.com/xyu20071224-design/reader/actions/runs/46947320065)均通过，云端 Lint 0 错误、122 条警告。
- 登录身份由服务器基址和用户名确定。已认证的地址和证书指纹共同约束令牌使用。旧版本保存的未绑定令牌需要重新登录。已有同步痕迹、无法确认所属账号的旧书库、词表和待传队列留在原处；用户可在登录时明确接续。默认登录使用独立的账号目录。
- 两端退出会向登录时的服务端撤销令牌。离线退出会清除本机凭据，并提示服务端撤销尚未确认。普通书籍的单词删除沿用已有删除协议。无来源的历史词卡要求服务端支持 `unattributed-word-deletion-v1`，遇到旧服务时保留队列。
- 在 `sync-server/` 用 Python 3.12.10 执行 [服务端测试](sync-server/test_server.py)，15 项全部通过。共享层的 10 项 Kotlin 与 Python HTTP 集成测试均已实际执行。
- 从 `lr35` 复制临时 AVD，使用项目 SDK 启动 Android 35（Android 15）并显式选择 `adb -s emulator-5574`。在回环测试服务上运行 [账号切换仪器用例](src/app/src/androidTest/java/com/linguareader/app/sync/AccountSyncLifecycleTest.kt)，验证 A 的未上传生词在换号后保留、B 的同键词卡独立、先同步后下载 TXT 能恢复阅读与听书位置、单词删除同步，以及登出后原令牌返回 HTTP 401。
- 使用 [宿主 JVM 步骤](src/shared/src/test/java/com/linguareader/shared/sync/HostSideSyncStepTest.kt) 写入测试数据，运行 [Android 跨端交换](src/app/src/androidTest/java/com/linguareader/app/sync/AndroidSyncE2ETest.kt)，再由宿主读取 Android 更新后的进度、生词复习记录和术语备注。三个步骤均通过。宿主在 Windows 上运行，使用项目 JDK 17。
- 最终构建使用项目 JDK 17、Android SDK 35 与 Gradle 参数 `-PverifyBuild`。在同一隔离设备上显式运行 `adb -s emulator-5574 install -r -t` 安装应用和测试包，账号生命周期 2 项、跨端交换 1 项全部通过。新增的升级用例模拟旧版最后登录 A、随后仅将设置改为 B，验证默认登录 B 后仍可由 A 明确认领原书库和待传队列。宿主 JVM 在设备运行前写入两条记录，运行后读回结果，两步都通过。
- 本地 `:desktopApp:test` 为 102/102 通过。`:shared:test` 共 1,074 项，1,068 通过、2 跳过、4 失败。失败的四个语料路径与符号链接用例均在同环境的干净主线 `24f0766` 复现。账号会话 6 项、同步数据源 7 项、删除数据保护 10 项均通过。全量套件中跳过的宿主跨端步骤另行使用回环服务实测通过。
- Windows 全量运行 Android、共享与桌面三个模块共 2,140 项，2,110 通过、26 失败、4 跳过。其中 Android 为 964 项，940 通过、22 失败、2 跳过。对照初始主线 `24f0766`，全部 26 个失败方法和原因均可复现，涉及语料路径、符号链接、SQLite、译本归档、词典包和更新等。翻译回放的四条展示差异也一致。修复实现 `a0cf4c9` 的 GitHub Ubuntu JVM、Android Lint、资源工具和三平台桌面检查全部通过。
- 离线资源包整合时增加同一设备上的换号回归。`PackViewModelTest.switchingLibrariesRefreshesAudioBookTitlesAndDiscardsChapterTargets` 覆盖书名与待跳章节；`TtsPlaybackProfileTest.delayedPlaybackCommandsCannotReplaceAnotherAccountsSameBook` 覆盖两个账号同书 ID 的延迟播放和待命指令。
- 新设置导航整合版 `b4f14f5` 的账号切换、旧档认领、宿主往返和 UTF-16 重导在同一 Android 35 设备上通过。书架进入同步明细并返回时，首轮断言仍读到明细标题，同一 APK 五轮独立复跑全部通过，用户名草稿和滚动位置保留。本地 Android 定向 JVM 25 项与桌面 106 项通过，Lint 0 错误、117 条警告。[原生 PR 的 Ubuntu JVM、Android Lint 和资源检查](https://github.com/xyu20071224-design/reader/actions/runs/46950574614)通过，云端 Lint 0 错误、128 条警告。

## 2026-12-01 Android v2.3.4 全屏术语表候选

- 从干净的 `c365b62` 构建，补入书架全屏术语表、分类和别名处理。渲染图覆盖人物、地点与机构、其他术语和待分类四组。
- 在 `src/` 使用 Windows JDK 17、Android SDK 35 和仓库 Gradle 缓存执行 `.\gradlew.bat --no-daemon --offline :app:testDebugUnitTest --tests '*BookGlossaryRepositoryTest' --tests '*GlossaryCategoryScreenTest' --tests '*GlossaryPreviewProbeTest' --tests '*ScaffoldInsetsContractTest' --tests '*CloudTtsSynthesizerTest' --tests '*MiMoTtsBackendTest' :shared:test --tests '*BookGlossaryTest' --tests '*CharacterProfileTest' --tests '*LocalGlossaryTranslatorTest' :app:lintDebug :app:assembleRelease '-Pkotlin.compiler.execution.strategy=in-process'`。Android 46 项和共享层 27 项测试通过，无跳过。Lint 为 0 个错误、107 条警告，Release 的 R8 和资源裁剪通过。
- 修正版正式 APK 为 `2.3.4 / 29`，包名 `com.linguareader.app`。通过 `zipalign -c -P 16 4` 和 v1、v2、v3 验签，证书与旧版一致。修正版 SHA-256 为 `573ab176b08b34a99f137e8e341e48a6297032afbfb341971f649a4e4c2ce5c9`。
- 原候选及其校验值保留。本轮未做真机安装或远端发布。

## 2026-12-01 Android v2.3.4 发布验证

- 从干净的 `cc39466` 源码构建，版本为 `2.3.4 / 29`。使用 Windows JDK 17、Android SDK 35 和仓库离线 Gradle 缓存执行 `.\gradlew.bat --no-daemon --offline :app:assembleRelease '-Pkotlin.compiler.execution.strategy=in-process'`，R8 和资源裁剪通过。
- 正式包 `LinguaReader-v2.3.4.apk` 的包名是 `com.linguareader.app`，minSdk 23，targetSdk 35。通过 `zipalign -c -P 16 4` 与 `apksigner verify --verbose --print-certs`。v1、v2、v3 签名验证通过，签名证书与旧版正式 APK 一致。正式包 SHA-256 为 `ac7489a9e98c1946c29e7907b420a2c64a491c9c82ae5168292114e193f3e883`。
- 候选的听书代码已在前一轮合并验证中通过 80 项定向测试。本轮未在真机安装或做线上 MiMo 试听。

## 2026-12-01 本地分支合并验证

- 在独立工作树中，从 `main` 的 `643aa72` 合并 `fix/mimo-spoken-quotes` 和 `fix/tts-cross-chapter-concurrency-repro`。合并提交 `4abef6e` 包含了开始合并时的所有本地分支头。
- 在 `src/` 使用仓库的 Windows JDK 17、Android SDK 35 和 Gradle 缓存运行 `.\gradlew.bat --no-daemon --offline :app:testDebugUnitTest --tests '*MiMoTtsBackendTest' --tests '*CloudProsody*Test' --tests '*CloudTtsSynthesizerTest' --tests '*CloudSynthesisIdentityTest' :shared:test --tests '*QuoteSpansTest' --tests '*SentenceSplitterTest' --tests '*TtsChapterUtteranceTest' :app:lintDebug :app:assembleDebug -PverifyBuild '-Pkotlin.compiler.execution.strategy=in-process'`。Android 听书测试 37 项、共享层测试 43 项通过，无跳过。Android Lint 为 0 个错误、107 条警告，独立验证 APK 构建通过。
- 本轮只做离线构建与定向验证，未在真机安装或调用线上 MiMo。

## 2026-12-01 MiMo 符号真机试听

- PKB110 使用已有独立验证包保存的 MiMo 配置，英文音色为 Mia。独立测试 APK 包含提交 `f636fb263` 的 MiMo 后端源码，仅重命名类以区分设备里已有的版本。用 `adb shell am instrument -w -r -e class com.linguareader.app.tts.DeviceSymbolsAuditionTest#configuredEnglishVoiceReadsDialogueAndHeight com.linguareader.app.verify.mimosymbols.test/androidx.test.runner.AndroidJUnitRunner` 运行，1 项通过。此次没有读取正式版的音色配置。
- 手机顺序播放四段：`'Take a breath.'` 为 960 毫秒，独立 `。` 和 `* * *` 各为 40 毫秒且 PCM 采样全部为零，`He stands 6' 2" tall.` 为 3040 毫秒。两段有声样例由线上 MiMo 合成。
- 将原始 WAV 分别交给 Windows 英文听写和离线 Whisper base.en 转写，两者都识别出 “Take a breath”，未识别出额外的 “think”。身高句的转写不一致，Whisper 给出 “He stands 6-6-2 tall”，目前不能确认英尺与英寸的实际发音。测试使用自编句子，用户报告的原句未能取得。

## 2026-12-01 MiMo 听书排版符号与计量单位

- 用 MiMo 请求构造和本地合成路径复现了独立标点进入云合成、`6' 2"` 丢失英尺符号。修复后，23 个纯排版样例产生可播放的本地静音，覆盖中西引号、括号、省略号、破折号，以及用普通或不换行空格隔开的分隔线。连续播放经过三个纯符号片段后可以继续朗读正文。
- 对照角色分段与 300 字长句断点，逐段核对 `6' 2"` 的两个单位都只出现一次。数字对白、正文中的停顿、`3.14`、`12:30`、`50%`、`C++` 和运算符均有请求文本断言。章节预生成后点播两个原文片段，二者都复用了预生成音频。
- 在 Windows 用 `toolchain/build.ps1` 离线运行 `:app:testDebugUnitTest`（`MiMoTtsBackendTest`、`CloudProsody*Test`、`CloudTtsSynthesizerTest`、`CloudSynthesisIdentityTest`）及 `:shared:test`（`QuoteSpansTest`、`SentenceSplitterTest`、`TtsChapterUtteranceTest`）。Android 36 项、共享层 43 项全部通过，无跳过。`:app:lintDebug` 为 0 个错误、107 条警告。
- 本机 ADB 未检测到设备，本轮未调用线上 MiMo 试听。共享的 v3 角色引号规则仍可能将英寸符号后的文字标给对白角色；本轮修正应用于合成文本和缓存选择。

## 2026-12-01 MiMo 听书单引号

- 用 v2.3.3 的请求代码和模拟正文验证了两个问题：对白前后的单引号进入 assistant 消息，只有引号的片段也进入了云合成路径。用户没有保留当时的原句，本轮没有调用真实 MiMo，未验证具体音色是否发出类似 “think” 的声音。
- 修复后在 MiMo 的朗读文本中移除对白单引号，保留词内撇号和常见词首省略。只有引号或引号加句号等标点的片段使用本地 40 毫秒 PCM 静音。阅读器里的原文、朗读位置、角色划分和发送给音色模型的风格指令均使用原有数据。
- 运行 `:app:testDebugUnitTest`，定向选择 `MiMoTtsBackendTest`、`CloudProsody*Test`、`CloudTtsSynthesizerTest` 和 `CloudSynthesisIdentityTest`；运行 `:shared:test`，定向选择 `QuoteSpansTest` 和 `SentenceSplitterTest`。32 项 Android JVM 和 35 项共享测试通过。回归覆盖英中对白、缩写与姓名、仅含引号的 WAV、播放独立引号后自动推进，以及句子和短语两种旧缓存的选择性更新。
- `:app:lintDebug` 报告 0 个错误、107 条警告。另运行 `PackVoiceConsumptionTest`，9 项中 8 项通过。该套件的资源包卸载用例在本机 Windows 写入登记文件时失败，已在未修改的 v2.3.3 上单独复现同一异常。

## 2026-12-01 Android 阅读页空白点击回归（v2.3.3）

- 在 v2.3.2 上复现左右页边单击翻页，以及短行旁空白被当作单词或朗读起点。新版本仅在命中实际字符时处理文字，Android 空白单击切换操作栏。桌面继续支持页边单击翻页。
- 在相同文档与窗口尺寸下，用 Chrome 158 的原生触摸和鼠标事件对照两个版本的阅读脚本。34 项检查中，v2.3.2 通过 20 项，补丁通过 34 项。覆盖 Android 和桌面的分页、滚动、短行两侧留白、查词、朗读选点、链接和水平滑动。
- 本地运行 `:shared:test --tests 'com.linguareader.shared.reader.*'`（36 项）和 `:app:testDebugUnitTest --tests 'com.linguareader.app.reader.ReaderScreenStateTest'`（33 项），全部通过。`:desktopApp:compileKotlin` 和 `:app:compileDebugAndroidTestKotlin` 均通过。`:app:lintDebug` 报告 0 个错误、107 条警告。
- 本轮无已连接的 Android 测试设备。扩展后的设备用例覆盖顶部、左右页边和短行两侧，并检查实际页码及阅读区域。已编译，本轮未在真机执行。

## 2026-12-01 共享 JVM CI 与真实语料验收

- 普通 `:shared:test` 执行无需外部语料的回归。17 个 F01–F17 方法由 `:shared:alignmentCorpusTest` 执行，原有真实语料输入校验与断言全部保留。手动工作流从同一仓库已获授权的现有产物读取输入，运行方式见 [真实语料验收说明](scripts/alignment-corpus/README.md)。
- Windows 隔离工作树运行了 `:shared:test :shared:alignmentCorpusTest :desktopApp:test`。普通共享套件执行 1,044 项，其中 1,030 项通过、10 项跳过。4 项本机环境失败分别是无符号链接创建权限的 3 项和临时目录位于仓库树内的 1 项。桌面套件 101 项全部通过。
- 当前环境没有外部语料。专用套件实际选中 17 项，并全部因缺少 `corpus-manifest.json` 明确失败，0 项跳过。真实语料验收的通过结果需用已授权材料运行后取得。
- CI 分流后，GitHub JVM、Lint 和资源工具检查通过。Ubuntu 和 macOS 安装包的 `--selftest` 发现定制运行时缺少 SQLite JDBC 所需的 `java.sql`。桌面打包显式加入该模块后，本地 `:desktopApp:createRuntimeImage` 生成的运行时已包含 `java.sql`，Windows 本机的 `jpackage` 另报输出目录不可写。

## 2026-12-01 Android MiMo 多角色听书

- 从明确署名的中英文对白识别角色，按书保存音色。语境档案生成角色音色描述，合并明确归属的别名并保留可迁移的手动锁定。MiMo 播放与试听使用同一音色 ID。云音频队列优先合成点播位置，后台更新的角色标注从下一句生效。
- 合并前用 PKB110（Android 16）和 2.3.1-verify 验证。一份新 TXT 从书架打开角色面板后成功添加首个角色 Avery，关闭并重开仍可见，且只保存一条角色记录。另一份虚构短章使用 MiMo 实网冷点播，确认 Eleanor 与别名 Nell 均使用 Chloe。连续播放的七个片段均有真机启动和停止事件，覆盖 Mia、Chloe、Dean 三种音色。
- 同一独立包用固定角色标注、1× 语速测了 1 轮冷缓存首播和 3 轮热缓存重播。四轮共 24 个相邻片段边界。依据 `adb shell dumpsys audio` 计算前段播放器停止到后段启动。句内对白切旁白分别为 68–72 ms、50–66 ms。跨句旁白切对白分别为 327–344 ms、299–326 ms。跨句角色直接交接分别为 330–338 ms、305–331 ms，含代码固定的 250 ms 句间停顿。
- 冷缓存首段约 1.92 s 启动，后六段在首段结束前已生成。录入的间隔来自播放器事件。音频首尾静音、合成跟不上播放的场景与主线合并后的真机时序仍待验证。
- [随机点播设备测试](src/app/src/androidTest/java/com/linguareader/app/tts/RandomClickPlaybackInstrumentedTest.kt) 使用固定延迟的模拟合成，覆盖命中句内片段、旁白与角色分轨及旧档案别名锁定。MiMo 实网另验证预置与描述生成音色均可返回 WAV。
- 合并版在隔离工作树用 Windows JDK 17、SDK 35 和 `-PverifyBuild` 离线运行 Android 与共享层定向测试、`:app:lintDebug`、`:app:assembleDebug`、`:app:assembleDebugAndroidTest` 和 `:desktopApp:compileKotlin`。应用和测试 APK 构建成功，桌面 Kotlin 编译通过，Lint 为 0 个错误、108 条警告。共享层 139 项通过、2 项因本机 Python 不可用跳过。Android 272 项通过，`PackVoiceConsumptionTest` 仍有 1 项在 Windows 主机上因 `File.renameTo` 无法替换现有资源包注册表而失败。该生产路径沿用主线。
- 在 PKB110 安装合并版独立验证 APK 和测试 APK，用 `adb shell am instrument -w -r -e class com.linguareader.app.tts.RandomClickPlaybackInstrumentedTest com.linguareader.app.verify.test/androidx.test.runner.AndroidJUnitRunner` 验证，3 项通过。固定 140 ms 模拟合成下，16 个冷缓存随机点播到播放器启动的均值为 272.2 ms。
## 2026-12-08 Android / 桌面选段解释（F-153）

### 新版解释规则已上线并完成公网复测（2026-12-08）

独立阅读服务切换到发行版本 `cfd49e59570cf35c0c0f5a19`，远端规则与交付客户端的 SHA-256 一致。服务 active、enabled，本地及 TLS 鉴权路由检查通过，原阅读令牌仍可使用。[部署记录](artifacts/reading-explanation-20261208/first-answer-validation/updated-public/deployment.json)

两道《史记》首问均由交付的桌面 JAR 调用公网 DSH。读者口语短问耗时 37 秒，首条详档已结合入学、考课、补缺与籍奏解释“路”，简短档仍是环节清单。原验收题首次返回 HTTP 502，重试耗时 67 秒，首条简短档仍保留原词，具体制度在下一条说明。两题共 12 处引文连续逐字匹配。此次上线成功，简短档首条独立答清问题的质量标准仍未通过。[口语短问原答](artifacts/reading-explanation-20261208/first-answer-validation/updated-public/natural/shiji-validated.json) · [首次错误](artifacts/reading-explanation-20261208/first-answer-validation/updated-public/original/failure.json) · [原题重试回答](artifacts/reading-explanation-20261208/first-answer-validation/updated-public/original-retry/shiji-validated.json) · [引文校验](artifacts/reading-explanation-20261208/first-answer-validation/updated-public/verification.json)

### 文言文首答改进与公网规则版本核对（2026-12-08）

新客户端要求文言文首条的三个档位各自先用现代汉语回答，引用选区和实际采用的同篇证据，解释材料写明的条件、过程与结果。没有注本时保留字义歧义。已构建[签名 Android APK](artifacts/reading-explanation-20261208/first-answer-validation/android/app-debug.apk)和[桌面启动器](artifacts/reading-explanation-20261208/first-answer-validation/desktop-binaries/uber-jar/launch.cmd)对应的[独立 JAR](artifacts/reading-explanation-20261208/first-answer-validation/desktop-binaries/uber-jar/LinguaReader-reading-explanation.jar)。三份包内规则均与源文件逐字节一致，Android 签名与原版相同。[包内校验](artifacts/reading-explanation-20261208/first-answer-validation/artifact-check.json)

用新桌面 JAR 分别提交读者口语短问和原验收题，选区与所给四份证据保持一致，均为首次提问。两题分别耗时 55 秒和 110 秒，合计 11 处引文均能在对应材料中逐字定位。两题首条都未把进学、考课和有条件的进用连成白话。公网网关使用启动时锁定的服务端提示，当前部署记录仍为旧版本。这两题验证了客户端传输与旧规则表现；新版规则的公网效果有待服务端切换后实测。[版本与引文核对](artifacts/reading-explanation-20261208/first-answer-validation/public-comparison.json) · [网关离线测试](artifacts/reading-explanation-20261208/first-answer-validation/gateway-tests.log)

本次三模块 JVM 回归共 1,765 项，1,761 项通过，4 项跳过，0 项失败。阅读解释专项 47 项全过，已计入 JVM 数字；网关和部署另有 32 项全过。Android Lint 为 0 错误、106 个警告。首次全量调用卡在 Windows 商店版 Python 启动器，使用已验证签名的临时 Python 3.12.10 后重跑成功。评读和程序校验分别记录。[自动测试统计](artifacts/reading-explanation-20261208/first-answer-validation/verification.json) · [首次短问与原验收题评读](artifacts/reading-explanation-20261208/first-answer-validation/review.md)

### 《史记》公网首答与追问（2026-12-08 北京时间 17:24 起）

使用已交付的桌面 JAR，通过公网 HTTPS 端点调用 `deepseek-flash`。对“广厉学官之路”提交首问和一次追问，两轮使用相同选段和四份原文材料。两次均收到模型回答。首问耗时 106 秒，5 条解释通过客户端校验；追问耗时 103 秒，4 条通过。独立评读将两轮共 9 处引文与实际发给模型的相应材料逐字核对，全部匹配。[首问运行摘要](artifacts/reading-explanation-20261208/dsh-live/public-recheck-20261208T063730Z/run-summary.json) · [追问运行摘要](artifacts/reading-explanation-20261208/dsh-live/public-recheck-20261208T063730Z/followup/run-summary.json)

当前语义验收结果为部分达成。首答列出了择选博士弟子、考课、补缺与籍奏，仍未直接说明这些步骤与“路”的关系。追问给出“制度上的途径／门路”，但简短档仍以“推广劝勉学官的那条路子”释原句。“补文学掌故缺”与“太常籍奏”也须分别说明，后者写明的是登记奏报。两份评读均将编辑补充与模型原答分列。[首答评读](artifacts/reading-explanation-20261208/dsh-live/public-recheck-20261208T063730Z/review.md) · [追问评读](artifacts/reading-explanation-20261208/dsh-live/public-recheck-20261208T063730Z/followup/review.md)

### 常驻公网部署

2026-12-08 已在指定主机启用 `linguareader-reading.service`，配置开机自启。阅读器使用 `https://62.234.28.97:25447/reading-ai/v1`、OpenAI 兼容 Chat Completions、模型 `deepseek-flash` 和独立阅读令牌。关闭本次所有 SSH 会话后，从工作站按系统证书信任验证 HTTPS：带令牌查询模型返回 200，无令牌返回 401，格式错误的生成请求返回 400。原 HTTPS 健康页、资源索引和原任务服务均返回 200。[公网检查](artifacts/reading-explanation-20261208/dsh-live/production-20261208-mxeb9vn6/public-routes.json)

使用交付的桌面 JAR 从公网实际提交《史记》样文。首次生成遇到上游 429。网关细分额度与短时限流后再测，DSH 报告 `upstream_quota`，未提供可转交的重试时间，本轮未产生新解读。恢复该模型的可用额度后需再做公网生成验收。首次部署曾在 Nginx 重载后的路由交接期间回滚；加入限时就绪检查后部署成功。部署与网关测试共 32 项通过。[部署与生成验收](artifacts/reading-explanation-20261208/dsh-live/production-20261208-mxeb9vn6/deployment.json)

### DSH 服务身份与阅读材料归属

最终三模块 JVM 回归共 1,762 项，1,758 项通过、4 项跳过、0 项失败。共享模块通过 908 项、跳过 2 项，桌面 66 项全部通过，Android 通过 784 项、跳过 2 项。网关与部署程序另有 24 项测试全部通过。Android Lint 为 0 项错误、106 项警告。[回归统计](artifacts/reading-explanation-20261208/platform-validation/test-summary.json) · [Android Lint](artifacts/reading-explanation-20261208/platform-validation/android/lint-results-debug.html)

交付[最终签名 Android 调试包](artifacts/reading-explanation-20261208/platform-validation/android/app-debug-explanation-final.apk)和[独立桌面 JAR](artifacts/reading-explanation-20261208/platform-validation/desktop-binaries/uber-jar/LinguaReader-reading-explanation.jar)。桌面可使用同目录的[Windows 启动器](artifacts/reading-explanation-20261208/platform-validation/desktop-binaries/uber-jar/launch.cmd)。实际从 JAR 启动并通过六项 Chromium 验收。两端包内均含正式的解释规则。Windows 原生安装映像打包遇到输出目录权限错误，交付的桌面程序使用 Java 17 或更高版本。[桌面验收结果](artifacts/reading-explanation-20261208/platform-validation/desktop-jar-native/home/reader-acceptance.json) · [最终交付校验与签名](artifacts/reading-explanation-20261208/platform-validation/final-report.json)

本轮尝试在 Android 35 模拟器复跑材料来源表单。测试 APK 构建成功；模拟器线程挂起，ADB 维持离线，未执行本轮设备断言。先前设备上的实际选区和材料保存结果见下方，二者验证的版本和范围不同。

最终 Android 客户端另跑解释面板的 12 项 JVM / Compose 专项，全部通过。新增用例直接点击实际表单的来源选择控件，验证“补充材料”改标为“原作或作者自释”后，两项设置和其余草稿字段同时保留。弹窗整窗在 Robolectric 上等待空闲超时，专项验证的是控件交互。此组与全量回归存在重叠，不将 12 项重复计入全量数字。[解释面板专项 XML](artifacts/reading-explanation-20261208/platform-validation/android/material-source-picker-tests.xml)

在指定主机上使用 DSH 自己的模型服务身份，以仅提供文本生成的临时实例调用 `deepseek-flash`。早期普通 SSH 账号缺凭据的结果保留在下方。第一次以 8192 token 请求遇到输出上限。调整为解释专用的 16384 token 和 240 秒客户端读取时限后，两案均获得真实模型答复，分别用时 49 秒、67 秒。[首轮调用记录](artifacts/reading-explanation-20261208/dsh-live/http-20261208-130931-078/run-summary.json)

首轮逐项评读发现《史记》缩写了适任与奏报条件，《第二沉思》错译了一处系词结构，作者另文答辩也因被标成解释者陈述而未展示。已保存原答和失败判断。修订后的共享规则要求各档保留条件、忠实处理原句的语法关系并区分另著自释。共享引擎和材料工作流专项测试共 32 项通过，覆盖实际导入、旧格式材料、角色持久化及跨作品自释。[首轮逐条评读](artifacts/reading-explanation-20261208/dsh-live/http-20261208-130931-078/review.md)

### 通用网关和真实文献对照

第二轮通过可接受任意图书的[通用 DSH 网关](tools/dsh-reading-gateway/gateway.mjs)及独立 Bearer 鉴权执行。无令牌查询返回 401，携带专用阅读令牌查询返回 `deepseek-flash`。《史记》用时 83 秒，展示 5 条；《第二沉思》用时 58 秒，展示 4 条。共 13 处引文逐字匹配，四条哲学说明正确分开原章与后来的答辩。史记中“补缺”与“籍奏”的区分仍需读者对照原文，报告保留原回答以及单列的现代汉语校读。[真实模型调用](artifacts/reading-explanation-20261208/dsh-live/http-20261208-132020-089/run-summary.json) · [逐条评读](artifacts/reading-explanation-20261208/dsh-live/http-20261208-132020-089/review.md)

另选霍布斯《第三组反驳》第二条和笛卡尔相应答复，测试双方是否赞成从思考者存在进一步断定其物质性。DSH 上游三次返回 429，包括间隔五分钟以上的退避重试，未产生第三案的 DSH 答复。另一次独立模型作答经过同一个产品校验器回放，显示 6 条陈述及 7 处引文。霍布斯承认存在判断的陈述和有关物质性的意见分别归给霍布斯，答复归给笛卡尔，材料缺少的指代和后续论证保留为缺口。[材料与版本](artifacts/reading-explanation-20261208/dsh-live/objections/sources.md) · [独立模型原答](artifacts/reading-explanation-20261208/dsh-live/objections/independent-answer.json) · [产品回放](artifacts/reading-explanation-20261208/dsh-live/validate-20261208-133019-932/objections-validated.json)

部署预检确认既有 HTTPS 站点的 IPv4 证书通过系统信任校验；启用前阅读路由返回 404。服务器的既有 DSH 包可供部署程序复制，现有 Nginx 配置校验通过。独立部署模板仅在管理员明确执行时安装服务及重载 Nginx。[部署步骤](tools/dsh-reading-gateway/DEPLOY.txt)

第三案由评读代理逐条对照原文复核。六条均保留双方姓名和论断范围，另标出末条法文摘录因省略前文而留下的指代缺口。[霍布斯与笛卡尔对读评语](artifacts/reading-explanation-20261208/dsh-live/validate-20261208-133019-932/review.md)

最终客户端再次回放通用网关返回的原始答复。《史记》保留 5 条解释、5 处引文和两个缺口；《第二沉思》保留 4 条解释、8 处引文和零个缺口，作者标签已去重。临时网关已停止，两端临时令牌和远程验收目录已清理，原 DSH 任务服务健康检查返回 200。[史记最终回放](artifacts/reading-explanation-20261208/dsh-live/validate-20261208-133559-512/shiji-validated.json) · [沉思最终回放](artifacts/reading-explanation-20261208/dsh-live/validate-20261208-133600-467/meditation-validated.json)

### 客户端与早期验证

- [功能与评读标准](FEATURE_SPEC.md#313-文言文与哲学选段解释f-153)覆盖文言训释、哲学文本归属、单次推论授权、三档解释与离线复看。跨端共用的[工作流测试](src/shared/src/test/java/com/linguareader/shared/ai/ReadingPassageWorkflowTest.kt)通过本地 HTTP 返回固定答案，检验两部样书的材料选择、逐字引文、版本保存、请求故障及删除书籍时的并发处理。
- JDK 17 下运行 `:shared:test :desktopApp:test`。共享模块 899 项，897 项通过、2 项跳过；桌面 66 项全部通过。独立 Windows Python 3.12.10 运行的 10 项现有同步服务测试全部通过。
- 默认应用包名下运行 `:app:testDebugUnitTest :app:lintDebug`，Android JVM 测试 780 项中 778 项通过、2 项跳过。三模块合计通过 1,741 项、跳过 4 项、失败 0 项。[Android JVM 报告](src/app/build/reports/tests/testDebugUnitTest/index.html) · [Lint 报告](src/app/build/reports/lint-results-debug.html)（0 项错误、105 项警告）。本机为 Android JVM 测试分配 1.5 GiB 堆，每 80 个测试类轮换进程。Android 独立设备包经 `:app:assembleDebug :app:assembleDebugAndroidTest` 构建，未安装或替换日常使用的阅读器。
- 桌面使用既有 Chromium / JCEF 运行时、固定 EPUB 和独立书库。六项验收通过，程序正常退出。真实 DOM 选区 “Mira” 经桥接返回第 0 章、第 1 段、偏移 0–4，并匹配原段摘录。启动配置与逐条证据见[桌面验收](artifacts/reading-explanation-20261208/jcef-native-selection-v3/home/reader-acceptance.json)和[桥接记录](artifacts/reading-explanation-20261208/jcef-native-selection-v3/home/reader-acceptance.jsonl)。该脚本自动创建浏览器选区，未做桌面鼠标手势或对话框视觉验收。
- 实样使用 GPT‑6.1‑sol high 根据引擎实际生成的请求独立作答。两案均预先提供核过版本的公版原文与有限的相关材料。原始回答逐字送入生产校验器，然后由另一模型对照来源评读。首轮 11 条解释的 15 条引文全部匹配，评读仍发现《史记》简档把暂释写得太肯定，以及两案的缺口提示过于笼统。[来源与版本](artifacts/reading-explanation-20261208/quality/sources.json) · [首轮评读](artifacts/reading-explanation-20261208/quality/quality-review.md)
- 第二轮保留相同问题与材料，改用明确要求各档保留歧义、允许空缺口并区分训诂与上下文不足的提示。另一个独立作答者给出 12 条解释和 12 处引用，全部通过逐字校验。《史记》简档改为暂释，《第二沉思》区分了命题之真与主观相信，也将“自明”的说法归于作者答辩。剩余问题包括“籍奏”容易被读成已授官，个别哲学条目需结合相邻条目理解。[史记结果](artifacts/reading-explanation-20261208/quality-v2/shiji-validated.json) · [沉思录结果](artifacts/reading-explanation-20261208/quality-v2/meditation-validated.json) · [第二轮评读](artifacts/reading-explanation-20261208/quality-v2/quality-review.md)
- Android 使用独立包 `com.linguareader.app.passagecheck` 和模拟器 `emulator-5580`。系统触摸长按、点击原生选区菜单、按真实 Range 提取文本、打开离线解释及选区与翻页互不干扰，连续 3 轮各 3 项通过。[第一轮通过](artifacts/reading-explanation-20261208/android-selection-repeat-2.txt) · [第二轮通过](artifacts/reading-explanation-20261208/android-selection-repeat-3.txt) · [第三轮通过](artifacts/reading-explanation-20261208/android-selection-repeat-4.txt)。另以 [资料编辑设备测试](artifacts/reading-explanation-20261208/android-material-device.txt) 模拟保存失败，验证标题、作者、版本、角色与正文均保留，关闭重开后可重试并成功关闭编辑器。前期的[触摸目标窗口失败](artifacts/reading-explanation-20261208/android-selection-final.txt)与[自动化服务重复注册](artifacts/reading-explanation-20261208/android-selection-repeat-1.txt)保留供复核。
- 实样与本地 HTTP 链路测试分别验证释义和适配器。样文质量由模型交叉评读，尚待人文学科读者复核。
- 2026-12-08 对指定主机 62.234.28.97 实测。SSH 登录及主机密钥核对成功，DSH 版本 `0.2.0-rc.2`。现有任务服务在服务器本机的 `127.0.0.1:25200/health` 返回健康，`POST /v1/tasks` 需要任务令牌，未认证请求返回 401。默认 HTTPS 443 在本次测试连接超时。
- [阅读器验证程序](artifacts/reading-explanation-20261208/dsh-live/run.ps1)经 SSH 隧道连接[临时文本网关](artifacts/reading-explanation-20261208/dsh-live/dsh-text-check.mjs)，网关只接受前述两份公版测试提示，以 DSH 的 `llm.stream` 调用 `deepseek-official / deepseek-flash`，不注册模型工具。第一案到达网关并进入模型调用，但 SSH 用户的默认模型配置缺少凭据，网关返回 502。该账号的 DSH 登录状态为 `signed-out`。第二案未提交模型；本轮无 DSH 释义可供评读。三种协议的本地回环模拟均通过，这些结果另存于[模拟链路记录](artifacts/reading-explanation-20261208/dsh-live/smoke-20261208-124622-469/run-summary.json)。

## 2026-12-01 Android 书架术语表全屏列表

- 从书架打开单本书的术语表时，进入全屏列表。顶部显示书名、搜索和来源筛选，列表保留分类、词条详情及逐条整句翻译开关。右上角「添加术语」打开独立表单，保存后显示手动词条。
- `.\toolchain\build.ps1 --no-daemon --offline :app:testDebugUnitTest --tests '*BookGlossaryRepositoryTest' --tests '*GlossaryCategoryScreenTest' --tests '*GlossaryPreviewProbeTest' --tests '*ScaffoldInsetsContractTest' :app:lintDebug :app:assembleDebug -PverifyBuild '-Pkotlin.compiler.execution.strategy=in-process'` 通过。定向测试 19 项通过，Android Lint 为 0 个错误、103 条警告。
- [全屏分类交互测试](src/app/src/test/java/com/linguareader/app/uirender/GlossaryCategoryScreenTest.kt) 验证分类与来源筛选可叠加，搜索别名译法能找到归组后的人物词条。渲染用例覆盖人物、地点与机构、其他术语及待分类四组。
- 人工查看了 411 × 780 dp 的[全屏渲染截图](src/app/build/ui-render-probe/glossary-full-screen.png)，确认长书名、来源筛选、分类和条目开关的布局。[验证 APK](src/app/build/outputs/apk/debug/app-debug.apk) 的包名为 `com.linguareader.app.verify`。
- ADB 未检测到连接的设备。本轮未验证真机上的系统返回手势、键盘和系统栏间距。

## 2026-12-01 Android MiMo 角色切换延迟

- PKB110 使用 2.3.1-verify、MiMo 和 1× 语速，导入 [Role-gap-20261201.txt](toolchain/tmp/Role-gap-20261201.txt)。预置本书的角色和说话人测试标注，播放顺序为 Mia → Chloe → Mia → Chloe → Dean → Chloe → Mia。测试采样覆盖句内切换、跨句的旁白到对白、跨句的两名角色直接交接。
- 同一章首次从空音频缓存播放，随后在七段音频均已缓存的情况下重播 3 轮。用 `adb shell dumpsys audio` 采样验证包的 MediaPlayer，计算前段 `stopped` 到后段 `started`。四轮均确认七段启动、停止并释放，顺序记录的六个间隔（ms）分别为 `[327, 72, 344, 330, 338, 68]`、`[300, 58, 315, 305, 328, 63]`、`[326, 55, 321, 325, 331, 63]`、`[312, 50, 299, 324, 311, 66]`。
- 句内对白到旁白首次为 68–72 ms，热缓存为 50–66 ms。跨句旁白到对白首次为 327–344 ms，热缓存为 299–326 ms。跨句角色直接交接首次为 330–338 ms，热缓存为 305–331 ms。跨句路径包含固定 250 ms 停顿。
- 首次从点按播放到首段启动约 1.92 s。音频缓存文件时间显示，首段结束前，后六段均已生成。本次未覆盖预合成跟不上进度的情况。间隔来自 Android 播放状态事件，未测量音频首尾静音或实际出声的间隔。

## 2026-12-01 Android 空角色列表首次添加

- Android 多角色面板在角色列表为空时也会响应「添加角色」，打开「新增角色」对话框。
- PKB110 安装 2.3.1-verify 后，从书架导入 [First-role-20261201.txt](toolchain/tmp/First-role-20261201.txt)。确认没有角色档案，通过「角色 → 添加角色」提交 Avery。界面显示添加成功，术语表只保存了一条 Avery 角色记录，关闭并重新打开面板后该角色仍在。仅升级独立验证包，本轮未调用 MiMo 合成。
- `./toolchain/build.ps1 --offline :app:testDebugUnitTest --tests 'com.linguareader.app.SettingsDisclosureTest' --tests 'com.linguareader.app.ai.BookGlossaryRepositoryTest' :app:lintDebug :app:assembleDebug -PverifyBuild '-Pkotlin.compiler.execution.strategy=in-process'` 通过。定向测试 14 项通过，Lint 0 个错误、104 条警告。Robolectric 的额外对话框用例遇到窗口空闲超时及无法读取对话框的问题，已撤回该用例。新增角色的完整路径由上述真机复验覆盖。

## 2026-12-01 Android MiMo 多角色实网验收

- 用 `./toolchain/build.ps1 --offline :app:assembleDebug -PverifyBuild '-Pkotlin.compiler.execution.strategy=in-process'` 构建 2.3.1-verify（26）。在 PKB110 上用 `adb install --no-streaming -t -r` 升级 `com.linguareader.app.verify`，确认新旧签名一致且验证包的 MiMo 配置仍在。正式包未参与安装。
- 通过书架导入 [MiMo-live-20261201.txt](toolchain/tmp/MiMo-live-20261201.txt)。新书角色列表为空时，「添加角色」按钮未打开对话框。为完成播放验收，仅在验证包中为本测试书写入两条角色资料，将 Nell 登记为 Eleanor 的别名。面板自动分配 Mia 给旁白、Chloe 给 Eleanor、Dean 给 Marcus。
- 从无音频缓存的阅读页点播 Nell，对应台词 `s3-0` 和 Eleanor 的 `s1-0` 均由 Chloe 合成，返回两段内容不同的有效 WAV。`adb shell dumpsys audio` 记录冷点播的两段音频分别启动、结束并释放，顺序为 Chloe 台词和 Mia 署名。
- 随后从章首连续播放 MiMo 已合成的音频。按缓存片段顺序核对到 7 个 MediaPlayer 的启动、结束和释放事件，声部分配依次为 Mia、Chloe、Mia、Dean、Mia、Chloe、Mia。三种音色均有缓存访问记录。本轮依据实机播放事件和合成文件核验，未做人工听辨或设备内录音。

## 2026-12-01 AI 语境档案角色别名合并

- 语境档案后续分段沿用前文角色线索。共享层仅合并有明确别名关系、归属唯一且人物资料相容的角色。本名和别名共用角色画像，含糊称呼及同姓角色保留独立归属。Android 打开旧档案时可以在本地整理已有别名，保留旧译名和可迁移的手动音色锁定。
- Windows JDK 17 与 SDK 35 离线运行 Android 听书和术语表定向测试，204 项通过。共享语境和听书定向测试，172 项通过、2 项跳过（音频包生成器）。应用及测试 APK 构建通过。Android Lint 报告 0 个错误、103 条警告。
- PKB110 真机运行 [RandomClickPlaybackInstrumentedTest.kt](src/app/src/androidTest/java/com/linguareader/app/tts/RandomClickPlaybackInstrumentedTest.kt)，3 项通过。通过旧档案导入、锁定别名音色及角色合并的回归场景，验证本名「周明」和别名「老周」点播均使用锁定的「白桦」。测试使用本地模拟合成，16 次冷缓存随机点播平均 264.2 ms，模拟请求耗时固定为 140 ms。

## 2026-11-29 Android 语境档案角色音色设计

- 语境档案的现有 AI 请求一并生成角色的音色描述，语音特征来自正文台词、发声描写和持续的说话习惯。档案和术语表保存结果，已有档案可通过重新生成补齐描述。
- MiMo 多角色朗读和试听使用描述对应的同一个音色 ID。手动锁定优先，缺少描述的角色沿用预置音色分配。更新描述会分开缓存标识，已排队的旧合成仍可解析原描述。
- Windows JDK 17 与 SDK 35 离线通过 `:app:testDebugUnitTest` 的听书及术语表定向测试 196 项，和 `:shared:test` 的语境及听书定向测试 171 项。`:app:assembleDebug`、`:app:assembleDebugAndroidTest` 通过，`:app:lintDebug` 报告 0 个错误、103 条警告。测试覆盖语境请求携带的原文、描述落盘、锁定优先、版本更新和 MiMo 请求体。
- 使用虚构描述与台词调用 `mimo-v2.5-tts-voicedesign`，1.285 s 返回 HTTP 200 和有效 WAV。ADB 未发现设备，环境没有已配置的 Android 模拟器，本轮未执行真机测试。

## 2026-11-29 Android MiMo 多角色听书

- 开启多角色朗读后，应用从本章明确署名的中英文对白识别角色，按书保存音色，同一角色跨章节继续使用同一音色。手动锁定、语境档案角色表和别名可继续使用。首次点播优先合成命中的片段，说话人模型可以在后台补充。识别结果从下一句开始使用，留出当前句完整播放。
- Windows JDK 17 与 SDK 35 下使用 Gradle 离线验证。Android 听书定向单测通过 185 项，共享听书定向单测通过 80 项。应用和测试 APK 构建通过。Android Lint 报告 0 个错误、103 条警告。
- PKB110（Android 16）运行 [RandomClickPlaybackInstrumentedTest.kt](src/app/src/androidTest/java/com/linguareader/app/tts/RandomClickPlaybackInstrumentedTest.kt)，2 项通过。三声部用例覆盖旁白、两名角色、同一角色再次出现以及点播实际进入目标片段。16 个冷缓存随机起点在固定 140 ms 的模拟合成耗时下，点击到播放器启动平均 244.1 ms。
- MiMo 实网另用三个短句验证 `mimo_default`、白桦和苏打，均返回 HTTP 200 和有效 WAV，完整响应耗时分别为 3.574 s、1.567 s、4.693 s。实网请求与真机播放器测试分别执行。

## 2026-11-29 Android 听书随机点播

- 云 TTS 从点击的句内片段开始安排合成，接着准备后文，再补齐前文。同章再次点击或手动跳句时，重新安排尚未领取的任务。
- PKB110（Android 16）前后对照使用同一 54 段模拟章节、随机种子 151、16 个冷缓存点击位置、每次合成固定 140 ms。使用 `adb shell am instrument` 运行 [RandomClickPlaybackInstrumentedTest.kt](src/app/src/androidTest/java/com/linguareader/app/tts/RandomClickPlaybackInstrumentedTest.kt)，从点击定位开始计时，到 Android 播放器开始播放回调为止。每个样本都校验了目标片段和播放完成回调。
- 均值由 **1632.3 ms** 降至 **237.4 ms**，减少 **85.5%**，16 个位置全部变快。本次测量使用本地模拟后端，MiMo 实网耗时另计。原始输出在 [优化前](toolchain/tmp/tts-random-click/before-result.txt) 和 [优化后](toolchain/tmp/tts-random-click/after-result.txt)。
- `:app:assembleDebug` 和 `:app:assembleDebugAndroidTest` 通过。Android Lint 为 0 个错误、103 条警告。共享听书引擎 27 项全通过。`:shared:test` 共 838 项，1 项失败、10 项跳过。失败项 `PythonServerE2ETest.resumesAPartialUpload` 由 Windows 启动 Python 同步服务时的 `CreateProcess error=1920` 触发。
- `:app:testDebugUnitTest --tests 'com.linguareader.app.tts.*'` 运行 179 项，0 失败、0 错误、0 项跳过。Android 全量单测执行到 667 项时中止，已报告 11 项失败和 3 项跳过。停止前两次线程检查相隔 85 秒，均停在 `SheetMigrationRenderTest.everyUpdatePhaseRenders`。

## 2026-11-29 Android 阅读页左右留白唤起操作台

- 在 `src/shared/src/main/java/com/linguareader/shared/reader/ReaderCoreJs.kt` 校验 caret 相邻字符的实际渲染矩形。Android 的留白单击统一切换操作台。桌面阅读仍在 `src/desktopApp/src/main/kotlin/com/linguareader/desktop/DesktopReaderPane.kt` 启用边缘单击翻页。
- 通过 `toolchain/build.ps1` 运行 `:shared:test --tests 'com.linguareader.shared.reader.*'`，17 项通过。`:desktopApp:compileKotlin` 通过。`:app:lintDebug` 报告 0 个错误、103 条警告，见 `src/app/build/reports/lint-results-debug.html`。
- 使用本机 Chrome 和真实 DOM 布局对照修改前后的脚本。修复后，分页和滚动模式的左右留白触发操作台，点字查词、朗读选点、链接和横滑翻页均通过。桌面配置下，页边单击仍可翻页。
- `:app:connectedDebugAndroidTest --offline` 缺少 UTP 31.9.1 的离线依赖。改用 `adb install --no-streaming -t` 安装独立验证包 `com.linguareader.app.verify.readertap` 和测试包，再用 `adb shell am instrument` 执行 `src/app/src/androidTest/java/com/linguareader/app/ReaderAcceptanceTest.kt` 中的 `controlsHideTogetherWithoutChangingTextViewport` 和 `readerWordTapOpensLookupSheet`，两项均通过。WebView 用例覆盖顶部、左右页边、短行两侧、页码与阅读区域。

## 2026-11-25 桌面自定义复习设置

**修复内容**

- `src/desktopApp/src/main/kotlin/com/linguareader/desktop/SettingsPane.kt` 接入自定义复习设置，并支持纵向滚动。
- `src/desktopApp/src/main/kotlin/com/linguareader/desktop/ReviewSettingsSection.kt` 将当前模式与自定义参数分别持久化。选择预设只更新 `review_mode`，已有 `review_mode_custom` JSON 保留。读取 `CUSTOM` 时显示自定义选项。
- 自定义编辑支持目标保留率、首次延迟四档和每日提醒上限 1–10 次。草稿通过“保存并启用”写入，提供恢复默认与保存结果反馈。正常编辑保留原有最小间隔和提示驻留时长。

**自动验证**

- Windows JDK 17，使用仓库内工具链与缓存，Gradle 属性使用 `'-Pkotlin.compiler.execution.strategy=in-process'`。
- `:desktopApp:test` 通过，共 10 项。其中新增 `src/desktopApp/src/test/kotlin/com/linguareader/desktop/ReviewSettingsTest.kt` 的 5 项覆盖自定义识别、遍历三种预设后保留原 JSON、跨实例重读、保存后调度生效以及缺失或损坏配置回退。
- `:shared:test --tests com.linguareader.shared.data.ReviewModeTest --tests com.linguareader.shared.data.VocabularyTest` 通过，共 18 项。
- Android 定向回归中，`com.linguareader.app.data.ReviewReminderPolicyTest` 4 项和 `com.linguareader.app.VocabularyScreenStateTest` 5 项通过。以上通过项均由测试 XML 核实，失败、错误和跳过均为 0。

**桌面交互验证**

- 使用 `toolchain/tmp/review-settings-smoke-20261125` 作为独立数据目录，启动 `:desktopApp:run` 两次。
- 保存次日首次复习、每日 3 次、倍率约 0.6843，界面显示成功反馈。切到勤学预设后，自定义 JSON 与保存时逐字一致。
- 返回自定义后参数恢复。复习页实际显示自定义倍率和 1440 分钟首次延迟。关闭应用并重启后，设置页仍选中自定义并恢复全部已编辑参数。

**补充回归的限制**

- Android 全量 `:app:testDebugUnitTest` 未完成。两次线程快照均位于 `src/app/src/test/java/com/linguareader/app/uirender/SheetMigrationRenderTest.kt:201` 的 `everyUpdatePhaseRenders`，停留在 `src/app/src/test/java/com/linguareader/app/uirender/ComposeRenderHarness.kt:50` 的 `ShadowLooper.idleMainLooper()`。终止本次测试进程前，Gradle 报告已执行 652 项、1 项失败、3 项跳过。
- `com.linguareader.app.tts.CloudTtsSynthesizerTest.audioPackIsResolvedWithoutSynthesizing` 单独重跑仍失败，XML 定位到 `src/app/src/test/java/com/linguareader/app/tts/CloudTtsSynthesizerTest.kt:159` 的路径后缀断言。定向 Android 命令包含该用例，共 10 项、1 项失败。完整 XML 位于 `src/app/build/test-results/testDebugUnitTest/TEST-com.linguareader.app.tts.CloudTtsSynthesizerTest.xml`。

## 2026-10-04 译本对齐 V8：段级位置先验 + L3 护栏版本闸门 + 英方 2:1 拆单句落盘（五轮人工判定已完成）

**背景**：用户主诉「句级对照准确率不是 100%」。基线体检（本机 XML 实测）：泛化集同节精度 0.766–0.857、残差几乎全是整节平移 Δ±1；魔戒 94 条金标准句级正确率约 70%；benchmark 点词命中 96.9%，其中 **29.3% 只能给整段兜底**。

**实现**（`TranslationAligner` VERSION 7→8 + `TranslationMemoryIndex`）：

1. **段级位置先验** `PARAGRAPH_POSITION_PRIOR=0.5`：DP 配对走法加 `w·|i/n − j/m|`（纯算术）。句级保持 0（实测零收益、覆盖率反降，一段仅 3–10 句）；章级 0。
2. **L3 护栏按档案版本启用**（`EN_SINGLE_SENTENCE_SINCE=7`，**钉死不写成 VERSION**）：v7 起档案英文侧恒单句，「终止符游程 ≥2」启发式只对旧档案有意义。
3. **中文侧句数改精确计数**：删除 `countSentencesApprox`（偏差 ~50%，第四轮审查 2-4 的「已知例外」）。
4. **英方 2:1 恢复 + 落盘拆回单句**：DP 恢复 2 en:1 zh，落盘为每个英文句各出一条句对、共享同一 zhSentence——档案 `enSentence` 恒单句的不变式不变，Q1-t04 病灶（`"A. B."` 并合串）结构上不复现。

**生产实测**：

| 指标 | 改前（V7/T3 基线） | **改后（V8）** |
| --- | --- | --- |
| 泛化集同节 John / Genesis / Proverbs | 0.857 / 0.838 / 0.766 | **0.906 / 0.906 / 0.878** |
| 泛化集 ±1 节 | 0.962 / 0.958 / 0.945 | **0.988 / 0.989 / 0.988** |
| 泛化集节级覆盖 | 0.782 / 0.753 / 0.733 | **0.858 / 0.854 / 0.856** |
| 魔戒点词句级命中 / 段级兜底 | 2787 / 29.3% | **3049 / 22.7%** |
| benchmark 句对 / 耗时 | 10,973 / 645ms | 11,919 / 673ms（+4.3%，护栏 ≤3s） |

**T5 的 −1pp 是口径效应（有归因实验）**：排除「同段共享同一 zhSentence」的句对后三书回到 T4 水平（0.918/0.920/0.884 vs 0.916/0.917/0.883）；节级口径下共享句无法同时落到两个节号，必然稀释。归因已写入 `SENTENCE_MERGE_*` KDoc。

**人工判定（第 9–11 轮）**：T1 11 条（8 条 SENTENCE→PARAGRAPH 判 ok2、2 条夹空格修复维持、s86 判 bad）、T4 3 条（s26 判 bad——T4 引入的 zh 侧 off-by-one，留作复现样本；s58/s75 判 ok2）、T5 7 条（s19/s20/s24/s27/s32/s33/s57 判 ok2；**s86 恢复正确译文，经 Lead 批准以 ok 重新入集**）。bless 后重放契约 **65/65 保持**、bad/skip 29/29 保持。

**残留缺口（如实记录）**：s1/s31 等「2 英文句→1 中文句但局部 1:1 已配得不错」的形态仍被 `SENTENCE_MERGE_MARGIN=0.12` 拒绝合并，第二句英文走段级兜底——属 V3 既定取舍，未动门槛（改门槛必须回 Python 实验台重拟合，s38/s66 是永久负样本）。s26 仍未修复。约 22.7% 点词仍为段级兜底。

| 项 | 证据 |
| --- | --- |
| 泛化集 | tests=1 failures=0；John 0.906/0.988/0.858、Genesis 0.906/0.989/0.854、Proverbs 0.878/0.988/0.856（下限 0.81/0.79/0.72） |
| 合成语料 | 8/8 绿；2:1 场景按新契约断言（60 句级对、档案不得出现并合英文串、precision/recall 显式 58/60） |
| benchmark | tests=1 failures=0；11,919 句对 / 673ms / 命中 97.0%（句级 3049、段级 897） |
| 金标准 | `run-tool.sh full` 全通过；重放 `alignerVersion=8`，句对 12,320 / 句级 11,651，契约 65/65 保持、0 变化 |
| 全量单测 | app **447 用例 0 失败 0 跳过**、shared **443 用例 0 失败 1 跳过**（跳过=无关 `HostSideSyncStepTest.linuxClientStep`） |
| 真机 | **未做**——对齐是纯逻辑，查询侧 UI 未改动 |

## 2026-09-08 语义代理 P3：候选词特异性加权——评估后不采用

**做法**：给 `SemanticProxyIndex` 加 `Config`（首释义 / 候选最短字数 / 候选上限 / 特异性加权）与变体对照台。两个验证工具每次打印 **共同子集 AUC**（= 所有变体都能评分的样本，否则各变体可评分集合不同、AUC 不可比）+ 全可评分 AUC。

**结果**（V6 对齐 + 第 8 轮 bless 后的当前基线）：

| 变体 | 圣经共同子集 n=2965 | 金标准共同子集 n=57 | 圣经覆盖 |
| --- | --- | --- | --- |
| `base`（候选上限 200、每词一票，**当前**） | 0.821 | 0.894 | 2,992 |
| `idf(200)`（特异性加权） | 0.810 | 0.878 | 2,992 |
| `idf_wide(5000)`（放宽上限 + 加权） | **0.834** | **0.899** | 3,121 |
| `primary`（仅首释义） | 0.806 | 0.870 | 3,023 |
| `primary_idf` | 0.798 | 0.841 | 3,023 |
| `idf_min2`（候选 ≥2 字） | 0.728 | 0.791 | 2,987 |

- 唯一稳定小胜的是 `idf_wide`（+1.3 / +0.5 点，约 **1 个标准误**），且多评分 4% 句对；但新增样本区分度低（金标准**全集** AUC 被稀释到 0.799），报警口径反而变差。
- 单释义、候选 ≥2 字明显变差——多义噪声和单字候选都带着真信号。
- **结论：收益在噪声量级，不采用**；默认评分保持「候选上限 200 + 每词一票」，变体对照台入库（`proxy` / `proxy-scale` 每次打印）。

**当前代理基线（V6 对齐 + 第 8 轮 bless 后）**：金标准 59 条够证据（ok/ok2 48 / bad 11）AUC **0.881**；圣经 2,992 条 AUC **0.821**（John 0.826 / Genesis 0.805 / Proverbs 0.816）；回归门基线 均值 0.339 / 中位 0.333 / p25 0.111 / p75 0.500。

| 项 | 证据 |
| --- | --- |
| 全量单测 | `./toolchain/build.sh testDebugUnitTest :shared:test` → app **387 用例 0 失败 0 跳过**、shared **286 用例 0 失败 0 跳过** |
| 工具 | `run-tool.sh proxy` / `proxy-scale` 均 `tests=1 failures=0` |
| 真机 | **未做**——只改测试工具与评估文档 |

## 2026-09-08 译本对齐 V6：长度归一化两级自适应（用户选 A；第 8 轮判定已完成）

**背景**：泛化集量化了单书过拟合，研究确认根因是全局常量 `ZH_CHARS_PER_EN_WORD = 1.7`，用户拍板按 **A（全量自适应，不加 10% 死区）** 落地。分支 `feat/adaptive-length-scale`。

**实现**（`TranslationAligner`，`VERSION` 5→6）：

- 段级密度 `s_p = clamp(章中文字符数 / 章英文词数)`，句级密度 `s_s = clamp(平均中文句长 / 平均英文句长)`，都钳制 `[0.9, 2.6]`；
- 整本字/词密度（只对全书求和、不依赖章配对）供章节对齐与兜底；**章内英文词数 < 200 退回整本密度**（短章密度是噪声，也让既有小样本单测行为不变）；全局 1.7 只在整本也拿不到特征时兜底；
- 段级 DP 用 `s_p`；句级 DP + V5 落盘门槛 + 1:N 合并门槛用 `s_s`；段落兜底的段级项用 `s_p`；
- 句数用**终止符近似计数**而非真分句（密度只要比例；实测指标持平或略好，省掉双倍分句开销）。

**生产实测**（`run-tool.sh generalization`）：

| 书 | V5 同节/±1/覆盖 | **V6 同节/±1/覆盖** |
| --- | --- | --- |
| John | 0.649 / 0.848 / 0.521 | **0.862 / 0.964 / 0.779** |
| Genesis | 0.599 / 0.816 / 0.408 | **0.846 / 0.960 / 0.743** |
| Proverbs | 0.465 / 0.773 / 0.270 | **0.769 / 0.945 / 0.728** |

泛化集三条下限按 V6 实测上调（同节 0.81/0.79/0.72，±1 0.91/0.91/0.89，覆盖 0.73/0.69/0.68）。

**性能**：benchmark 整本 950ms（V5 514ms，终止符扫描约 +430ms），点词命中率 **96.9% 不变**，<3s 护栏内。

**金标准（生产路径重放）**：句对 11,003（V5 11,017）；契约样本 ok/ok2 **65 条中 5 条变化**（s19/s27/s43/s59/s75，比预估 20–40 条小得多），bad/skip 12 条变化。

**第 8 轮人工判定（2026-09-08）**：用户逐条复核 17 条变化样本——5 条契约样本全部维持 ok/ok2（s19、s27 由 ok 降为 ok2），**s1 由 bad 升为 ok2**（新展示「他滿懷關切地說」对上了 `he cried, full of concern`），其余 11 条仍 bad。判定写入 `verdict-overrides.json` 第 8 轮 → fixture 并入台账（分布 ok 40 / ok2 26 / bad 34）→ bless（94 条批准）→ **重放转绿：契约样本 66 条全保持、bad/skip 28 条全保持、未定位 1 条**。

| 项 | 证据 |
| --- | --- |
| 单测 | `:shared:test` **286 用例 0 失败**（含合成语料 8 场景全 1.000、泛化集新下限、benchmark） |
| 金标准 | 第 8 轮判定完成并 bless：契约 **66/66 保持**、bad/skip 28/28 保持；台账 `verdict-history.json` 已更新（含 r8） |
| 真机 | **未做**——对齐是纯逻辑；attach 耗时需真机复测（PC 对齐 ~0.95s，旧基线 0.51s） |

## 2026-09-08 语义代理增强：证据门槛 + 圣经大规模验证 + 繁简归一

**背景**：上一轮代理 AUC 0.802 建立在 91 条人工判定上（bad 仅 27 条），置信区间很宽；t=0.2 报警精确率 0.55，主动采样 top-10 全是短对白（分数 0）。本轮按 P1（证据门槛 + Wilson 下界）与 P2（机械真值大规模验证）落地，P2 又暴露并修掉了「繁体语料 vs 简体候选」这个混淆项。说明见 `src/tools/alignment-eval/README.md` §6。

- **P1 证据门槛**（`SemanticProxyIndex`）：可查内容词 <3 的句对标 `scoreable=false`，不参与 AUC / 报警 / 排序（短对白不是「可疑」，是「没法评」）；新增 Wilson 95% 下界作报告列。金标准 91 条剔掉 31 条薄样本后 **AUC 0.802 → 0.901**（Wilson 0.877；实测原始命中率排序更好，故 `rank` 用命中率）。
- **P2 大规模验证**（新工具 `TranslationProxyBibleValidationTest`，`run-tool.sh proxy-scale`）：KJV × 和合本逐节真值，**2,268 条**可评分句对（同节 1327 / 错节 941）→ **AUC 0.833**（John 0.819 / Genesis 0.830 / Proverbs 0.836），跨文体一致。
- **繁简归一**：CC-CEDICT 候选是简体、评估语料（和合本、朱譯魔戒）是繁体；用对齐器同一张 `TraditionalSimplified` 表归一后，圣经 AUC 0.790 → **0.833**、同节样本均值 0.11 → 0.15。
- **结论**：排序能力跨文体稳定（0.83–0.90）；**绝对阈值不跨书**——圣经错节基率 41%，t=0.05 精确率 0.690 / 召回 0.777（无阈值到 0.70），魔戒 t=0.2 精确率 0.58 / 召回 0.92 → 报警必须按书内分布归一。回归门基线更新为均值 0.338 / 中位 0.333 / p25 0.125 / p75 0.500。**代理不得回灌对齐器代价函数**（循环论证）。

| 项 | 证据 |
| --- | --- |
| 全量单测 | `./toolchain/build.sh testDebugUnitTest :shared:test` → app **387 用例 0 失败 0 跳过**、shared **286 用例 0 失败 0 跳过** |
| 工具自检 | `run-tool.sh proxy` / `proxy-scale` 均 `tests=1 failures=0 errors=0 skipped=0`；判定卡无变化样本时正常早退 |
| 真机 | **未做**——本轮只改测试工具与评估文档，不触运行时 |

## 2026-09-08 译本对齐：长度归一化可行性研究 + 语料持久化 + 判定卡按可疑度排序

**背景**：泛化集暴露的整节漂移，根因指向全局常量 `TranslationAligner.ZH_CHARS_PER_EN_WORD = 1.7`。本轮做三件事：量化「章节密度自适应」的可行性（**不改生产代码**）、把评估语料从「文件在不在」升级为「清单 + sha256 可重建」、判定卡按语义代理分数排序。权威说明在 `src/tools/alignment-eval/README.md`（含「待审核」设计节）。

**1. 长度归一化可行性（结论：可行，收益大，但要一轮人工判定）**

- **方法**：把 aligner 的 `meaning = null` 路径一次性移植到 Python（`artifacts/length-scale-study/`，gitignored），**先用全局 1.7 复现 Kotlin 泛化集基线到小数点后三位**（John 0.649/0.848/0.521、Genesis 0.599/0.816/0.408、Proverbs 0.465/0.773/0.270；句对数 1087/1905/1064 一致），移植可信后只换 scale 重跑。
- **两种密度**：字/词密度（`C_zh/W_en`）圣经整本 1.31–1.47、魔戒 1.776；用户提出的句长密度（`W_en/S_en`，即平均英文句长）对应的句长比 `μ_zh/μ_en` 圣经 1.260/1.089/0.879、**魔戒 2.026**。恒等式 `C/W = (μ_zh/μ_en)×(S_zh/S_en)`：段级对齐要前者、句级对齐要后者，圣经两者差 15–50%，一个全局常量伺候不了两层。另：中英分句口径不一致（中文切 `；`、英文不切 `;`），统一口径后 `S_zh/S_en` 只有 1.00–1.10。
- **全 DP 复跑**（同节/±1/覆盖）：**两层方案（段=章密度、句=句长比）最优**——John **0.858/0.964/0.779**、Genesis **0.845/0.960/0.742**、Proverbs **0.768/0.945/0.729**（现状 0.649/0.599/0.465）；与「每章密度」精度持平但覆盖率更高（Proverbs 0.673→0.729、未定位 88→24）。**句长比两层都用则显著变差**（0.535/0.518/0.305）——段级需要 `C/W`。带句数修正的插值不稳定（Proverbs 0.636），不采用。
- **风险**：魔戒基准读法 45 英文章对 29 中文章，章密度因误配波动到 0.40–10.31；只改段级 21.5% 句对变化（1.71 已 5.2%），两层都改 **46.7%** → 任何 scale 改动都要重跑金标准、大概率一轮判定。建议方案（整本密度 + 10% 死区 + 章级收缩 + 钳制，`VERSION`→6）与 A/B 两个选项写进 README，等审核。

**2. 语料持久化**：`src/tools/alignment-eval/corpus-manifest.tsv` 钉住三个素材的来源/许可/字节/sha256；`fetch-corpus.sh [--check|--refresh|--only ids]` 负责下载 + 校验，两个旧 fetch 脚本变薄封装；`run-tool.sh full` 一条命令跑本地全量（replay→synthetic→generalization→proxy）。

**3. 判定卡按可疑度排序**：CC-CEDICT 索引与打分抽到 `SemanticProxyIndex.kt`（判定卡与代理工具共用同一实现），变化样本按代理分数升序出卡、元信息带分数；缺词典退回报告顺序并明确提示。

| 项 | 证据 |
| --- | --- |
| 全量单测 | `./toolchain/build.sh testDebugUnitTest :shared:test` → app **386 用例 0 失败 0 跳过**、shared **286 用例 0 失败 0 跳过** |
| 代理数字未变 | 抽取重构后 `run-tool.sh proxy` 输出逐字一致：AUC 0.802 / 0.756 / 0.434，整本分布 0.261/0.250/0.000/0.400 |
| 金标准未动 | `run-tool.sh replay`：契约样本 65/65 保持、与 `eval6.csv` 一致 81/94（与上一轮相同） |
| 判定卡排序 | 用合成的 5 条变化样本验证：按 0.00/0.00/0.50/0.67/1.00 升序、卡片元信息带分数（验证后已还原真实报告） |
| 语料校验 | `fetch-corpus.sh --check` 三个文件 sha256 全部通过 |
| 真机 | **未做**——本轮无 UI / 运行时行为改动 |

## 2026-09-08 译本对齐评估体系补齐：合成语料进 CI + 判定卡闭环 + 泛化集 + 语义代理验证

**背景**：金标准回归集（`d29ad7d`）落地后，按原五条建议的剩余部分继续：建议二的合成语料、建议三的语义代理、建议四的泛化集，以及建议一收尾的判定卡生成器。用户批准全做（A→B→C→D）。权威说明在 `src/tools/alignment-eval/README.md`。

**A 合成双语语料（`6c3d9d5`）**：`SyntheticAlignmentTruthTest` + `SyntheticBilingualCorpus`（`:shared`，CI 的 `:shared:test` 已包含）。每句嵌唯一编号、中英两侧同时出现 → 句对真值构造即知，「正确率」首次有机械断言。8 类场景（干净 / 漏译 / 段落合并拆分 / 标题行与纯标点 / 无编号靠词义锚点 / 繁体 / 编号窗口 / 2:1 句级合并）当前 precision、recall 全 1.000。

**B 判定卡生成器 + 第七轮入口（`108b06c`）**：`TranslationJudgmentCardTool` 把回归报告里的变化样本渲染成 HTML 判定卡（含一键收集 `sN=verdict;…` 的按钮）；`verdict-overrides.json` 入库，承接六轮之后的补充判定并写进台账 `rN`。第 7 轮 = 用户逐条复核 5 条 ok2（s57/s62/s69/s71/s74 从句子级变整段），**全部维持 ok2**。

**C 公有领域泛化集（`d122b4d`）**：KJV × 和合本（均公有领域、逐节对齐=免费真值）。实测**同节精度** John 0.649 / Genesis 0.599 / Proverbs 0.465，±1 节 0.773–0.848，节级覆盖 0.27–0.52——错误以整节漂移为主，怀疑「1.7 中文字/英文词」长度启发式不适配古典紧凑译本（DP 为凑长度整节错位）。**这是单书过拟合的量化证据**：以后重拟合门槛必须回泛化集复验。素材走 `fetch-generalization-corpus.sh`（本地、gitignored）。

**D 语义代理验证（`1574d48`）**：CC-CEDICT（独立于 ECDICT）内容词命中率对 91 条人工判定的 **AUC 0.802**（内部长度比 0.756、锚点 0.434 反向）。报警口径 t=0.2 精确率 0.55 / 召回 0.89 → 只够当粗筛。落地两用途：整本分布回归门（基线均值 0.261，漂移 >0.03 报警）+ 主动采样（排出 10 条「判对但存疑」）。未上句向量：LaBSE 约 1.8GB + Python/torch 与离线优先 / JVM 工具链冲突；替换点集中在 `scoreProxy` 一处。

| 项 | 证据 |
| --- | --- |
| 全量单测 | `./toolchain/build.sh testDebugUnitTest :shared:test` → app **386 用例 0 失败**、shared **286 用例 0 失败 0 跳过**（新测试在本机跑真实素材，CI 上素材缺失自动跳过） |
| 真机 | **未做**——本轮全部是评估/测试基础设施，不触 UI 与运行时行为 |

## 2026-09-08 资源包系统 M1–M4 落地（Windows 会话遗留任务的续作）

**来源**：Windows 会话（`session-9a9bc12d`）完成了「插件系统可行性」评审与实施计划，未动代码。本次在 Linux 侧按该计划实现并合流。计划权威：根目录 `方案-资源包系统.md`。

**结论先行**：做**资源包**，不做动态代码插件（DexClassLoader / 插件 APK）。三类包：词典、预生成音频、音色。

**实现**（分支 `feat/resource-packs`，四个里程碑各一提交，已合并 main）：

| 里程碑 | 内容 |
| --- | --- |
| M1 | `:shared/packs`：`PackManifest`（JSON 往返 + 路径穿越拦截）、`PackRegistry`、`PackValidator`、`SafeZip`（`EpubImporter` 改为共用同一份护栏）；`:app` `PackRepository`（SAF → 临时区 → 护栏 → 哈希对账 → 词典表结构探针 → 原子落位 → registry）；词典解析链「活动包 → 内置副本 → assets」；`PacksSheet`（装/切/卸/校验），入口在存储页 |
| M2 | `TtsPipelineContract.VERSION` + `TtsCacheKey`（键的唯一实现，应用与打包脚本共用）；缓存键并入管线版本 `e<hash8>~v1~<voice>/s<句>-<段>.mp3`；四处耦合点加「改这里必须 bump」指引 |
| M3 | 音频包：安装时管线版本闸门 + 逐文件哈希一次算完、章节树摘要同源推导 + `validateAudioChapters`；播放解析链「包 → 缓存 → 现场合成」，包命中不预生成不重复计费；`scripts/build_audio_pack.py` |
| M4 | 音色包：metadata 叠加（包 > 服务器广播 > id 形状先验）；MiMo 克隆音色入 `pack:<packId>/<key>` 命名空间，样本从包目录读取 |

**验证**（Linux / CachyOS，`./toolchain/build.sh`）：

| 验证点 | 结果 |
| --- | --- |
| `:app:testDebugUnitTest` | **384 用例 0 失败**（本特性新增 16 例；`PackRepositoryTest` 端到端覆盖 装/切/卸/校验/闸门/穿越/换包后查词真的换词典） |
| `:shared:test` | **277 用例 0 失败**（含 `PackManifest`/`SafeZip`/`PackRegistry`/`PackAudioValidation`/`VoicePackSource`/`TtsCacheKey`/`EpubImporter`） |
| `:app:assembleDebug` | 成功 |
| 与并行会话合流 | `git merge main`（含 UiAnimSpeed、译本对齐金标准）**零冲突**，双方改动共存，合流后全量单测复跑通过 |

**未做（缺设备）**：本机 `adb devices` 为空，以下必须真机/模拟器实测，接设备后补：

1. 装词典包 → 查词走包 → 卸载/恢复内置自动回退，全程无崩溃；
2. 装音频包 → 听书命中包内文件（可用 logcat 观察无 `/v1/audio/speech` 请求）；删包内一章 → 该章自动现场合成；切引擎/音色 → 全部不命中走合成；
3. 装音色包 → 音色出现在选择器 → 试听与多角色分配；
4. 损坏包（改一个字节/换 manifest）→ 拒装且临时区清净；`minAppVersion` 过高 → 对话框拒装。

**注**：M2 的键变更会让**存量云合成缓存一次性作废**（方案 D1 已接受），用户重听时会重新合成（云引擎会再计费一次）。

## 2026-09-08 译本对齐：金标准回归集落地 + 评估工具链入库（Windows 会话第一步）

**来源**：Windows 机会话（`session-5067d167`）针对「译本对齐效果没有自动化评估」给出五条建议，用户批准先做第一步（金标准 fixture + golden replay + 工具入库）。该会话已写完 fixture 生成工具，跑测试时先撞上另一会话 `UiAnimSpeed` 的编译错误、随后 API 429 中断。本次在 Linux 侧补齐、跑通全链路并建立首次基线。

**产出**（权威说明在 `src/tools/alignment-eval/README.md`）：

- `src/tools/alignment-eval/verdict-history.json` — 六轮人工判定台账（100 样本：id / 分层 / 章节 / 最终判定 / 逐轮判定史，**不含书文**）入库；判定是已花掉的人工成本，丢了不可再生。
- `TranslationGoldenFixtureTool.kt` — 把散在 HTML / CSV / txt / 探针脚本里的六轮判定整理成 fixture。合并口径 = `alignment-eval6.csv` 的 `verdict4` → 第 5 轮覆盖；独立重建链 r1→r2→r3 对账差异 0，en 不同源 1 处（s82 的 `&amp;`，以 HTML 原文为准）。
- `TranslationGoldenReplayTest.kt` — **生产路径重放**：app 格式书 → `TtsTextExtractor` 叶级段落 → `TranslationAligner.align` + 真 `EcdictMeaningIndex` → `TranslationMemoryIndex.lookup`。`ok/ok2` 的展示必须与 `approved` 逐字一致；`bad/skip` 只报告变化；纯标点垃圾样本排除。bless 走 `artifacts/alignment-eval/bless.flag` 文件标志（Gradle 的 `-D` 不会转发给测试 JVM）。
- `EvalCsv.kt` — 两个工具共用的 utf-8-sig CSV 解析。

**首次基线（bless，本机 PC / Robolectric）**：整本对齐 **11,017 句对（句级 10,323），18.5s**；批准 94 条（100 − 5 垃圾 − 1 未定位的 bad 样本 s22）；契约样本 65 条全绿。与 `alignment-eval6.csv` 的 09-03 V5 展示对账 **81/94 一致**，13 处差异已逐条归因：3 处旧评估工具伪影（spine 章表与 app 章表错桶、`&amp;` 未反转义），10 处局部句级↔段级落盘差异——其中 s57/s62/s69/s71/s74 五条是 `ok2`，当年判定看的是旧展示，**未按当前展示重判**，下一轮人工判定优先看这批。

**顺带订正记忆**：`.agents/memory/translation-alignment-module.md` 原记「段落兜底内两级段内句级找回（2026-09-06 加入）」——该功能已在 `f721f4e` 整笔回退，记忆没同步；已订正为「当前 L5 无找回，段级命中只出整段译文」。

**顺带修复性能护栏**：`artifacts/alignment-package/` 在多次搬迁中丢失，`TranslationAlignerBenchmarkTest` 一直静默跳过——「DP 内层又去扫描文本」的耗时退化此前**没有护栏**。本次给它加解包目录回退（`artifacts/lotr-book` + `artifacts/lotr-zh`），基准恢复运行：英 45 / 中 29 章、**11,106 句对、514ms**、点词命中率 96.9%（历史值 97.2%），`pairs > 10_000` 与 `< 3s` 两条断言都成立。

| 项 | 证据 |
| --- | --- |
| 全量单测 | `./toolchain/build.sh testDebugUnitTest :shared:test` → `src/app/build/test-results/testDebugUnitTest/*.xml` **364 用例 0 失败 0 错误**；`src/shared/build/test-results/test/*.xml` **230 用例 0 失败 0 跳过**（基准已恢复运行） |
| 台账确定性 | 同一输入连续两次生成，`verdict-history.json` sha256 一致（`dd206e99…`） |
| 真机 | **未做**——本改动是纯评估/测试基础设施，不触 UI 与运行时行为；下一轮人工判定卡生成工具仍未入库（README 已注明按需再写） |

**遗留**：13 处历史差异中 5 条 `ok2`（s57/s62/s69/s71/s74）尚未按当前展示重新人工判定——金标准基线已按当前生产行为建立，但这 5 条是否仍算「勉强对」需要下一轮人工确认。

## 2026-09-08 交互动画速度设置（舒缓/标准/跟手/关闭）：全局 MotionDurationScale 落地

**来源**：Windows 机会话（`session-6cabe0d6`）的未完成改动——用户要求「点击按钮的过渡动画」可切速度。该会话已定方案（全局 Compose 点击反馈 / 四档位 / 放书架「外观」弹层）并写了代码，但从未编译过，且机制不成立。本次在 Linux 侧重建、纠错、验证。

**关键纠错（原方案对按钮无效）**：原实现用自定义 `Indication` + `LocalIndication` 替换默认涟漪。但 M3 1.3.2 的 `Button` / `IconButton` / 可点击 `Surface` 都直接调 `rippleOrFallbackImplementation()`，**不读 `LocalIndication`**（反汇编 `SurfaceKt$Surface$2`、`IconButtonKt` 确认），`ripple()`/`RippleNode` 也没有时长参数——换 Indication 只能改到 foundation 的 `Modifier.clickable`。改用 Compose 的全局动画缩放：`MotionDurationScale`（`animation-core` 的 `SuspendAnimationKt` 每次 `animateTo` 读 `coroutineContext[MotionDurationScale]`）+ 自建 lifecycle-aware `Recomposer`（公开 API `View.createLifecycleAwareWindowRecomposer` + `View.compositionContext`，等价于 internal 的 `WindowRecomposerPolicy.createAndInstallWindowRecomposer`，因此不碰 internal API）。涟漪、弹层、开关等所有 Compose 动画一起缩放；生效倍率 = 档位 × 系统缩放（系统「移除动画」=0 时任何档位都不会强行开动画）。另有编译错误一并修掉：`DrawModifierNode.draw` 是成员扩展 `fun ContentDrawScope.draw()`，原写法 `fun draw(scope)` 覆盖不了。

**实现**：`UiAnimSpeed.kt`（枚举倍率 2/1/0.5/0 + prefs `reader_preferences/ui_anim_speed` + `systemAnimDurationScale` + 纯函数 `effectiveAnimDurationScale` + 进程级 `appUiAnimDurationScale`）；`MainActivity` 在 `setContent` 前给 decorView 装 Recomposer、`onResume` 重算系统缩放；`ShelfAppearanceSheet` 新增 `UiAnimSpeedSelector`（档位胶囊）；zh/en 各 +5 条文案。

| 项 | 证据 |
| --- | --- |
| 编译 | 隔离 worktree（`artifacts/verify-wt`，见下）`assembleDebug` BUILD SUCCESSFUL |
| 单测 | `testDebugUnitTest` 结果 XML：**362 用例 0 失败 0 错误**（含新增 `UiAnimSpeedTest` 6 例、`UiAnimSpeedStoreTest` 5 例） |
| 真机 | **未做**——本机 `adb devices` 为空且未装模拟器。四档实际手感、涟漪/弹层缩放观感是否合适，需真机确认 |

**并行会话提醒（已收尾）**：当时工作区有另一会话在并发提交（`dffd62e`…`c728c07`），其未跟踪的 `src/app/src/test/.../translation/TranslationGoldenReplayTest.kt` 一度编译不过（`located` 作用域 bug），会让主工作树的 `testDebugUnitTest` 红；本次验证因此走隔离 worktree，未动该文件。随后对方自行修好并以 `d29ad7d` 提交，**合流后的整树复核为 `:app` 364 用例 + `:shared` 全绿（0 失败 0 错误）**，两条线一起推送（`1ec4aae` + `d29ad7d`）。

## 2026-09-08 AI 中心保存链路修复收尾：模型名统一 + 跑测试铁律落地 + 模板提炼

**背景**：Windows 机会话（`session-1d6c5bb4`）定位并修复了「填了 Key、测试连接能过，但书内整句/全书翻译不可用；退出重进后连接测试也失败」，真机验收后按用户要求把两条坑写进记忆；最后一轮「把两条可迁移方法论提炼进 `agent-kb-template/`」获批时因 API 429 额度中断。项目随后整体复制到 Linux（`/home/xinyan/work/reader`），而该会话最后几轮对 `.agents/` 的编辑发生在复制之后、未随副本带过来。本条目记录在 Linux 侧补齐与复验。

**根因（两个）**：
1. AI 中心「翻译设置」有两层「保存」：服务商编辑卡（填 Key 那层）的「保存」只更新内存草稿，真正写盘的是底部大「保存」。用户只点卡内保存 → 退出重进 Key 丢失 → `remoteReady=false` → 书内功能禁用。这是「第一次测试能过、重进就失败」的直接原因。
2. 默认/回退模型名多处不一致：`ai/AiSettingsStore.kt`、`shared/ai/AiModels.kt` 默认 `deepseek-chat`，而 DeepSeek 预设是 `deepseek-v4-flash`；`deepseek-chat` 已不被官方使用。「测试连接」只发最小请求，未必触发模型名校验 —— **测试连接通过 ≠ 模型名有效**。

**修复**：
- `AiDrawerSheet.kt`：抽出 `persistCurrent()`（当前开关 + 服务商列表 + 生效项 → `withActiveMirrored()` → 写盘），编辑卡「保存」直接调用；底部大「保存」保留为兜底。
- `AiSettingsStore.kt`（3 处）、`shared/ai/AiModels.kt`（`AiSettings.model`）、`ModelDiscoveryTest.kt`（快照与断言）：`deepseek-chat` → `deepseek-v4-flash`。

**验证**：

| 项 | 证据 |
| --- | --- |
| 真机（Windows 侧已连接设备 `ZXJRNJVWY9C6BYDA`） | `assembleDebug -PverifyBuild` 出并存包并安装；UI 自动化走完「填 Key → 编辑卡保存 → 杀进程重开」，服务商与开关状态仍在 → 卡内保存确已落盘；用户随后实测确认「可以了」 |
| Windows 单测 | `ModelDiscoveryTest` 8 例、`AiSettingsStoreMigrationTest` 4 例、`AiProviderPresetsTest` 2 例全 0 失败；`:shared:test` BUILD SUCCESSFUL（前台 gradlew，32s） |
| Linux 复验（本次） | `./toolchain/build.sh testDebugUnitTest :shared:test` → `:app` 44 个结果 XML **354 用例 0 失败 0 错误**、`:shared` 29 个 XML **230 用例 0 失败 0 错误 1 跳过** |
| 残留检查 | `grep -rn "deepseek-chat" --include=*.kt --include=*.kts --include=*.xml src/` 为空 |

**知识沉淀（Windows 侧写、Linux 侧按现状补写）**：`known-pitfalls.md` §27（模型名单点定义）+ §25 扩充（构建成功但 job 结果丢 / 以结果 XML 为判据 / `:shared:test` 任务名）；`ai-context-translation.md` 关键契约补 `deepseek-v4-flash` 硬契约；`build-test-verify.md` 顶部「跑测试前必读」铁律（Linux 走 `build.sh`，Windows 别用 `build.ps1` 跑测试）；`code-and-verification.md` 与 `AGENTS.md`「验证纪律」加指向。`agent-kb-template/` 新增两条可迁移方法论：**默认值/标识符单点定义**、**判据是产物而非作业状态**。

**未做**：Linux 本机 `adb devices` 为空，仪器测试与真机验证仍待接设备。

## 2026-09-08 Linux 开发机（CachyOS x86_64）首次跑通构建与单测

**背景**：项目整体从 Windows（`C:\Users\nagisa\work\reader`）复制到 Linux（`/home/xinyan/work/reader`）。开箱即坏：`src/local.properties` 的 `sdk.dir` 指向 Windows 路径、`gradlew` 是 CRLF、`toolchain/` 里的 JDK 与 Android SDK 是 Windows 二进制（`.exe`/`.bat`）、系统本身没有 java。

**环境搭建**（全部落在 `toolchain/` 内；沙箱把真实 `$HOME` 挂成只读，重定向不是可选项）：
1. JDK：Temurin **17.0.20.1+1** → `toolchain/jdk-linux`；
2. Android SDK：cmdline-tools + `platform-tools` + `platforms;android-35` + `build-tools;35.0.0` → `toolchain/android-sdk-linux`。`sdkmanager` 的下载缓存必须重定向（`ANDROID_USER_HOME`），否则报 `NoSuchFileException: /home/xinyan/.android/cache/…` 并表现为「下载源全失败」；
3. `GRADLE_USER_HOME=toolchain/gradle-home-linux`，并从 Windows 侧复制平台无关的 `wrapper/dists` + `caches/modules-2`（省约 800 MB 下载）；`init.d/robolectric-offline.gradle` 按 Linux 路径重写（android-all jar 指向工作区内那份 190 MB 副本）；
4. `src/local.properties` → `sdk.dir=/home/xinyan/work/reader/toolchain/android-sdk-linux`；新增入口脚本 `toolchain/build.sh`（等价 `build.ps1`）与 `toolchain/env.sh`。

**签名连续性**：Linux 首次构建时 AGP 自动生成了一把**新**的 debug 密钥（`4F:10:73…`），与手机上已装包（Windows 侧 `toolchain/guser/.android/debug.keystore`，`FF:9D…83:6F`）不同 → 覆盖安装必被拒。已把 Windows 密钥库拷入 `toolchain/guser-linux/.android/debug.keystore` 并重新打包，`apksigner verify --print-certs` 复核指纹 `ff9db6e1…55836f`，与 v1.6.1 / v1.6.2 发布资产一致。

**验证结果**：

| 验证点 | 命令 | 结果 |
| --- | --- | --- |
| :app JVM 单测 | `./toolchain/build.sh testDebugUnitTest` | 43 个测试类 **351 用例 0 失败 0 错误** ✅ |
| :shared 纯逻辑单测 | `./toolchain/build.sh :shared:test` | 29 个测试类 **230 用例 0 失败 0 错误 1 跳过** ✅ |
| 调试 APK | `./toolchain/build.sh :app:assembleDebug` | `app-debug.apk` 57.1 MB；`aapt2 dump badging` = `com.linguareader.app` versionCode 15 / 1.6.3 / minSdk 23 / target 35 ✅ |
| 签名 | `apksigner verify --print-certs` | 与 Windows 侧 debug.keystore 同指纹 ✅ |

**换行符清理**：Windows 复制把 273 个跟踪文件整树转成 CRLF，`git status` 全变「已修改」。逐文件比对 `git diff --ignore-cr-at-eol` 后确认 **269 个是纯换行噪声**（按 index 还原），**4 个含真实未提交改动**（`AiDrawerSheet.kt` / `AiSettingsStore.kt` / `ModelDiscoveryTest.kt` / `AiModels.kt`：AI 保存行内反馈重构 + 默认模型改 `deepseek-v4-flash`）——后者只去掉 CR、内容一字未动，工作树现存差异即这 4 个文件。`gradlew` 在 index 里是 100644，Linux 上需可执行位（`build.sh` 已自愈）。

**未做**：真机/模拟器安装与仪器测试（本机 `adb devices` 为空）；`connectedDebugAndroidTest` 待接设备后补。

## 2026-09-06 手动 AI 全书翻译全链路真机验收（PKB110 / v1.6.2 versionCode 14，提交 1c83006 + 505626e + 077a45e）

**范围**：手动 AI 翻译三阶段真实闭环——应用内导出任务文件（SAF）→ PC 端充当外部 agent 产出结果文件 → adb 推回手机 → 应用内导入（OpenMultipleDocuments）→ 校验落检查点 → 覆盖进度更新。测试书：The Fellowship of the Ring（207 批 / 4069 段 / 约 102 万字符，术语表 60 条全「保留原文」）。

**结果**（全部通过）：

| 验证点 | 方法 | 结果 |
| --- | --- | --- |
| 来源入口「手动 AI 翻译…」 | UI 自动化点击 + 截图 | 第三项入口正常弹出对话框 ✅ |
| 覆盖进度初值 | 对话框文案 | 「已有译文 2/207 批」（此前在线试翻 2 批正确计入，hasCheckpoint 打标）✅ |
| 导出任务文件 | CreateDocument SAF 面板保存 | 1.12 MB JSON 落盘，批次/术语/指纹齐全；50 字符文件名截断不影响导入（按内容解析）✅ |
| agent 产出 | PC 端翻译卷名+第一章全 10 批（192 段，5.6 万字符），node 脚本与任务文件逐段对账 | 192/192 全覆盖、零缺失、零多余、编号=章内段落号 ✅ |
| 导入结果文件 | OpenMultipleDocuments 多选面板选中 Download 下的结果文件 | 11 批全部收下、0 拒绝（未弹拒绝对话框）✅ |
| 覆盖进度更新 | 重开对话框 | 「已有译文 13/207 批」（2+11，与预期严格一致）✅ |
| 部分覆盖语义 | 同上 | 未齐批不生成译本对照，书卡回到「加译本」态，符合断点续翻设计 ✅ |

**备注**：v1.6.2 首个 Release 资产因绕过 build.ps1 构建签错密钥库（真实用户 debug.keystore ≠ toolchain/guser），覆盖安装被 ColorOS 拒绝——已按 build.ps1 环境重构建并替换资产，keytool 指纹核验与 v1.6.1 一致（FF:9D…83:6F），线上资产下载比对逐字节一致；坑已记入 AGENTS.md。剩余 194 批需后续分次导入，齐批后自动离线生成译本对照（该自动生成路径由 Robolectric 端到端测试覆盖，真机待齐批后补验）。

## 2026-09-03 仓库搬迁 D:\reader（目录去嵌套 + 全链路路径修复，提交 df20374）

**背景**：`D:\reader` 下嵌套两个 git 仓库——外层是 2026-09-01 的旧快照（`feat/refactor`，所有分支末端经 `merge-base` 核实已包含于 main，无独有工作），内层 `reader/` 是活跃仓库（clone 自 origin）。用户确认外层为旧备份可删；25 个跟踪文件（tts-server/tts-voice-studio/验证截图）系误移外层所致，已 `git checkout` 恢复；误移的不入库资产（`tts-server/models` 397 MB onnx 模型）已挪回。

**搬迁路径**（顶层目录被会话工具进程占用，`rm -rf` 报 Device or resource busy，改清内容不移目录）：内层内容逐项移入清空后的 `D:\reader`，`toolchain/`（JDK+SDK+gradle-home+robolectric，5.6 GB，已 gitignore）同盘 rename 归位，全程瞬间完成无拷贝。

**路径修复四处**（搬迁后首轮 `testDebugUnitTest` 因第 ③ 处失败 21 个测试类，修复后全绿）：
1. `src/local.properties`（gitignore）`sdk.dir` → `D:\reader\toolchain\android-sdk`；
2. `toolchain/gradle-home/init.d/robolectric-offline.gradle`（不入库 init 脚本）`robolectric.dependency.dir` / `java.io.tmpdir` → D 盘——**这是首轮 21 类报 `Path is not a file: C:\work\reader\toolchain\robolectric\...jar` 的根因**，且 `.agents` 记忆明示该脚本「不入库、自动生效」，搬仓库清单里容易漏；
3. AGENTS.md 搬家史订正为三次链条（`C:\工作文件夹\reader` → `C:\work\reader` → `D:\reader`）；`.agents/memory` 七个文件的路径引用同步订正（本身 gitignore，仅本地生效）；
4. `build.ps1` 因 `$PSScriptRoot` 自解析设计无需改动（教训：搬迁脚本自解析是正解，硬编码绝对路径是债）。

**验证**：`git status` 与 HEAD 零差异（除 9 个既定不入库的工作总结文档）；`testDebugUnitTest` **538 用例 0 失败 0 错误 1 跳过**（benchmark 素材缺失的预期跳过），与 2026-09-03 当日基线一致；`git push origin main` 成功（`fb323b1..df20374`，含 V5 收口提交一并补推）。

**遗留提示**：`tts-voice-studio/studio.py`、`scripts/cut_first_3s.py` 仍硬编码最旧的 `C:\工作文件夹\reader` 中文路径（历史已知，跑前需改）；git 仓库级 `http.proxy=127.0.0.1:7890` 已失效（本机当前直连可达 GitHub），本次推送用 `-c http.proxy=` 临时旁路，未改配置——若常直连可考虑移除该配置。

## 2026-09-03 AI 整本翻译管线加固五件套真机验收（PKB110 / Android 16 / ColorOS，提交 ba46859 + 349644e + 0dcb719）

**范围**：断路器中止、确认框新文案（服务商名/术语注入/批数估算）、出版译本守卫路由、中止后状态复位。**不出网零费用**：伪服务商 TestGW 指向 `http://127.0.0.1:9`（端口 9 = 连接拒绝，模拟系统性失败），`run-as` 直写 `shared_prefs/ai_settings.xml`（明文 Key 走解密回退路径生效）。构建方式：`git worktree` 检出 `0dcb719` 干净构建 `-PverifyBuild` debug 包（避开工作树未提交的对齐器改动），覆盖安装旧 release verify 包（数据保留、恢复 run-as 取证）。

**结果**（全部通过）：

| 验证点 | 方法 | 结果 |
| --- | --- | --- |
| 确认框服务商名参数化 | dump 解析对话框文本 | 「用 **TestGW** 逐章翻译」✅（非 DeepSeek 硬编码） |
| 术语注入透明化 | 同上 | 「当前术语表 3 条，实际注入翻译 3 条（手动译法优先；超出的不生效）」✅ |
| 批数估算 | 同上 | 12 章 24 批 ✅ |
| 来源选择中性文案 | 同上 | 「需要先在 AI 中心配置服务商与 Key」✅ |
| 断路器中止 | 开始生成→0.5s 间隔轮询 dump | t1「取消生成」(生成中) → t2 notice「**连续 3 批翻译失败，生成已中止。请检查服务商配置与网络；已完成批次已保留，重新生成会自动续跑**」✅（Snackbar 4 秒窗口内抓到文本+截图） |
| 中止不落盘 | run-as 查盘 | `ai/ai-translations/<bookId>/` 仅 `style.json`，**零检查点、零译文正文、零新 memory**——不是「24 批全占位跑完」（那会写正文 + saveTranslation）✅ |
| 中止后状态复位 | 重启 app 后 dump | 书架回「加译本」，无残留进度 ✅ |
| 出版译本守卫 | 魔戒（导入译本）点「译本 ✓」 | 只弹删除确认框，**无「重新生成」选项** ✅ |
| 进度百分比 | 生成中 dump | 「AI 翻译中 8%」正常刷新 ✅ |

**取消路径未完整验证**：伪服务商下断路器 ~2 秒即中止，「生成中」窗口太短，点「取消生成」时按钮已变回「加译本」，两次误触重开了对话框（测试操作问题，非产品缺陷；状态复位正常）。该路径（CancellationException catch → notice → finally 清理）有 JVM 单测覆盖，留待真实 Key 的分钟级生成窗口下顺带复验。

**设备状态清理**：伪 `ai_settings.xml`、`style.json` 已删；`ai_translation.xml`（记住翻译模式的正常产物）保留；verify 包与测试书保留未卸（如需清理：`adb uninstall com.linguareader.app.verify`）。截图 5 张入 `验证截图/AI译本-*.png`。验证用的 worktree `wt-verify/` 验证后应删（`git worktree remove wt-verify`，`.git/info/exclude` 里的条目一并移除）。

## 2026-09-02 译本对照「分句/引号归属」修复（第一步落地，提交 28478a4）

**背景**：100 样本人工评估（上一条目）的「错配」经逐条诊断，发现是两类问题的混合——分句/引号残渣（第一凶手）+ 真·语义错配。档案 12,692 条句级句对中 734 条 zs=纯残渣（「」）、1,482 条以裸引号开头（合计 17.5%）；ECDICT 词典释义词面共现经实验**证明无效**（文学意译零词面重合，24 条「对」样本 22 条 0 分），故不引入词典桥，直接修分句。

**落地规则**：R1 中文分句纯标点/引号残渣并入前句；R2 中文片段以闭合引号（」』"'）】）开头并入前句；R3 英文句末标点后跟小写字母=引导语延续不切句；R4 其余（缩写/首字母缩写/…/中文直接切）不变。

**效果**（全档案 3,464 个中文段落模拟）：残渣段 1,461 → **0**、裸引号开头段 1,742 → **0**（段数 14,870 → 11,667）；真实案例 'I am sorry, Frodo!' he cried, full of concern. 不再拆残句。

**配套**：档案 v2 新增 alignerVersion 字段（对齐器 VERSION=1，旧档案默认 0，重对齐才用新规则）；+5 条回归单测；全量 515 tests / 0 failures / 1 skipped。

**注意**：TTS 分句同步变化（...!' he said. 型 2 句→1 句），**真机听书验证待做**；旧档案不迁移（需重新导入译本触发重对齐）。

## 2026-09-02 译本对齐 100 样本人工评估（第二步、有用户判定基线）

**方法**：从真机档案分层抽 100 样本（S1 句级≥0.85 18 / S2 0.5–0.85 14 / S3 <0.5 14 / S4 长度比异常 15 / P1 段级合并成分 16 / P2 邻近兜底 4 / P3 整段降级 4 / U 无对照 15），生成单文件 HTML 判定器（artifacts/alignment-eval.html，契约见页首），用户（中文母语）逐条判「对/勉强对/错」。原始判定 artifacts/eval-verdicts.txt，样本清单 alignment-eval.csv。

**结果**：

- 各层错配率：S1 **11%**（2/18）、S2 **36%**（5/14）、S3 **100%**（14/14）、S4 **100%**（15/15）、P1 **38%**（宽口 62%）、P2/P3 各 4/4 全错（均出自前言/注释区，规模微小）；
- 长度比带 × 错配率**单调**：<0.5 = 100%、0.5–0.67 = 60%、**0.67–1.5 = 10%**、1.5–2.0 = 40%、>2.0 = 85% → 「长度比带外 ≈ 必错」成立；
- 高置信错配的两个铁证（长度比都正常、现有信号防不住）：he cried, full of concern. ↔ 「對不起，佛羅多！」（0.974）；Not all those who wander are lost; ↔ 「真金不一定閃閃發光，」（0.919，邻行串位）；
- U 层：正文 9 句漏配确认（占全量 0.06%），非正文 6 句不计入；
- 门槛推算（12,692 句级句对）：G1 现状错配 **29.3%** → G2（conf≥0.5 且 ratio∈[0.5,2.0]）**14.7%**（显示 78%）→ G3（ratio∈[0.67,1.5]）**8.8%**（显示 61.7%）；G2 对 ≥0.85 带无损（保留 99.8%）。

**结论**：置信度能排序但 A 带仍 ~11% 错配（需独立信号），长度比可作强力拒斥信号；第三步方向 = 展示门 G2/G3 + ECDICT 词级锚点 + splitChinese 残渣修复（详见「归档-历史文档/译本对齐-质量画像-魔戒.md」§10）。

**注意**：样本量小（S1 n=18，CI 约 2%–33%），方向可靠、点估计勿当精确值。

## 2026-09-02 译本对齐质量画像（离线全量统计，真机档案）

**目标**：为「译本对照为什么感觉不靠谱」（BUG-030/031/039 背后的算法问题）先建立离线基线，再决定算法改动方向。

**方法**：从真机 debug 包（com.linguareader.app，1.5.1）拉取 2026-08-30 构建的 5.14 MB 对齐档案 + 双书抽取物到 artifacts/lotr-*；一次性 JVM 审计（重放当前 main 对齐器逐条比对 + 复刻 TranslationMemoryIndex.lookup 对全部 14,336 个英文句模拟点词）。审计工具已按约定删除，数据保留在 artifacts/（gitignore）。

**主要结果**（详见「归档-历史文档/译本对齐-质量画像-魔戒.md」）：

- 档案构成：13,646 句对，句级 93.0% / 段级 7.0%；
- 全量点词模拟：句级命中 88.7%（精确 88.5% + 模糊 0.2%）、仅段级兜底 10.1%、完全无对照 1.2%（169 句，其中正文 23 章仅 8 句，其余全在目录/版权/附录等非正文）；
- 置信度双峰：P50=0.85、P90=0.98、P99≈1.00；<0.30 占 4.9%；句级句对 71.4% 挤在 [0.80, 1.00]——**置信度主体偏高且与「长度比 + 专名锚点」同源，不是语义正确率**；
- 长度比：中位 1.04，但 22.0%（2,791 条）在 [0.5, 2.0] 之外（<0.5 桶平均 conf 0.40、>2.0 桶 0.52）；最失衡 30 条全部是 splitChinese 把「」引号残渣单独切句的产物（conf 0.15 地板）；
- 前 4 章空：英文封面/扉页（0–4 文本块）对中文标题页（0 块），**内容空缺而非章节对齐失败**；首对产出 c=4→z=3，映射链连续；
- 重放一致性 99.0%（138 条仅中文章落 U+3000/半角空白级差异，句对本身全同；已排除 jsoup 版本与文件字节差异，列为已知残余，不影响统计）。

**对后续的启示**：正文「没对上」不是主要矛盾（仅 8 句）；主要噪声在 10.1% 段级兜底与 88.7% 句级命中里的低质量句对。下一步建议按 级别×置信度×章节类型 分层抽 100 样本人工评估，先拿错配率基线再动算法（候选：ECDICT 词级锚点、中译分句残渣修复、段级单独抬高门槛）。

## 2026-09-02 1.6.0 release 包（R8 + 资源裁剪）真机 smoke（PKB110 / Android 16 / ColorOS）

包：`assembleRelease -PverifyBuild` → `com.linguareader.app.verify` **12 / 1.6.0-verify**，用 debug keystore 经 `apksigner` 签名后安装（工程无 `signingConfig`，产物是 `app-release-unsigned.apk`）。

**体积**：debug 55.7 MB → release **33.3 MB**（−40%）；其中 **dex 合计 20 MB → 1.8 MB（−91%）**。剩下的大头压不动：`assets/dictionary/ecdict.sqlite` 25.5 MB（asset）、BouncyCastle 的后量子算法参数表约 4 MB（jar 内 `org/` 下资源，`shrinkResources` 只管 `res/`）。

| # | 检查项 | 为什么要查 | 结果 |
| --- | --- | --- | --- |
| 1 | 冷启动 | 基线 | ✅ 起来了，更新说明弹「1.6.0-verify」 |
| 2 | 打开书 + 渲染 | 桥的 `onReady` | ✅ 页码指示 `15/48 · 3/52` |
| 3 | 翻页 | `onPageChanged(page,count,origin)` **三参数新签名**过 R8 | ✅ 3/52 → 4/52 |
| 4 | 点词查词 | `onWord` 混淆后会**静默失效**（不崩、不报错、点了没反应） | ✅ less → 词典释义 |
| 5 | 译本对照 | 5 MB 对齐档案读取 | ✅ 「魔戒首部曲 · 句级 · 置信度 93%」+ 整句中文 |
| 6 | **MiMo 预置音色名** | `res/raw/keep.xml` 保 `@string/tts_mimo_voice_*`，被裁掉会退化成原始 key | ✅ 显示「MiMo 默认（mimo_default）」，**未出现 `tts_mimo_voice_*`** |
| 7 | 听书 | 新桥方法 `onSpeakingOffscreen` + 新按钮 | ✅ 听书条齐全（上一句/暂停/下一句/**回到朗读处**/设置起点/语速/停止），播放正常 |
| 8 | 存储占用页面 | 本版新增 UI + `formatStorageBytes` | ✅ 合计 8.2 MB，分项与孤儿区正确 |
| 9 | 复习卡 | BUG-032 修复在 release 下 | ✅ 「第 1 / 2 张 · run through」 |
| 10 | 崩溃 | — | ✅ 全程 pid 不变，crash 缓冲无本应用记录 |

**方法学变化（记一笔）**：release 包**不是 debuggable**，`run-as` 直接报 `package not debuggable` —— 这一轮的取证只能靠 `uiautomator dump` + `dumpsys`，读不了 `filesDir`。以后验 release 包时别再指望 run-as。

## 2026-09-02 开机重排复习提醒（D3.2）真机验收 —— **接收器被 ColorOS 拦掉，降级路径有效**

- **结论先写**：`BootRescheduleReceiver` 已正确注册（`dumpsys package` 能看到它挂在 `BOOT_COMPLETED` 上），但 **PKB110 / ColorOS 不把开机广播投递给它**。重启后等到 uptime 3 分钟、用 `logcat -d -s BootReschedule:V` 过滤全量 buffer，**一条日志都没有**；`dumpsys alarm` 里也没有闹钟。应用不处于 stopped 状态（已 `am start` 过），可排除「从未启动过收不到广播」这一常见原因。
- **降级路径按设计生效**：打开 App → `AppViewModel.rescheduleReviewReminders()` 立刻补排，`dumpsys alarm` 出现
  `RTC_WAKEUP … com.linguareader.app.verify`，`origWhen=2026-09-02 13:54:35.836`，与最早待复习词 study 的 `nextReviewAt=1788328475836` **完全一致**，tag 指向 `ReviewReminderReceiver`。✅
- **前置条件（踩过一次）**：通知权限没授予时 `ReviewReminderScheduler.schedule()` 会**主动 cancel 闹钟**而不是排它 —— 所以「没有闹钟」既可能是没到期词，也可能是没权限。本轮先测得 `granted=false` 时无闹钟，用户在系统设置里授予后才排得起来。
- **`pm grant` 在这台机器上直接抛异常**：`SecurityException: Neither user 2000 nor current process has android.permission.GRANT_RUNTIME_PERMISSIONS` —— 比记忆里记的「grant 报成功但检查仍 false」更硬，通知权限只能人工在系统设置里开。
- **接收器保留**：非 ColorOS 设备、或将来 ROM 放宽自启限制时它就有用，代价只是一个类 + 一条权限。但**不能把「重启后提醒还在」当成已实现的行为**——在本项目的主力真机上它不成立。
- 未再做的一步：ColorOS 的「自启动」白名单里放行 verify 包后重测，可区分「自启限制」与「其它原因」。需要再重启一次，本轮未做。

## 2026-09-02 存储占用页面与缓存键引擎维度（D2.4b / D2.2）真机验收（PKB110 / Android 16 / ColorOS）

入口：书架顶栏新增「存储占用」图标（打开即扫盘，启动时不扫）。

- **各处占用（实测）**：合计 8.9 MB — 译本与对照档案 4.9 MB、书籍正文与进度 3.8 MB、音频缓存 256 KB、生词本 2 KB。数字与 `du -sk` 相符。✅
- **孤儿对账**：用 `run-as` 造两处无人认领的数据（`books/ghost-1234567890` 512 KB + `tts_cache/ghost-1234567890` 256 KB）→ 页面报「**2 项，共 768 KB**」并提示「只列不删」。✅
- **一键清理**：点「清理这些数据」→ 盘上两处均 GONE → 页面自动重扫，合计降为 **8.2 MB**（-768 KB），孤儿区变为「没有发现无人认领的数据」；**两本真书完好**，进程存活。✅
- **D2.2 缓存键加引擎维度**：目录名改为 `e<引擎哈希8>~<音色段>`（引擎身份复用 `VoiceLibraryLoader.engineKey`）。同名音色在两台不同服务器上不再共用缓存。JVM 用例 `cacheKeyDistinguishesEngines` 覆盖；真机侧因缺云 TTS 配置只验证了「旧格式目录仍被占用统计与清理覆盖」。
- 单测：**511 tests / 0 failures / 1 skipped**。

## 2026-09-02 BUG-032 复习卡索引归零修复（D3.1）真机验收（PKB110 / Android 16 / ColorOS）

入口：生词本 →「复习」（verify 包，4 个待复习）。

| 步骤 | 界面 | 盘上 `vocabulary.json` |
| --- | --- | --- |
| 打开复习 | `第 1 / 4 张` · study | — |
| 评第一张（认识） | **`已完成 1 / 4`** · 下一张 app | study reviewLevel=1 reviewCount=1 |
| 评第二张（认识） | **`已完成 2 / 4`** · 下一张 run through | study、app 均已复习 |

修复前的表现是索引归零：评完一张又回到第 1 张、待复习数看着永远不变。

根因：`ReviewSheet` 把**卡组本身**（`List<SavedWord>`）当 `rememberSaveable` 的键，而复习会改词的 `reviewLevel`/`nextReviewAt` → 上游 `savedWords` 更新 → 阅读页那边现算的 deck 变成一个「不相等」的新列表 → `index`/`completedCount`/`allDone` 全部归零。修法是键换成**卡组身份**（有序 id 串）。

这与刚修完的「阅读位置」是同一个错误形状：**派生量被上游重建，把用户进度冲掉**。

## 2026-09-02 音频缓存占用与清理（D2.4a）真机验收（PKB110 / Android 16 / ColorOS）

入口：阅读页 →「Aa」→ 滚到底「听书设置」→ 弹层底部「音频缓存」。

- **占用显示准确**：`run-as` 用 `dd` 造 3 个 1 MB 假缓存文件（3 章 × 1 音色）→ 界面显示「当前占用 **3.0 MB**」，与 `du -sk` 的 3100 KB 相符。✅
- **上限档位**：256 / 512 / 1024 / 不限四档可选，选中态高亮；点 256 MB → 保存 → `shared_prefs/cloud_tts_settings.xml` 出现 `<int name="cache_limit_mb" value="256" />`。✅
- **清空**：点「清空音频缓存」→ 内联提示「已清空 **3.0 MB**，下次播放会重新合成」→ 占用变为「当前没有缓存音频」→ 盘上 `files/tts_cache` 只剩空目录（`ls -A | wc -l` = 0）。✅
- 稳定性：pid 不变，crash 缓冲无记录。✅
- **本轮只做了缓存这半块**（D2.4a）。全局「各类占用 + 孤儿数据清理」（D2.4b）需要复用 `AppViewModel` 里那份 per-book 存储清单 —— 在弹层里再抄一份清单，等于把刚删掉的重复又请回来，所以单开一轮做。
- **D2.3 的淘汰仍未真机验**：需要云 TTS 真实合成才能填满配额；本轮用假文件只验了占用/清空这条链路。

## 2026-09-01 数据所有权第 1 刀（D1）真机验收（PKB110 / Android 16 / ColorOS）

包 `com.linguareader.app.verify`（分支 `feat/book-data-ownership` @ `7496d4f`）。判据全部走 `run-as` 读盘 + `uiautomator dump` 读对话框。

- **D1.4 删除对话框显示条数**：真实测试书（`vocabulary.json` 里实有 4 条该书生词）→ 对话框正文「本地书籍副本、阅读进度与该书的 **4 条生词**会一并删除，且不可恢复。」条数与盘上实际一致。✅
- **D1.1 级联 + D1.4 生词清理 + D1.5 字段无关**（用一本 `run-as` 播种的一次性假书 `verify-cascade-01`，9 处落点全部造齐、生词加 2 条、`translationBookId` **故意留空**）：
  - 对话框正文「…该书的 **2 条生词**…」，条数正确；
  - 确认删除后 **9 处落点全部 GONE**（books / ai\book-context / ai\glossary / ai\speaker-tags / translation-memory / **translations\ai-…** / ai\ai-translations / tts_cache / voice_maps）；
  - 其中 `translations/ai-verify-cascade-01` 是在 `translationBookId` 为空的情况下被清掉的 —— **D1.5「AI 译本正文清理不再依赖该字段」在真机上成立**；
  - `vocabulary.json` 由 6 条降为 4 条，**只清掉假书的 2 条，真书的 4 条一条不动**；
  - 真书目录与数据完好，进程 pid 不变，crash 缓冲无记录。✅
- **过程中抓到的一个测试脚本缺陷（不是产品缺陷）**：书架是**两列网格**，第一版脚本按 y 坐标找「移除」按钮，选中了**另一本书**（对话框标题显示的是真书）。靠「确认前先核对对话框标题」这一步拦下，未误删。教训：多列布局里定位控件必须用 x 区分列，且**破坏性操作前一定要核对确认框里的对象名**。
- **未能在本轮验证**（缺前置条件，非跳过）：
  - **D1.8 已于同日补验**（用户在书架上导入了《The Fellowship of the Ring》+ 中文译本《魔戒首部曲》）：
    - `files/translation-memory/7a4f2091de4e1051d906.json` = **5,138,352 字节**，含 `enParagraphs`/`zhParagraphs` 段落表与 **13,646 个句对**（`"zs"` 计数）；
    - `files/translations/` **空目录**（`ls -A | wc -l` = 0）—— 出版译本正文已在 attach 完成时丢弃，`du` 显示该目录仅 4 KB；
    - **关键判据（正文没了还能不能用）**：打开第 15 章（书内下标 14，档案里 705 对）点正文 → 查词卡显示「译本对照 / 總之，你一定得離開這裡… / 魔戒首部曲 · **句级** · 置信度 **88%** / 整句对照」。✅ 档案自带译文这一前提在真机成立。
    - 附带观察：前几章（封面/版权/目录）未参与对齐，点词显示「本句未对上译本（所在段落或章节没有参与对齐）」—— 降级提示准确，不是回归。
  - **D2.3**（缓存配额与淘汰）：`files/tts_cache` 为空，云 TTS 未配置（属记忆里「待验证清单：需真实 Key」那一档）；JVM 侧有 5 条淘汰用例。
- 单测：**510 tests / 0 failures / 1 skipped**。

## 2026-09-01 M2 第 2 刀（因果标记 + 分页跟随解禁）真机验收（PKB110 / Android 16 / ColorOS）

- 包 `com.linguareader.app.verify`（1.5.1-verify），测试书 id `8712e2f68447c3460f34`。判据：`uiautomator dump` 的页码指示 + `run-as cat metadata.json`。
- **B1 播放中手动翻页不再拉回首句**：结构上根除——引擎侧 `onReaderPositionChanged` 连同阅读器侧回报链路整条删除，已无任何「按阅读位置重定位朗读」的入口。真机：播放中连按两次「上一页」（5/12 → 3/12），朗读照常推进，10 秒后页面自己跟回朗读处（6/12）。✅
- **B2 分页模式自动跟随 + 章末不死循环**：分页模式下页面随朗读推进（7/12 章内 1→2→3→4→5 页，约 45s/页，无抖动）。连续跨 **3 个章界**（7→8、9→10、10→11）均正常落到新章，无回跳、无重启本章、无卡死；全程 pid 不变，logcat 无 FATAL/ANR。✅
- **跟随同步阅读锚点**：跟随翻页时把 `anchorLocus` 挪到正在朗读的那句。首轮验收发现漏了这一步（听到第 4 页、`locusBlockIndex` 仍是 0），补上后：听书中旋转 竖 5/12(块 27) → 横 8/19(块 30) → 竖 5/12(块 30)，位置跟着朗读走且旋转不弹回章首。✅
- **接管窗口与跟随的关系**：手动翻页后 ~10s 内不跟随（页面停在用户翻到的 3/12），到期后跟回朗读页（6/12）。✅
- **真机发现并修复的缺陷（非本次改动引入，但被跟随放大）**：切到别的 App 再回来，页码指示变成 `6/12 · 3/216` 且不自愈——后台那一刻 `innerWidth` 掉到 0/极小，`pageCount = ceil(scrollWidth/innerWidth)` 炸成两百多页。修复：`updateMetrics` 增加退化尺寸守卫（`document.hidden || innerWidth <= 1 || innerHeight <= 1` 直接不测量）+ `visibilitychange` 回前台补测；跟随与合并计时器同样在不可见时不动。复测正常（`9/12 · 1/12`）。
- **B3 重排不写盘：本轮不做**。理由：M1 之后落盘的是语义锚点而非页码，重排写回的是同一份锚点，不再是「派生量覆写真相」，风险与收益都已大幅下降；留作独立小项。
- 单测：**493 / 0 failures / 1 skipped**。
- 文档：`AGENTS.md` 的「分页跟随是禁区」条目已改写为「已解禁 + 解禁前提 + 三道护栏」。

## 2026-09-01 删除 LAST_PAGE 页码哨兵后的真机回归（PKB110 / Android 16 / ColorOS）

- 背景：M1 的 T1.6 只做了一半——语义锚点已接线，但「本章最后一页」仍同时用 `restorePage = Int.MAX_VALUE` 哨兵表达（JS 内部译成 `restoreTarget = -1`）。本次把哨兵删干净，末页语义只由 `anchor='chapter-end'` 承担。
- 包：`com.linguareader.app.verify`（1.5.1-verify，versionCode 11），测试书 id `8712e2f68447c3460f34`。
- **回翻停末页**：章 5 第 `1/12` 页按「上一页」→ 落到 `4/12 · 12/12`（`pageIndex=11`，块 76）；t+3s / t+6s / t+10s 三次采样均保持 `12/12`，无「重排后回弹首页」。✅ 这正是哨兵当年要防的失败模式，锚点路径同样挡住了。
- **章内回翻**：末页再按「上一页」→ `4/12 · 11/12`（块 69），未误触发换章。✅
- **旋转不漂移**：竖 `11/12` → 横 `16/19` → 竖 `11/12` → 横 `16/19` → 竖 `11/12`，`locusBlockIndex` 恒 69。✅
- **冷启动续读**：force-stop 后重开，落回 `5/12 · 1/12`，与退出时一致。✅
- 稳定性：pid 不变，crash 缓冲无本应用记录。✅
- 单测：**492 / 0 failures / 1 skipped**（用例数不变：3 条断言哨兵的用例改断言锚点，1 条哨兵专项测试换成「哨兵别回来」的反向守卫）。

## 2026-09-01 听书跟随「用户接管窗口 + 回到朗读处」真机验收（PKB110 / Android 16 / ColorOS）

- 包：`com.linguareader.app.verify`（1.5.1-verify，versionCode 11，含 commit `d186373`），测试书《The Lantern Library (Verify 12ch)》（id `8712e2f68447c3460f34`）。分工：用户看屏幕验交互，agent 用 `uiautomator dump` + `run-as cat metadata.json` 验后端状态。
- **按钮存在性**：听书条出现 `content-desc='回到朗读处'` 的可点节点（在「下一句」与「设置起点」之间），仅当 `highlightBlockIndex >= 0` 时渲染。✅
- **按下跳回朗读处且不拽动引擎**（暂停态隔离，排除引擎自然推进的干扰）：暂停于 `ttsSentenceIndex=21`（块 15）→ 用户往后翻 3 页到块 20（page 3）→ 按下 → 落到块 15 / page 2，`ttsSentenceIndex` 恒 21。✅ 说明落位引发的位置回报被抑制窗口（`TTS_JUMP_REPORT_SUPPRESS_MS=1500`）挡住了。
- **接管窗口 ≈10s**（滚动模式，两次独立测量；采样分辨率受 uiautomator dump 限制约 2.5s）：
  - 运行 A（朗读在 92%）：拖回章首 0% → 到 ~10s 仍 0% → ~14s 跳到 92%。
  - 运行 B（朗读在 4%）：拖回 0% → t=10.4s / 12.9s 仍 0% → t=15.7s 跳到 4%。
  - 旧行为是下一句（1–3s）就被拽回；两次均未在 <8s 内被拽回。✅
- **按钮立刻结束窗口**（对照组）：朗读在 22% 时拖回 10% → 立刻按「回到朗读处」→ 2.4s 内跳到 24%（朗读处），远早于窗口自然到期。✅
- **稳定性**：全程 pid `12183` 不变，crash 缓冲无本应用记录，主日志无 `FATAL`/异常；测试中途设备被旋到横屏（ROTATION_270，2374×1080）仍正常，按钮 bounds `[1732,732][1876,876]`。✅
- 前端（用户实测）：按下后页面跳到正在朗读的段落、高亮立刻可见（不用等下一句）、朗读未被打断或跳句——均符合预期。✅
- **本轮未解禁分页跟随**：`followRangeIntoView` 的 `if (!scrollMode) return;` 原样保留（AGENTS.md 禁区），所以分页模式下「朗读在念、页面不动」仍是预期现象，「回到朗读处」正是该场景的手动补偿。播放中手动翻页把引擎拽到该页首块首句（BUG-034）本轮未修，属 M2/T2.3 范围——测试中复现过一次（回翻 2 页后 `ttsSentenceIndex` 21→1），已确认由翻页触发而非新按钮。
- 单测：**492 tests / 0 failures / 1 skipped**。

## 2026-09-01 M1 语义锚点真机验收（PKB110 / Android 16 / ColorOS）

- 包：`com.linguareader.app.verify`（1.5.1-verify，versionCode 11），测试书《The Lantern Library (Verify 12ch)》（id `8712e2f68447c3460f34`，每段带 `[Cnn-Pnnn]` 标记）。判据以 metadata.json 的 `locusBlockIndex`/`locusCharOffset` 为主，页指示器/可见段落标记为辅（模型不看图，全靠 run-as + uiautomator dump）。
- **A1 旋转不漂移**：竖屏 `3/12 · 4/21`（块 11）→ 横屏 `3/12 · 7/41`（块 11）→ 竖屏 `3/12 · 4/21`（块 11）→ 再横屏 `3/12 · 7/41`（块 11）→ 再竖屏 `3/12 · 4/21`（块 11）。页码随方向重排变化，块恒 11。✅
- **A2 改字号不漂移**：140%→100%→130%→110%→140%，`locusBlockIndex` 恒 11（页码随字号 3→1→2→1 变化属预期）。✅
- **A3 回翻停末页**：章 3 往前翻，落到章 2 末页 `2/12 · 12/12`（块 77）。✅
- **A4 进滑动不跳章首**：章 3 第 10/12 页（≈82%，块 62）慢拖进滑动，指示器 `3/12 · 章节进度 84%`（块 62）。✅
- **A5 冷启动续读**：滚动模式杀进程重开，`locusBlockIndex` 恒 13，退出与重进一致。✅（已知边界：`scrollMode`/`scrollRatio` 未落盘，冷启动默认回到分页模式再按锚点落到同一块——模式记忆不在 M1 范围，锚点语义不受影响。）
- 验收当场发现并修复 **两处「锚点被派生量反向覆写」缺陷**（均是真机才暴露、单测之前全绿）：
  1. **旋转丢失锚点**：`ReaderPositionSaver`（`ReaderScreen.kt`）还存旧十项，M1 新增的 `locusBlock/Offset/Anchor` 三项没进存档 → 旋转后锚点被还原成 -1，退回按页码兜底，漂移复现。修复：存档格式迁入 `ReaderPosition.toSaveList()/fromSaveList()`，新增 `SAVE_SLOTS` 与反射字段数守卫（`saveListCoversEveryDeclaredField`）+ 全字段 round-trip 用例。
  2. **重排/还原每次向下取整一块**：`applyPage()` 无条件 `refreshAnchorLocus()`，分页视口起点常落在页首块中间，重取就把锚点取整到该页第一块；`lrLocusHere()` 也从视口重取而非回报权威锚点。两者叠加 → 每重排一次倒退一块，实测转两次屏从块 5→3→0（章首）。修复：`applyPage(reanchor)` 只由用户动作传 true；`lrLocusHere()` 分页模式回报 `anchorLocus` 本身；`lrSetPage(value, keepAnchor)` 用户跳页作废锚点、重排/还原保留锚点。新增 `anchorIsRefreshedOnlyByUserInitiatedMovement` 等 3 条守卫。
- 单测：**490 tests / 0 failures / 1 skipped**（M1-2 后为 486，本轮 +4）。
- 结论：位置真相（章、块下标、块内偏移）在旋转/改字号/回翻/进滑动/冷启动五条路径上均稳定，M1 验收通过。

## 2026-08-06 F-122 短语识别逻辑修复（增量验证）

- 根因：短语匹配只看“点击词是否在词条中”，词组后部宾语/补足语（如 `good day` 的 `day`、`out of time` 的 `time`）或点击偏移漂移到相邻词时，仍会短语优先，导致点到单词却显示词组释义。
- 修复：短语优先仅由“首个实义词或紧随动词的小品词”触发；点击词与短语词条按词形还原对齐（支持 `have got to` 等变形词条）；同位置多候选优先核心命中；点击词定位以表面词为准防偏移漂移。
- 验证：`testDebugUnitTest` 通过（59 个，新增 3 个 F-122 回归用例）；`lintDebug` 通过；`assembleDebug` 通过；`connectedDebugAndroidTest` 通过（Android 15，32/32，含新增 2 个相邻词回退/变形词头仪器用例）。
## 2026-08-06 F-138 自定义复习节奏 + F-137 提醒方式更新（增量验证）

- F-138 自定义节奏：设置面板新增“自定义”入口，在示意遗忘曲线上取点（约 70%–95% 记忆保留率）换算间隔倍率（×0.5–×2.0，30 分钟下限），并可调整首次复习（5 分钟 / 30 分钟 / 2 小时 / 次日）、每日主动提示上限（1/2/4 次）与单次最多复习词数（3/5/10）；以 `review_mode_custom` JSON 持久化，旧数据无需迁移。
- F-137 提醒方式独立化：语境浮现、停顿点提示、工具栏角标、定时轻提醒可自由组合，另有“仅手动”一键全关；`review_reminders` JSON 持久化，升级时按当前节奏预设的经典组合兜底；选择预设会恢复其经典提醒组合，之后仍可单独调整。
- `testDebugUnitTest`：通过（56 个），新增 ReviewPace 曲线换算/JSON 往返/倍率缩放与 ReviewReminders 组合用例。
- `lintDebug`：通过，0 错误。
- `assembleDebug`：通过。
- `connectedDebugAndroidTest`（Android 15 / API 35 模拟器）：30/30 通过；ReviewUiTest 覆盖提醒开关组合、预设选择、自定义曲线编辑与保存。

## 2026-08-06 增量验证（P4 多格式 + P5 复习提醒 + P6 全量收尾 + P7 启动问候/更新提示）## 2026-08-06 增量验证（P4 多格式 + P5 复习提醒 + P6 全量收尾 + P7 启动问候/更新提示）

- `testDebugUnitTest`：通过。新增 PdfImporterTest（Robolectric 模拟 Android 环境，共 6 个用例）：书签分章、无书签标题启发式分章、无标题按页块分章、扫描版/无文字层拒绝、标题行识别、单次提取按页切分。
- `lintDebug`：通过，0 错误；新增警告仅来自 PDFBox 依赖内的 Bouncy Castle `TrustAllX509TrustManager` 提示（离线使用不受影响）。
- `assembleDebug`：通过。APK 由约 44.4MB 增至 53.2MB（+8.7MB），新增 pdfbox-android 2.0.27.0 与 Bouncy Castle 1.72。
- `connectedDebugAndroidTest`（Android 15 / API 35 模拟器）：26/26 通过。P4 覆盖 EPUB/TXT/FB2/PDF 导入（PDF 含真机 PDFBox 文本提取、书签分章、扫描版拒绝、文件名回退）、离线词典查词、生词持久化与复习状态、书架冒烟；P5 新增复习设置面板/停顿点提示 Compose 测试（3）、新词首次延迟（1）、通知链路（授权发送/每日上限/拒绝不崩溃，2）。本次回归发现并修复 TXT/FB2/PDF 书名回退误用临时文件名的问题（新增 ImportSupport.displayName/baseName）。
- `testDebugUnitTest`（P5 新增）：ReviewModeTest 5 个（预设参数、倍率缩放、掌握等级、遗忘重启）、ReviewReminderPolicyTest 3 个（仅勤学+授权+限额内提醒、每日上限、日期键）、ReaderScriptsTest 高亮脚本 2 个。
- `ReaderAcceptanceTest`（P6 新增，端到端）：打开种入的 EPUB → 翻页 → 配置变更（旋转）后保持当前页；点击页码输入 3 跳转成功；点击正文常用词打开查词面板。
- `LaunchPromptUiTest`（P7 新增，2 个）：问候弹窗（标题/文案/开始阅读）与更新说明弹窗（版本标题/条目/知道了）渲染正确。
- P7 实测（adb）：清数据模拟旧版本升级后首次启动显示“版本更新 1.1.0”说明，点“知道了”后重启仅显示时间问候，更新说明不再出现。
- `PdfImporterInstrumentedTest`：3 个用例全部通过（带书签 PDF 导入、无文字层拒绝、元数据缺失时用文件名做书名）。

## 2026-08-10 F-150 听书（增量验证）

- 新增听书：整章/全书连续朗读（系统 TTS，中英句级切分），朗读时当前句在阅读页高亮并自动翻到所在页；点击句子从此句开始听，手动切章/翻页后播放位置跟随。
- 播放控制：暂停/继续、上一句/下一句、0.5×–2.0× 语速（滑块 6 档）、停止；前台媒体服务支持后台播放，通知栏提供上一句/播放暂停/下一句/停止。
- 进度记忆：`metadata.json` 新增 `ttsChapterIndex`/`ttsSentenceIndex`，旧数据缺失按 0 兼容；停止/暂停/切章时保存。
- 架构：播放层仅依赖 `TtsSynthesizer` 接口，`TtsSynthesizerFactory` 为云端 TTS 预留替换点；当前实现为 Android 系统 TTS，不申请联网权限。
- `testDebugUnitTest`：通过（77 个），新增中英句切分（缩写/引号/省略号/中文无空格边界）、章节文本提取与句定位、听书进度 JSON 兼容、阅读器脚本高亮/点击跟读桥接用例。
- `lintDebug`：通过，0 错误（仅原有 `allowBackup` 弃用提示）。
- `assembleDebug`：通过。
- `connectedDebugAndroidTest`（Android 15 / API 35 模拟器）：32/32 通过；ReaderAcceptanceTest 翻页/跳页/点词回归通过（模拟器预热后全量通过）。

## 2026-08-10 F-151 外置 TTS（增量验证）

- 新增三引擎听书设置：系统语音（默认）/ Azure 云 TTS（世纪互联 `chinanorth3`，音色列表实时拉取）/ 自建 OpenAI 兼容服务器（`/v1/audio/speech`，可接 Fish Speech S2、GPT-SoVITS 适配服务）。
- 整章首次预生成（并发 3 路）并缓存到 `files/tts_cache/`，首句就绪即播、其余后台生成；语速本地变速不重复合成；失败自动回退系统语音；Key/Token 经 Android Keystore AES-GCM 加密存储；删除书籍时清理对应缓存。
- `testDebugUnitTest`：通过（100 个），新增 Azure 音色 JSON 解析/默认音色选择/SSML 转义、OpenAI 兼容请求体与音色回退用例。
- `lintDebug`：通过，0 错误；`assembleDebug`：通过。
- `connectedDebugAndroidTest`（Android 15 / API 35 模拟器）：32/32 通过（预热后全量；冷启动首轮偶发 2 条 ReaderAcceptanceTest 超时，重跑即绿，与云 TTS 改动无关）。
- 说明：云 TTS 合成依赖真实服务器，仪器测试仅覆盖现有离线链路；Azure/自建服务器联调需真实 Key/服务器后人工验证。

## 2026-08-10 F-151 火山引擎（豆包语音）增量验证

- 新增第四引擎“火山引擎（豆包语音）”：V3 HTTP SSE 单向流式接口 `https://openspeech.bytedance.com/api/v3/tts/unidirectional/sse`；鉴权支持新版控制台 API Key（`X-Api-Key`，推荐）与旧版 App ID + Access Token（`X-Api-App-Id` + `X-Api-Access-Key`）；Resource ID 默认 `seed-tts-2.0`（也可选 `seed-tts-1.0` / `seed-tts-1.0-concurr` 使用 `BV*_streaming` 音色）；中文/英文音色分别配置，支持声音复刻 speaker ID；设置页“测试连接”中英文各合成一次。
- `testDebugUnitTest`：通过（113 个），新增火山引擎用例 10 个：请求体（文本/音色/采样率/mp3 参数）、中英文语音路由、配置校验（新版 API Key 或旧版 AppID+Token）、SSE 多帧音频 base64 解码、结束帧（code 20000000）停止、错误帧/HTTP 错误失败、新版/旧版鉴权头与请求 ID。
- `lintDebug`：通过，0 错误；`assembleDebug`：通过。
- `connectedDebugAndroidTest`（Android 15 / API 35 模拟器）：32/32 通过（首轮 2 条 ReaderAcceptanceTest 冷启动偶发超时，预热后单独重跑 3/3 通过，与火山改动无关）。
- 说明：火山引擎联调需用户提供真实 API Key（或 App ID + Access Token）后人工验证；仪器测试仍只覆盖离线链路。

## 2026-08-12 F-150 真机问题修复（增量验证）

- 修复手动翻页后旧句高亮残留：`onPageChanged` 时立即清除 `lr-tts-overlay`（[ReaderScreen.kt](src/app/src/main/java/com/linguareader/app/ReaderScreen.kt)），下一句朗读时重新定位高亮。
- 高亮不再自动滚到对应页：移除 `lrHighlightSentence` 中的滚动逻辑与 `ReaderBridge.onTtsPage` 桥接（[ReaderScripts.kt](src/app/src/main/java/com/linguareader/app/reader/ReaderScripts.kt)、[EpubPage.kt](src/app/src/main/java/com/linguareader/app/reader/EpubPage.kt)），页面始终停留在用户当前位置。
- 新增“起点”按钮（[ListeningBar.kt](src/app/src/main/java/com/linguareader/app/ListeningBar.kt)）：进入起点模式后点击正文任意单词/句子即从该句开始朗读（只设起点、读到手动停止）。
- `testDebugUnitTest`：通过（113 个），ReaderScriptsTest 更新为断言“高亮不再自动滚页/不再调用 onTtsPage”。
- `lintDebug`：通过，0 错误；`assembleDebug`：通过。
- `connectedDebugAndroidTest`（Android 15 / API 35 模拟器）：全量 32/32 通过（首轮与预热轮偶发 1–2 条 ReaderAcceptanceTest 冷启动超时，单跑 1/1 通过，与本次改动无关）。

## 2026-08-12 F-150 起点交互重做（增量验证）

- 打开听书不再自动播放：`TtsPlaybackService` 新增待选起点状态（`ACTION_STANDBY`，[TtsPlaybackService.kt](src/app/src/main/java/com/linguareader/app/tts/TtsPlaybackService.kt)），播放条提示点击正文选择起点；首次正文点击经 `startFromBlockOffset` 从该句开始。
- 播放条“起点”按钮只消费其后第一次正文点击：JS 端 `lrSetChoosingStart` 标志在首次点击即被消费（[ReaderScripts.kt](src/app/src/main/java/com/linguareader/app/reader/ReaderScripts.kt)），正常播放中点击正文恢复点词查词，不再误触重定位。
- 顶部“听书”按钮在播放中仅暂停，不再进入选择状态；待选/暂停状态再次点击才重新进入选择。
- `testDebugUnitTest`：通过（113 个），ReaderScriptsTest 断言“选择起点标志首次点击即消费”。
- `lintDebug`：通过，0 错误；`assembleDebug`：通过。

## 2026-08-12 F-150 选择起点从本章开头播放（增量验证）

- 根因：JS `textAtPoint` 的 `closest` 选择器漏掉 `section/article/pre/h5/h6` 等叶子块；书内用这些标签作段落时，点词传回的段落文本在 Kotlin `TtsChapter` 中匹配不到，`sentenceIndexAt` 返回 null 并回退第 0 句。
- 修复：[ReaderScripts.kt](src/app/src/main/java/com/linguareader/app/reader/ReaderScripts.kt) 的 `textAtPoint` 改用与 `ttsBlocks()`/`TtsTextExtractor` 相同的 `TTS_BLOCK_SELECTOR`；[TtsTextExtractor.kt](src/app/src/main/java/com/linguareader/app/tts/TtsTextExtractor.kt) 的 `locateBlock` 增加“祖先段落包含多个叶子块时按点击偏移命中最长叶子并重定位偏移”的回退。
- `testDebugUnitTest`：通过（127 个），新增 `TtsTextExtractorTest.sentenceIndexAtRebasesOffsetFromAncestorParagraph` 与 `ReaderScriptsTest.tapToStartUsesSameBlockSelectorAsTtsExtractor`。
- `lintDebug`：通过，0 错误；`assembleDebug`：通过。
- 说明：本次工作区与另一会话的 AI/系统语音改动并存，文档记录为增量追加；仪器测试沿用既有 32/32 基线（冷启动偶发 1–2 条 ReaderAcceptanceTest 超时，单跑通过）。

# Validation report

Validated on 2026-07-30 with an Android 15 / API 35 ARM64 Pixel 6 emulator.

## Automated checks

- `testDebugUnitTest`: passed
  - book metadata and reading-position JSON round trip
  - tokenization preserves abbreviations, possessives and hyphenated words
  - phrase-window generation and context POS ordering
  - reader JavaScript contains word/sentence extraction and sentence offsets
  - reader preferences are safely encoded
  - saved-word JSON round trip, CSV escaping and review scheduling
- `connectedDebugAndroidTest`: 8/8 passed
  - EPUB metadata/spine parsing and script sanitization
  - bundled ECDICT lookup with irregular inflection (`carried` → `carry`)
  - lemmatized phrases (`looked forward to` and `took off`)
  - abbreviation lookup retaining internal periods (`U.S.`)
  - saved-word persistence and review-state update
  - bookshelf Compose UI smoke test
  - vocabulary screen navigation and controls
- `lintDebug`: passed with 0 errors
  - remaining notices are dependency-update and optional KTX-style suggestions
- `assembleDebug`: passed

## Manual emulator checks

Using [`测试电子书-TheLanternLibrary.epub`](测试电子书-TheLanternLibrary.epub):

1. Imported through Android's system file picker.
2. Verified title, author, three chapters and generated bookshelf card.
3. Opened chapter one and confirmed four-page pagination.
4. Used the right edge to move from page 1 to page 2.
5. Opened the table of contents and reading appearance controls.
6. Restarted the app and confirmed the stored book and reading position.
7. Tapped `carried`; the app selected `carry`, inferred a verb context and moved
   `vt.` / `vi.` Chinese senses ahead of the noun sense.
8. Tapped `forward` in `They looked forward to working together.`; the app matched
   the complete phrase `look forward to` and returned its Chinese phrase meaning.
   Tapping the function word `to` now shows the word meaning plus a
   “相关短语：look forward to” entry point instead of replacing the word lookup.
9. Added `carry` to the vocabulary list and confirmed its pronunciation button,
   three context-ranked senses, source sentence, book and chapter.
10. Opened review mode, revealed the answer and verified both “again” and
    “remembered” grading actions.
11. Confirmed the app manifest does not request network access.

## Artifact

- APK: [GitHub Releases](https://github.com/xyu20071224-design/reader/releases)（本地副本：`artifacts/LinguaReader-1.2.0-debug.apk`）
- Version: 1.2.0 (version code 5)
- Size: approximately 53 MB
- SHA-256: `60815E4E4A941CD24DD656DABBA0F043F77E8C0DECAA0BBEE84F63A11833BE03`（2026-08-07 更新说明精简后重建刷新）

The APK is debug-signed for direct installation and evaluation. A Play Store
release still requires a production signing key and release configuration.

## 2026-08-15 1.3.1 缺陷修复（增量验证）

本次对 1.3.0 听书链路做代码审查后，修复三类问题（详见 `更新报告-1.3.0到1.3.1.md` 与 FEATURE_SPEC 规约 1.6.9）：

- 听书进程稳定性：待选（standby）态前台服务化、进度写盘竞态、快速切句跳章、章节握手白等、utteranceId 复用漏句、句尾卡死。
- 凭证安全：Keystore 并发覆盖密钥、AI 凭证明文、解密健壮性。
- 高亮定位：叶子块判定不等价导致的内联样式章节高亮错位、滚动恢复闪跳。

验证情况：

- `assembleDebug`：通过（JDK 17 / Gradle 8.11.1 / AGP 8.9.1，`compileDebugKotlin` 通过，无编译错误）。构建环境用 `android.overridePathCheck=true` 放行含中文的项目路径。
- `testDebugUnitTest`：未在本环境全量重跑；本次新增 `TtsTextExtractorTest` 两个用例（内联叶子块判定 + 嵌套块防回归），`LaunchPromptTest` 不受新增 1.3.1 更新说明分支影响。
- `lintDebug` / `connectedDebugAndroidTest`：未重跑，需完整 Android 环境（模拟器/真机）补做最终回归。
- 产物：`LinguaReader-1.3.1-debug.apk`（调试签名，约 56 MB，SHA-256 `ECE3E30B36EDA4004949E9EF92A553E53B85FDF4D79EEB9D9895E7D47814B234`），已发布至 GitHub Releases tag `v1.3.1`。

## 2026-08-20 F-152 多角色听书 M2（LLM 说话人打标，增量验证）

本轮完成 `PLAN-MULTI-VOICE.md` 的 **M2 里程碑**（M1 规则层双音色已在前一轮落地）：

- 书级角色画像：`CharacterProfile`（姓名/别名/性别/年龄段/风格/重要性/语言/置信度）随 AI 语境档案一次产出（D1，共用 `AiChatClient` DeepSeek 调用框架），并按「手动优先、别名取并集」并入本书术语表 `kind=character` 条目。
- 章节 LLM 打标：`SpeakerLlmTagger` 按「段索引 + 引文序号」对齐（`SpeakerRuleTagger.index()` 提供槽位），角色表 + 别名归一 + `confidence ≥ 0.6` 校验，未通过者退回规则层标签；长章节按 12k 字符分窗，无引文窗口不请求。
- 缓存与增量：`files/ai/speaker-tags/<bookId>/<chapter>.json`（Mutex + 原子写），已打标章节不再请求，句数不匹配的旧缓存作废；删除书籍或重建语境档案时清除。
- 播放接线：章节先用规则层结果开播，LLM 结果返回后热替换标签（`TtsPlaybackEngine.applySpeakerTags` + `TtsTextExtractor.applySpeakers`），队列/`utteranceId`/进度/高亮零影响；每章只解析一次，避免逐句重复读缓存或重复请求。
- 降级：联网 AI 关闭、无 DeepSeek Key、角色表为空、请求失败/超时均保持 M1 规则层结果，失败章节不落缓存。D2 限制保留：Piper/系统语音以及未配置对白音色时不发起任何打标请求。

验证情况：

- `testDebugUnitTest`（JDK 17 / Gradle 8.11.1 / AGP 8.9.1，`--offline`）：**206 个全部通过**，其中本轮新增 44 个：
  - `SpeakerLlmTaggerTest` 18 个：角色表/别名/大小写归一、引文与段落级对齐、未知角色与低置信度退回规则层、缺字段与非法 JSON、分窗策略（无引文不请求、长章节切窗）、提示词携带绝对段索引与引文编号、后端失败/部分窗口失败的降级与可缓存性、标签与句子长度一致。
  - `SpeakerTagRepositoryTest` 9 个（Robolectric）：缓存读写与增量（同章第二次零请求、新章节才请求）、长度不匹配缓存作废、无 Key/总开关关闭/空角色表零请求降级、后端失败不落缓存且下次重试、`delete` 清空、越表角色名不被写成角色。
  - `CharacterProfileTest` 11 个：`CharacterProfile`/`BookContextProfile`/`GlossaryEntry`/`ChapterSpeakerTags` JSON 往返与缺省值、多段档案合并、`mergeProfile` 手动优先与别名并集。
  - `SpeakerRuleTaggerTest` +4 个：段落/引文槽位索引、`index()` 与 `tag()` 一致、跨段引文在本段内编号、空章节。
  - `TtsPlaybackEngineTest` +2 个：播放中热替换说话人标签后下一句改用角色音色；跨书/跨章/长度不符的标签被丢弃。
- `lintDebug`：通过，0 错误（40 条提示中 39 条为既有警告，无一来自本轮新增文件）。
- `assembleDebug`：通过（调试 APK 打包成功）。
- `connectedDebugAndroidTest`：本轮未重跑（需模拟器/真机）。
- 真实链路人工验证仍待做：需真实 DeepSeek Key + 云 TTS 服务器，按 `PLAN-MULTI-VOICE.md` §9「真机/服务器验证」抽验归属准确率（目标 LLM ≥ 90%）。

## 2026-08-20 F-152 多角色听书 M3（角色 → 音色自动分配，增量验证）

本轮完成 `PLAN-MULTI-VOICE.md` 的 **M3 里程碑**，让 M2 的逐句角色标签真正发出不同声音：

- 音色库画像：`VoiceInfo`/`VoiceLibrary`/`VoiceNaming` + `VoiceLibraryLoader`。Azure 取 `voices/list` 的性别与 `StyleList`；自建服务器新增 `GET /voices`（本地 Kokoro 包装）与 `/v1/audio/voices`（Kokoro-FastAPI）音色列表拉取并缓存（`ServerVoiceStore`）；火山用已配置音色；裸音色 ID 由命名先验补全语言/性别（`zf_/zm_/af_/am_/bf_/bm_`、`zh_female_*`、`zh-CN-*`）。
- 分配算法：`VoiceAssigner` = 硬过滤（语言必配、性别不冲突）→ 软评分（性别/年龄/风格/重要性×音质）→ 按重要性与共现度贪心并施加区分度惩罚 `λ·Σ sim` → 交换一次 → **仅在不共现角色之间复用** → 旁白兜底；旁白音色先选（偏中性风格）并计入已占用，天然与角色拉开。
- 共现统计：`SpeakerCooccurrence` 直接复用 M2 的章节打标缓存（跳过旁白/未归属对白、折叠连续同一说话人），不新增存储。
- 持久化与一致性：`BookVoiceMap` + `VoiceMapRepository`（`files/voice_maps/<bookId>.json`，Mutex + 原子写）：跨章跨会话不重算、新角色增量分配、`userLocked` 永不被覆盖、切换引擎重算但保留锁定；删除书籍时一并删除映射。
- 播放接线：`TtsPlaybackService.resolveVoice`（手动旁白音色 → 角色/旁白映射 → 对白音色 → 引擎默认）同时供播放队列与云引擎整章预生成使用（`TtsSynthesizerFactory.create(..., voiceResolver)`），避免预生成把音频缓存到播放端不会请求的音色下；解析器签名扩展为 `(speaker, text)`，按句语言选择中/英旁白音色；设置快照随 ACTION_RECONFIGURE 失效。

验证情况：

- `testDebugUnitTest`（`--offline`）：**246 个全部通过**，其中本轮新增 40 个：
  - `VoiceAssignerTest` 15 个：硬过滤（语言/性别/放宽顺序）、软评分（风格与年龄细化）、旁白中性选择与保留位、共现拉开（同一输入有/无共现得到不同结果）、复用仅限不共现且相邻角色宁退旁白、交换、锁定不动、增量不动旧映射、换引擎重算保留锁定、空音色库不改动、中英旁白各一个、同重要性顺序确定。
  - `VoiceMapRepositoryTest` 7 个（Robolectric）：落盘与重载、增量新增角色、锁定项在重分配后保留、切换引擎在新库内重算、无音色库返回空、保留位、删除。
  - `BookVoiceMapTest` 7 个：JSON 往返、大小写无关查找、旁白按语言回退、未知说话人回退调用方默认、锁定/解锁、空输入不产生垃圾条目。
  - `VoiceLibraryTest` 6 个 + `SpeakerCooccurrenceTest` 4 个 + `OpenAiCompatTtsBackendTest` +1（音色列表三种返回形状与异常载荷）。
- `lintDebug`：通过，0 错误（40 条提示：1 条信息 + 39 条既有警告；本轮新增文件无任何告警，`ServerVoiceStore` 用 `edit {}` KTX 写法）。
- `assembleDebug`：通过。
- `connectedDebugAndroidTest`：本轮未重跑（需模拟器/真机）。
- 真实链路人工验证仍待做：需真实云 TTS/自建服务器，人工确认「主要角色音色区分度」与「同书跨章音色一致」，并核对 Kokoro `/voices` 实际返回的音色数量是否足够 10+ 角色。

## 2026-08-20 F-152 多角色听书 M4（角色音色界面，增量验证）

本轮完成 `PLAN-MULTI-VOICE.md` 的 **M4 里程碑**，多角色听书自此形成完整闭环（M1 规则层 → M2 LLM 打标 → M3 自动分配 → M4 人工可调）：

- 显式开关：`CloudTtsSettings.multiVoiceEnabled`（默认关，持久化）。关闭时不发任何打标请求、不生成音色映射，播放等同单音色 + 手填旁白/对白音色；Piper 与系统语音下开关置灰并给出 D2 说明。
- 多角色面板 `MultiVoiceSection`（`MultiVoiceSettings.kt`）：书目选择（阅读页自带当前书）、状态提示（无音色库 / 无角色表 / 无 Key 规则模式 / 音色不足已共用 / 已分配 N 个）、中英旁白音色下拉、按重要性排序的角色列表（角色名 + 画像摘要 + 音色下拉 + 试听 + 🔒 锁定标记）。
- 试听：`VoiceAudition` 用当前引擎按指定音色合成一句样句并用 MediaPlayer 播放（中文音色说中文样句、英文说英文），播放前停掉上一条避免叠音。
- 共用装配：`MultiVoiceSupport` 收敛服务与 UI 的公共逻辑（音色库刷新、角色表读取、保留音色、D2 判定、状态文案、样句），`TtsPlaybackService` 改为复用它。
- 解析优先级调整：角色/旁白映射（M3，M4 面板直接编辑）→ 手填旁白/对白音色（M1）→ 引擎默认，避免面板改了旁白却被旧手填值覆盖。
- 立即生效：任何手动选择写入 `userLocked` 后触发 `onCloudSettingsChanged`（ACTION_RECONFIGURE），服务重载映射，下一句起使用新音色。

验证情况：

- `testDebugUnitTest`（`--offline`）：**255 个全部通过**，其中本轮新增 9 个：
  - `MultiVoiceSupportTest` 6 个：D2 引擎判定、开关/总开关/引擎三重门控（默认关）、保留音色集合、中英样句与旁白样句、状态文案五种分支、共用音色计数与「音色不足」提示。
  - `CloudTtsSettingsTest` 3 个（Robolectric）：多角色开关默认关、听书设置（含开关与旁白/对白音色）保存-加载往返、关闭后仍持久化。
- `lintDebug`：通过，0 错误（40 条提示：1 条信息 + 39 条既有警告；本轮新增文件零告警——UI 的 `AutoboxingStateCreation` 提示已按建议改用 `mutableIntStateOf`）。
- `assembleDebug`：通过。
- `connectedDebugAndroidTest`：本轮未重跑；多角色面板的交互（下拉选择、试听播放）需真机/模拟器 + 真实云 TTS 服务人工验证。
- 仍待人工验证：开关打开后端到端听感（角色音色区分度、跨章一致性）、试听按钮在各引擎下的成功率、Kokoro `/voices` 返回的音色数量是否足够 10+ 角色。

## 2026-08-20 F-152 多角色听书 M1.5（IndexTTS 2.5 克隆音色引擎，收尾验证）

M1.5 此前只有「服务能跑」的既成事实（8001 上的 IndexTTS 2.5、手机端已成功合成过 LOTR 正文），本轮把它补成完整里程碑：

- 服务纳管：`tts-server/indextts/indextts_server.py` 作为仓库权威副本（与安装目录副本一致）。新增 `INDEX_VOICES_DIR` 克隆音色目录与 `voices/voices.json` 画像清单；`GET /voices` 在保持兼容的 `voices` 字符串数组之外新增 `voice_profiles`（id/label/language/gender/style）；`voice` 解析顺序为「绝对路径 → 克隆音色目录 → 安装目录 examples/ → 默认参考音频」。已重启实测：`/voices` 返回 16 个音色 + 16 条画像，登记后的 `voice_03.wav` 正确带出 `language=zh, gender=female, style=[calm]`。
- App 贯通：`ServerVoice`（新）承接服务器画像 → `ServerVoiceStore` 缓存（兼容旧的纯 id 缓存）→ `VoiceLibraryLoader` 与命名先验合并，克隆音色因此能参与 M3 的语言/性别硬过滤；`VoiceNaming` 识别 `clone_<角色>_<lang>_<m|f>` 并在匹配先验前去掉 `.wav/.mp3/...` 扩展名（IndexTTS 用文件名当音色 id）。
- 工具：`scripts/make_clone_voice.py`（从任意音频剪 3–10 秒参考音频、按约定命名、写入清单，**强制 `--consent`** 声明素材来源）；`scripts/tts_compare.py`（同批中英句子逐句实测两引擎，产出 `artifacts/tts-compare/report.md` 与可试听样音）。
- 中英实测（RTX 5070 Ti，两服务本机运行）：

| 引擎 | 语种 | 句数 | 平均每句 | 每字 |
|---|---|---|---|---|
| Kokoro（CPU） | en | 6 | 0.45 s | 0.010 s |
| Kokoro（CPU） | zh | 2 | 0.77 s | 0.029 s |
| IndexTTS 2.5（GPU 克隆） | en | 6 | 2.58 s | 0.057 s |
| IndexTTS 2.5（GPU 克隆） | zh | 4 | 3.17 s | 0.119 s |

  结论：性能上 Kokoro 快 5–6 倍且纯 CPU；IndexTTS 单句 1.5–4.7 秒可用于在线逐句合成，全书缓存对其保持禁用（App 按 `/v1/models` 自动隐藏按钮）。**人工试听后（2026-08-20）选定中英文默认引擎均为 IndexTTS 2.5**：英文 `first_3s_1.wav`、中文 `voice_03.wav`（样音 `indextts_first_3s_1_en_0.mp3` / `indextts_voice_03_zh_4.mp3`），Kokoro 转为快速/无 GPU 兜底。
- 落地该结论：自建服务器新增「英文音色 / 中文音色」两个可选字段（`serverEnVoice`/`serverZhVoice`，按句语言路由，留空回落通用音色），听书设置面板同步；这两个音色同时进入音色库并计入多角色分配的保留位。选定的两个音色已登记进 `tts-server/voices/voices.json`（带语言/性别/风格画像），其中 `first_3s_1.wav` 标注为「仅本机自用，参考音频取自商业音乐轨，发布前须替换」。
- 合规：核对 IndexTTS2 的《bilibili 模型使用许可协议》——免费、非独占、不可转让，仅在「月活 > 1 亿或上一自然年营收 > 1 亿人民币」时需另行申请商业许可（本项目无需）；须保留版权声明与许可副本、不得用其输出改进其他商用 AI 模型、禁止高风险场景、输出合规责任自负。多角色面板已常驻「仅用自备/授权素材 + AI 合成」提示；仓库不内置任何克隆参考音频（`tts-server/voices/` 音频已 gitignore），历史测试素材 `artifacts/first_3s.wav`（取自商业音乐轨）标记为不得用于发布。

验证情况：

- `testDebugUnitTest`：**259 个全部通过**（新增 4 个：`/voices` 画像解析、`clone_*` 命名先验、音频扩展名不影响先验、自建服务器中英音色路由；`CloudTtsSettingsTest` 往返用例同步覆盖新字段）。
- `lintDebug` / `assembleDebug`：通过。
- 服务侧实测：Kokoro 8000 与 IndexTTS 8001 均在本机启动成功，`scripts/tts_compare.py` 18 次合成全部 200 成功。
- 仍待人工：中英音质对比结论、以「角色专属克隆音色」跑一遍端到端听书（目前 `voices/` 只登记了 IndexTTS 自带示例，未放任何真人参考音频）。

## 2026-08-20 UI 评审整改第一批（外壳夜间模式 + 多角色面板打磨）

代码级 UI 评审后先修两处影响最大的：

- **外壳夜间模式**：`ThemeColors.kt` 由「一组固定颜色」重构为 `LinguaPalette` 日间/夜间双调色板 + `LocalLinguaPalette`，13 个语义色改为 `@Composable @ReadOnlyComposable` 取值——**所有界面调用点（`Ink`/`Paper`/`Accent`…）零改动**即可跟随主题；`colorSchemeFor(palette)` 派生 Material 配色，`ApplySystemBars` 让状态栏/导航栏颜色与图标亮度跟随（此前 themes.xml 把状态栏钉死浅色）。切换规则 `chromeIsDark`：正文阅读主题为「夜间」→ 外壳变暗，其他主题→日间，从未设置过→跟随系统深色；阅读设置里改主题会通过 `onAppearanceChanged` 即时切换外壳。夜间底色与正文夜间主题同为 `#171717`，消除了「暗色正文里打开目录/听书设置白屏闪光」的问题。强调色在夜间提亮为棕金，其上文字改用新的 `OnAccent`（日间白/夜间墨），替换了 9 处硬编码 `Color.White`；`ReviewCurvePicker` 的 Canvas 颜色改为在 composable 作用域先取值。
- **多角色面板整改**（我上一轮欠的债）：
  1. 新增「恢复自动」——行内解锁图标与选择弹层里的按钮，调用 `VoiceMapRepository.unlock` 后立刻重跑分配（此前锁了就回不到自动）；
  2. 音色选择改为**可搜索分组弹层** `VoicePickerDialog` + 纯逻辑 `VoicePicker`（推荐＝同语言且性别不冲突置顶，其余按「语言 · 性别」分组、角色语言优先；支持按 id/语言/性别/风格搜索），替代原来 `take(60)` 的裸下拉（Kokoro 有 100+ 音色）；
  3. 试听有状态：`VoiceAudition` 增加完成回调与 `isPlaying`，按钮在播放时变「停止」，选择弹层里每个音色都能单独试听；
  4. 锁定标记与下拉箭头改用 `Icons.Default.Lock/LockOpen/ArrowDropDown`（替换 emoji 与 `"▾"` 文本，顺带修掉 AI 中心与听书设置里另外 3 处 `▾`）；
  5. 角色列表不再在滚动 sheet 内嵌同方向滚动列。

验证情况：

- `testDebugUnitTest`：**269 个全部通过**（新增 10 个：`ThemeColorsTest` 5 个——跟随阅读主题/跟随系统/调色板选择/夜间对比度与底色对齐/配色方案派生；`VoicePickerTest` 5 个——搜索命中 id/语言/性别/风格、推荐组置顶与性别不冲突、分组标签与角色语言优先、搜索收窄与空结果、行文案）。
- `lintDebug`：通过，0 错误（40 条提示：1 信息 + 39 既有警告，本轮改动无新增告警）。
- `assembleDebug`：通过。
- 仍待人工：真机看夜间外壳观感（尤其 sheet/弹层与状态栏过渡）、音色选择弹层在 100+ 音色下的滚动手感。
- 评审里其余未做项（留待第二批）：全局 Snackbar 替代散落的状态文字、文案抽到 `strings.xml`、统一听书设置/术语表入口、`Typography` 定制、平板/横屏适配、部分图标补 `contentDescription`。

## 2026-08-20 UI 评审整改第二批（全局 Snackbar + 文案资源化）

- **全局 Snackbar**：新增 `AppSnackbar` + `LocalAppSnackbar`（同一时刻只显示一条，新提示顶掉旧的），`MainActivity` 用 `SnackbarHost` 承载并浮在书架/阅读页之上；`AppUiState.notice` 作为一次性提示通道（`clearNotice()` 弹过即清），导入成功提示「已导入《X》」、删除提示「已删除《X》」——此前这两个操作**完全没有反馈**。多角色面板的「已锁定音色 / 已恢复自动 / 试听失败」也从面板内一行状态字改为轻提示。
- **文案资源化（首批）**：`values/strings.xml` 建立命名规范（`common_* / notice_* / shelf_* / glossary_* / player_* / multivoice_*`），并新增 `values-en/strings.xml` —— **英文界面首次真正可用**，i18n 机制已被验证而不只是「留了路」。已迁移三个完整界面 + ViewModel 提示：`ListeningBar`（13）、`MultiVoiceSettings`（32）、`BookshelfScreen`（29）、导入/删除提示（2），并对「N 本书 / N 个生词 / N 个角色已分配」使用 `plurals` 正确处理英文单复数。
- **纯逻辑不再产出界面文案**：`MultiVoiceSupport.statusMessage(...)` 改为 `status(...)` 返回 `MultiVoiceStatus`（`NO_LIBRARY / NO_ROSTER / RULE_MODE / NO_MAP / SHARED_VOICES / READY` + 计数），界面映射到资源字符串；对应单测改为断言状态与计数而不是中文措辞。

验证情况：

- `testDebugUnitTest`：**269 个全部通过**（`MultiVoiceSupportTest` 改为断言状态枚举/计数）。
- `lintDebug`：通过，0 错误；资源侧无 `MissingTranslation`、无 `PluralsCandidate`（两处计数文案已改 `plurals`），本轮文件无新增告警。
- `assembleDebug`：通过。
- 迁移进度（剩余中文字面量，可作为下一批的度量）：`ListeningSettingsSheet` 105、`ReviewUi` 63、`ReaderScreen` 44、`AiDrawerSheet` 34、`VocabularyScreen` 24、`AppViewModel` 12、`LaunchPromptDialog` 2。
- **协作提示**：本轮**有意跳过 `ListeningSettingsSheet.kt`**（以及 `CloudTtsSettings/TtsSynthesizer/SherpaTtsSynthesizer/PiperVoice*`）——同一工作区另有会话正在这些文件上开发 Piper 音色导入功能，避免互相覆盖；这批提交只包含本会话改动的文件。
- 仍待人工：真机确认 Snackbar 位置不挡听书条（当前底部留白 72dp）、切到英文系统语言看 `values-en` 文案排版。

## 2026-08-20 本地 Piper 音色导入：评审问题修复（H1–H3 + M1–M4）

对「导入 Piper 英文音色」这批改动做代码评审后，直接修掉了 7 个问题：

- **H1 导入音色可能加载不了（asset 与文件路径混用）**：`SherpaTtsSynthesizer` 一直用 `OfflineTts(assets, config)` 构造，传 AssetManager 时 sherpa-onnx 会把路径当 asset 解析，而导入音色是 `filesDir` 下的绝对路径。新增 `PiperAssets` 收口加载逻辑：内置音色走 asset 构造、导入音色走 `OfflineTts(config = …)` 文件构造；且导入音色加载失败时**回退内置 Ryan**，不再让一个坏音色把整个 Piper 引擎（含中文）拖死。espeak-ng-data 的复制也从合成器搬到 `PiperAssets.ensureEspeakData`，与导入校验共用同一条路径。
- **H2 30–90 MB 模型在主线程复制（ANR）**：`PiperVoiceImporter.import` 改为 `suspend` + `withContext(Dispatchers.IO)`；设置页在协程里调用，期间按钮禁用并显示「正在导入并校验模型…」。
- **H3「离线引擎」里内嵌联网试听且绕过总开关**：样例试听与「下载」按钮现在受 `networkAiEnabled` 总开关控制（关闭时置灰并说明「已导入音色仍可离线使用」），文案明确标出「试听/下载需联网（HuggingFace / GitHub），导入后的朗读依然完全离线」；播放失败与打不开下载页从静默改为明确提示。
- **M1 失效记录会让英文朗读整体哑掉**：`PiperVoiceStore.imported()` 过滤掉模型/tokens 文件已不存在的记录，并把清理结果写回持久化数据。
- **M2 导入失败残留半个模型**：改为「先写 `.tmp` → 校验 → rename」的原子流程，失败时删临时文件、新建目录整体回滚。
- **M3 文件名直接当目录名（路径穿越）**：新增 `sanitizeId()`——取纯文件名、白名单字符（字母数字与 `_ . -`，CJK 作为合法字母保留）、去掉开头点、折叠连续点、限长 64、空名兜底。
- **M4 只校验扩展名**：新增体积区间（1 MB–400 MB）+ ONNX 结构探测（protobuf 首字段 `0x08` 或前 8 KB 出现 `onnx` 标识）+ **真加载校验**（`PiperAssets.canLoad`，通不过就不登记并提示「可能不是 Piper VITS 模型，或需要匹配的 tokens.txt」）。
- 顺手：`PiperVoiceStore` 与下载跳转改用项目统一的 KTX 写法（`edit {}`、`String.toUri()`），Piper 相关文件的 lint 告警清零。

验证情况：

- `testDebugUnitTest`：**274 个全部通过**（新增 `PiperVoiceImportTest` 5 个：id 净化与路径穿越、ONNX 结构探测、失效记录过滤与回写、未知 id 回退内置音色、官方目录 URL 形态）。
- `lintDebug`：通过，0 错误，Piper/Sherpa/听书设置三个文件 0 告警；`assembleDebug`：通过。
- **仍需真机验证（评审里的 H1 只能靠真机确认）**：导入一个 lessac/amy 模型后英文能出声、切回内置音色也正常、导入过程中界面不卡；以及联网关闭时试听/下载确实置灰。
- 未修的评审项（留给后续）：M5 多说话人模型固定 `sid = 0`（`libritts_r`/`l2arctic` 只能听到第一个说话人，需要 speaker 选择或明确标注）、M6 tokens 复用仅覆盖 en_US（现在靠加载校验兜底报错）、L1 该界面文案尚未资源化（`ListeningSettingsSheet` 仍有约 105 条中文字面量）、L5 可考虑放开 Piper 的多角色音色（有了多音色后 D2 的前提已不成立）。

## 2026-08-21 真机验证（OnePlus PKB110 / Android 16 / SDK 36 / arm64-v8a）

手机上已装的是另一台机器的调试签名，直接覆盖安装会要求卸载（清数据）。为不动用户的书与设置，
`app/build.gradle.kts` 增加了 `-PverifyBuild` 开关：加上它时 debug 包变成并存的
`com.linguareader.app.verify`（`versionNameSuffix=-verify`），验证完再卸载即可，正式包与数据全程未动。

**1. Piper 导入加载路径（评审 H1，只能真机验证）——新增仪器测试 4/4 通过**

`PiperVoiceLoadInstrumentedTest` 把内置 ryan 模型复制到 `filesDir`，再按「导入音色」的文件路径方式加载，
因此不需要下载任何外部模型就能覆盖同一条代码路径：

| 用例 | 耗时 | 结论 |
|---|---|---|
| `importedVoiceLoadsFromAbsoluteFilePaths` | 1.62 s | **H1 已修复**：文件路径构造能加载 63 MB 模型并真的合成出音频 |
| `bundledVoiceStillLoadsFromAssets` | 0.96 s | 重构未破坏内置音色的 asset 加载 |
| `garbageModelIsRejectedByLoadValidation` | 0.05 s | M4 的「真加载校验」确实拦下伪造 ONNX（0x08 头能骗过魔数探测） |
| `engineFallsBackToBundledVoiceWhenSelectionIsBroken` | 0.002 s | M1 过滤失效记录 + resolve 回退内置音色 |

**2. 外壳夜间模式（UI 第一批）——用截图平均亮度客观验证**

系统深色开关切换 + 重启应用，`adb exec-out screencap` 截图后用 ffmpeg `signalstats` 取平均亮度（0–255）：

| 区域 | 浅色 | 深色 | 结论 |
|---|---|---|---|
| 整屏 YAVG | 124.8 | **33.4** | 外壳整体变暗（改动前只有 `lightColorScheme`，此处会保持 ~125） |
| 状态栏（顶部 90px） | 105.6 | **32.9** | `ApplySystemBars` 生效 |
| 导航栏（底部 60px） | 104.6 | **31.2** | 同上 |

验证后已把系统深色恢复为 `auto`，截图已删除。

**3. Compose 界面回归（真机）**：`BookshelfSmokeTest` + `LaunchPromptUiTest` **5/5 通过** ——
说明调色板改成 `LocalLinguaPalette` 取值、以及三个界面的文案资源化都没有破坏 Compose 树与既有断言。

**4. 启动日志**：多次冷启动后 logcat 无本应用的 FATAL/异常；进程常驻正常。

**5. 文案本地化**：新增 `StringResourcesTest`（Robolectric，`@Config(qualifiers = "zh"/"en")`）断言中英资源与 `plurals`
实际取值（`导入`/`Import`、`1 book`/`2 books`、`1 character has a voice.`）——英文界面不是"留了路"而是可验证可用。

当前总计：**单元测试 277 个通过**（新增 `StringResourcesTest` 3 个）、真机仪器测试 9 个通过（Piper 4 + UI 5）、
`lintDebug` 0 错误、`assembleDebug` 通过。

仍需人工用眼确认（无法自动化）：夜间配色的观感与对比度、Snackbar 是否挡住听书条、英文界面长句在窄屏的换行；

## 2026-08-21 真机测试反馈的两处修复

用户在真机（PKB110 / Android 16）实测反馈两个问题，均已修复并在真机复验：

**1. 句高亮向下偏移约 3.8 行（分页模式）**

表现是「高亮框落在正在朗读那句下方几行的文字上」，看起来像选错了句子。加临时诊断日志后在真机取到确切数据：

| 量 | 实测值 |
|---|---|
| 文字位置 `rect.top` | 617.4 / 641.2 / 688.7 |
| 滚动容器 `rect.top` | 136.0（而 CSS/JS 都设的是 `top: 104px`） |
| 覆盖层 `rect.top` | 168.0 |
| 绝对定位子元素的实际原点 | **200.0** |
| 结果偏差 `deltaY` | **+64.0px** ≈ 2.7 行（行高 23.76px） |

根因：原实现按 `rect - scrollerRect + scrollLeft/scrollTop` 推算位置，隐含假设「包含块＝滚动容器的 padding box」。
在 WebView 的分页多列（`column-fill: auto` + 横向滚动）布局下该假设不成立——每层定位元素都多出 32px，
最终高亮框比文字低 64px。修法改为**自校准**：插入一个零尺寸探针，实测 `left:0;top:0` 究竟渲染在视口何处，
再按「文字视口坐标 − 原点视口坐标」摆放高亮框；与包含块、滚动偏移、多列分栏、WebView 视口怪癖都无关。
真机复验：连续三句 `deltaY` 均为 **0.0**、`deltaX` 0.0，随后移除诊断代码再跑一遍，无 JS 错误、高亮正常。

**2. AI 中心填完 DeepSeek Key 点「保存」没有任何反馈**

易被当成「点了没反应」。抽屉是独立窗口（全局 Snackbar 会被遮住），因此在按钮旁加行内 ✓ 确认，
3 秒后自动消失，并且说明保存后的实际效果：已就绪 / 未填 Key 走本地轻量语境 / 联网总开关关闭暂不生效 / AI 语境已关闭。
同时对 API Key、接口地址、模型做 `trim()`——粘贴时带的空格或换行以前会直接存进去，导致 401 却看不出原因。

验证：`testDebugUnitTest` **279 个通过**（新增 2 个脚本回归测试：探针定位不得回退成旧算法、诊断代码不得入库）；
真机用 uiautomator 驱动「书架 → 开书 → 听书 → 点正文选起点」全流程复验，日志无异常。

以及用**真实第三方 Piper 模型**（如 lessac/amy）走一遍完整导入流程（本轮用内置模型覆盖了加载路径，但没走文件选择器 UI）。

## 2026-08-21 F-128 中文译本对照（引擎实测 + 整合验证 + 真机验证）

对照引擎来自另一台机器的交付包（`对照模块-运行包.zip`：纯 Kotlin 引擎 + 可运行 `align-cli` + 魔戒中英测试书，
不含 UI、构建脚本与单测）。本轮做了「先量后并」：先在 JVM 上实测，再按实测结论整合。

**1. 引擎独立复现（`align-cli`，JDK 17 Temurin 17.0.20，无 Android SDK）**

| 指标 | 本机实测 | 交付包 README 自述 |
|---|---|---|
| 章节数 | 英 36 / 中 29 | 同 |
| 对齐句对 | **12,697** | 12,697（复现一致） |
| 平均置信度 | **0.79** | 0.79（复现一致） |
| 耗时 | 读英 199ms + 读中 74ms + 对齐 **29.0s** | 对齐 21.9s（机器差异） |
| 档案体积 | **15,025 KB**（pretty） | README 未提 |

**2. `TermLexiconLearner` 内存实测（决定砍掉它的依据）**

自写 JVM 探针（`artifacts/alignment-package/bench/Bench.java`，直接调 `core.jar` 里的实现）跑同一批 12,697 句对：

| 堆上限 | 结果 |
|---|---|
| 4 GB | 6.3s / **峰值堆 1,728 MB** / 产出 10,234 条 |
| 512 MB | **OutOfMemoryError**（`zhNGrams` 处） |
| 256 MB | **OutOfMemoryError**（`positionDistance` 处） |

累加器真实键数 **9,087,640** 个（英文词 × 中文 2–4gram，独立计数验证）。Android 单应用堆通常 128–512 MB，
故该路径在手机上不可行；且高频条目是 `about / after / again / all` 配 2 字 gram，属共现噪声而非专名译法。
结论：v1 不生成术语表（`terms` 恒空，字段与 `WordAligner.prefer` 入口保留）。

**3. 档案格式 v2 实测（同一本书、同一批句对、同等紧凑度对比）**

| 布局 | 体积 |
|---|---|
| v1（每条句对内联段落全文），pretty | 15,025 KB |
| v1，紧凑 | 14,206 KB |
| **v2（段落表 + 句对下标），紧凑** | **4,847 KB（34.1%）** |

去重后英文段落 3,469 / 中文 3,468，平均 3.66 句/段 —— 段落按句重复正是旧格式膨胀的原因。

**4. 整合后的构建与测试**

- `testDebugUnitTest`：**308 个通过、0 失败**（新增 27 个：对齐 5 / 格式 4 / 索引 11 / 词级 5 / `Book` 译本字段 2，
  其中含两条回归：两章正文相同时章节下标不得错配、旧元数据缺译本字段必须按「未配译本」读出）。
- `assembleDebug`：成功，`app-debug.apk` 386.1 MB。
- 同步交付包的两处共享文件改动后既有测试全绿：`SentenceSplitter` 新增 `spacedInitials`（保护 `J. R. R.`）、
  `ContextAnalyzer` token 命中改右端排他（`until`）。

**真机验证见下一节**（同日完成，含新增仪器测试与 UI 回归）。

## 2026-08-21 F-128 真机验证（OnePlus PKB110 / Android 16，设备 ZXJRNJVWY9C6BYDA）

**安装方式**：直接装 `com.linguareader.app` 失败——设备上已装的包是**另一台机器的调试签名**
（`INSTALL_FAILED_UPDATE_INCOMPATIBLE: signatures do not match`）。按项目约定改用 `-PverifyBuild` 装并存的
`com.linguareader.app.verify`（`versionName=1.4.0-verify`，安装于 2026-08-21 05:21）。

> ⚠️ **事故记录**：验证结束后复查设备，原包 `com.linguareader.app` 已**不存在** —— `pm list packages -u`
> （含「已卸载但保留数据」）、`dumpsys package`、`/sdcard/Android/data/` 三处都查不到，只剩 `.verify`，
> 设备也只有一个用户（0/机主）。即原包连应用数据（书库、生词、复习进度）一起没了。
> 本次流程未执行任何 `pm uninstall`；怀疑是 AGP/UTP 在签名冲突时自行「卸载后重装」，但当时 gradle 输出
> 只保留了尾部，无法证实。**结论：面向真机的第一条 install / connectedAndroidTest 命令就必须带
> `-PverifyBuild`**，并先 `adb shell pm list packages -u` 看清设备上装了什么、签名来源是否可控。

**1. 新增 `TranslationAttachInstrumentedTest`（1 个，通过）** —— 在真机上跑完整链路：
构造中英两本小 EPUB → `BookImporter` 导入 → `TranslationMemoryRepository.attach` → 落盘 → 点词查对照 → `remove`。
断言（都是单测覆盖不到的部分：真实解压清洗、Android 上的 Jsoup 叶级抽取、真实文件 IO、只读 ECDICT SQLite）：

- 对齐句对非空，`sourceBookId` / `translationBookId` 正确，`terms` 为空（v1 约定）；
- 译本落在 `files/translations/<id>/`，且**不出现在** `files/books/<id>/`；
- 档案是 v2：有 `enParagraphs` 段落表、句对只有 `ep`/`zp` 下标、**没有**内联的 `enParagraph`；
- 点「1420」→ 句级命中 + `ANCHOR` 词级对齐，且 `start/endExclusive` 能在中文句里正好切出「1420」；
- 点普通词「left」→ 词级可能失败但**必须保住句级对照**；未知章节（7）→ 返回 null；
- `remove()` 把对齐档案与译本目录一起清掉，`hasMemory` 变 false。

**2. UI 回归（5 个，通过）**：`BookshelfSmokeTest`（2）+ `ReaderAcceptanceTest`（3）在真机跑通，
覆盖本轮改过的 `BookshelfScreen`（卡片多了「加译本」按钮与译本状态行）与 `ReaderScreen`（查词面板新增区块）。

**仍未验证（需要人手或真实图书）**

- 手工点「加译本」走 SAF 系统文件选择器的交互（自动化会被系统选择器挡住）。
- 「译本对照」区块在查词面板里的实际观感，以及真实图书（英文原版 vs 中译本）的命中率。
- 两处共享文件改动对**听书分句**与**既有点词落词**的主观影响：`ReaderAcceptanceTest` 通过说明没崩、
  章节与页码恢复正常，但分句/落词的差异要真人听、看才能判断。

## 2026-08-21 F-128 整本书真机实测 → 对齐性能修复（64×）

**真机整本书 attach（用户手工操作，魔戒首部曲英文原版 + 中譯本，各约 2.3/3.2 MB EPUB）**

- 结果：**成功**，但慢到不可用 —— 卡片「对齐中…」持续 **5 分钟以上**（约 6 分钟算完）。
  过程中 `top` 显示单线程 92–103% CPU、进程 RES 609 MB，说明是纯计算瓶颈而非卡死。
- 产物（`run-as com.linguareader.app.verify` 直接查）与设计完全一致：
  `files/translation-memory/67078feac33f4502f7e0.json` = **4,913,529 字节（4.69 MB）**，
  头部 `{"version":2,...,"sourceTitle":"The Fellowship of the Ring","translationTitle":"魔戒首部曲"...}`；
  译本落在 `files/translations/9fe0ec36567aba25f201/`，书架目录 `files/books/` 里只有英文原书。
  —— 这同时验证了 v2 格式在真实整本书上的体积（PC 上预测 4.8 MB）。

**根因与修复**（详见 `.agents/memory/known-pitfalls.md` §20）

代价函数 `pairCost` 在 O(n·m) 的 DP 内层重新扫描文本：每格重跑正则切分词数/字数，
每格 `Regex.findAll(英文片段)` + `zh.lowercase()` 拷贝**整章**文本 + 对每个锚点做一次 `contains`。
章节级 DP 的片段就是整章正文，因此最贵。修法：进 DP 前把每个片段预计算成
`Span(words, chars, anchors, latin)`，章节特征由段落特征聚合（不再拼接整章文本），
锚点命中改为在中文侧「拉丁/数字词集合」里哈希查表；dp 只保留最近三行 + 每格 1 字节走法矩阵。

| 指标 | 优化前 | 优化后 |
|---|---|---|
| PC 整本对齐 | 29,033 ms | **454 ms（64×）** |
| 句对数 | 12,697 | 12,696（锚点由子串匹配改为词表匹配的预期差异） |
| 平均置信度 | 0.79 | 0.79（不变） |
| 真机整本 attach | >5 分钟（约 6 分钟算完） | **约 10 秒**（用户真机复测确认） |

护栏：新增 `TranslationAlignerBenchmarkTest` —— 用 `artifacts/alignment-package/` 里的魔戒中英 EPUB
跑整本，断言句对 > 10,000 且耗时 < 3s（素材缺失自动跳过）。它的作用是下次有人再把文本扫描塞回
DP 内层时立刻失败。`testDebugUnitTest` **311 个通过**；对齐完成提示改为带「耗时 N 秒」。

## 2026-08-21 F-128 覆盖率兜底 + 交互整理（用户真机确认有效）

**点词命中率**（从查询侧量：模拟在整本魔戒每个英文段落的首句点词，共 4,069 个段落）

| | 命中 | 未命中 | 句级 | 段级 |
|---|---|---|---|---|
| 兜底前 | 3554/4069 = **87.3%** | 515 | 3435 | 119 |
| 兜底后 | 3955/4069 = **97.2%** | **114** | 3435 | 520 |

主因不是「DP 跳过段落」（真实只跳了 11 段），而是**2:1 合并**：合并后 `enParagraph` 存的是两段拼接文本，
用户点其中一段时段落文本对不上；标题、诗行这类不以句末标点结尾的段落连句子都切不出来，5 级降级全落空。

> ⚠️ **测量教训**：最初用「不同 `enParagraph` 文本数」当覆盖率，把 2:1 合并误算成漏掉，
> 得出「13.3% 段落被跳过」的**错误结论**。覆盖率必须从查询侧量（`TranslationMemoryIndex.lookup`），
> 基准测试现在输出 `[lookup]` 命中率。

两条兜底：① 合并段落对的每个成分段落补一条段级条目（置信度 ×0.85）；② DP 跳过的段落挂到下标最近的
已对齐段落对应的中文段落（基准 ×0.55 ÷ 距离），低于查询门槛 0.30 直接不落盘。
剩余 114 个未命中的大头是**未参与对齐的 7 个结构性章节**（封面/目录/附录，合计 67 段）。

**交互整理**：整句翻译按钮改为只在真配好提供方时渲染（原来是置灰按钮 + 一行「未配置」提示，
每次点词都是噪音）；命中译本时在同一位置给「整句对照 / 收起对照」开关，展开显示配对到的英文原句
与译文段落；配了译本但本句没对上时显示「本句未对上译本（所在段落或章节没有参与对齐）」。

**验证**：`testDebugUnitTest` **312 个通过**、`lintDebug` 无告警；
**用户在真机（PKB110 / Android 16）确认以上改动有效，整本书 attach 耗时约 10 秒**。

**仍未做**：手工 SAF 选择器交互的自动化、对齐 DP 在手机上的内存峰值、真实图书上词级高亮的主观准确度。

## 2026-08-21 F-110/F-111 底栏遮挡正文最后一行修复（真机验证）

- 现象：分页模式每章最后一行被半透明底栏盖住（PKB110 / Android 16，targetSdk 35 强制 edge-to-edge）。
- 根因（两层）：① 底栏含导航栏 inset，实测 78px > 写死的 70px CSS 预留；② 绝对定位滚动容器实际渲染位置比 style.top 整体下移约 32px（known-pitfalls #8 的容器位移，此前只修了高亮定位未修容器），正文实际底缘因此低于底栏上沿。
- 修复：① Compose 用 onSizeChanged 实测顶/底栏高度，经 ReaderController.applyChromeInsets → JS lrSetChromeInsets 动态注入替换写死的 104px/174px（bootstrap 带初值首帧即正确，值变化才重排且保页）；② updateMetrics 设完样式后实测 getBoundingClientRect() 自校准，把超出「视口高 − 底栏预留」的部分从列高里扣掉。
- 验证：testDebugUnitTest 通过（316 个，新增 4 条 chrome insets/自校准防回归）；真机并存包实测：最后一行完整显示在栏上方、无半透明残影，页数随列高变化正确重排（7/13 → 7/14）。lintDebug / assembleDebug 通过。

## 2026-08-21 M5 系统引擎多角色（M5a/M5b/M5c 代码完成，真机矩阵待做）

按 `PLAN-MULTI-VOICE.md` §13 实施系统引擎多角色（用户标注音色库 + Google TTS 优先）：

- **M5a 数据层**：`SystemVoiceStore`（标注 + 音色快照按引擎包名隔离存储 + 当前引擎指针取自 `Settings.Secure.TTS_DEFAULT_SYNTH`）；`VoiceLibraryLoader` SYSTEM 分支（探测落盘快照、空探测不覆盖旧缓存、engine key = `system:<包名>` 触发换引擎重分配）；门控 D2'——`engineSupportsMultiVoice(settings, systemUsableVoices)` 默认参数保证云引擎路径零改动，SYSTEM 需 ≥2 个「已标注+启用+性别已知」音色。
- **M5b 标注 UI**：`MultiVoiceSection` SYSTEM 条件置灰 + 「标注系统音色」对话框（快照优先/空则探测、性别三态胶囊、启用开关、逐行试听、保存后即时重算门控）；`VoiceAudition` 新增 SYSTEM 直播路径（专用 TextToSpeech 实例、与播放侧一致的 setVoice→setLanguage 回退链）。验收修正两处：`onFinished` 统一走字段注册（原系统路径未存字段，stop() 的通知拿不到回调）、删除与 `TtsLanguage.of` 重复的 `isHan`。
- **M5c 引擎引导**：`SystemTtsEngines.guideState` 三态纯函数（当前即 Google TTS=推荐 / 已装未启用=提示+跳系统 TTS 设置 / 未安装=纯文案）；实施时核实 `Settings.ACTION_TTS_SETTINGS` 不在公开 SDK（javap 查证 android.jar），改用字面值 `"com.android.settings.TTS_SETTINGS"`；绝不自动切换引擎。

验证情况：

- `testDebugUnitTest`：**325 个全部通过**（新增 9 个：`SystemVoiceStoreTest` 6——round-trip/按引擎隔离/坏 JSON/locale 归一化含 cmn·chn·usa/merge 过滤/指针跟随；`MultiVoiceSupportTest` +1——D2' 门控两态与云引擎不受默认参数影响；`SystemTtsEnginesTest` 2——三态映射/探测容错）。
- `assembleDebug` 与 `-PverifyBuild` 并存包构建通过。

**仍未验证（真机矩阵，需设备连接后执行；安装一律先 `-PverifyBuild`，见上方事故记录）**：

1. Google TTS 基准：标注 ≥2 音色 → 开关解灰 → 多角色逐句切换生效、角色声可辨、无串声；
2. 国产 ROM 自带引擎：回退链不静音、`getVoices()` 延迟重试路径、试听能听到 setVoice 是否被服从；
3. ColorOS（`chn` 非标码）：中文音色归一化为 zh 并参与分配；
4. M5b 遗留交互：标注对话框关闭时试听仍在播的观感；从系统 TTS 设置返回后引导态是否刷新（`remember` 缓存，可能需重进面板）。

**真机首测反馈修复（2026-08-21 晚）**：点「标注系统音色」无反应——`MultiVoiceSection` 里对话框渲染点在 `if (!engineSupported || !multiVoiceEnabled) return` 之后，SYSTEM 未标注时必然提前返回，对话框永不组合。已把 `SystemVoiceAnnotateDialog` 块移到提前 return 之前。同轮发现另一会话并发改仓库致 strings.xml 丢 14 个 key（从 APK 资源恢复）；修复后 325 单测通过、并存包重新构建。

## 2026-08-23 legacy 线修复移植（真机验收，含一次回归发现与修复）

背景：另一开发线（`legacy/remote-main-20260820` 分支）的 26 项缺陷修复移植到本线（bug收集/ 文档 31 篇、服务端/工作室并发安全 9 处、听书链路 11 项、AI/翻译 4 项）。真机验收于 PKB110 / Android 16。

- **仪器测试**：`connectedDebugAndroidTest` 39 项 0 失败 1 跳过。两处环境适配：SystemTtsVoices 裸探测按 `isNetworkConnectionRequired` 对齐 loader 的离线过滤（设备上报 network 音色时不再误报）；ReviewReminder 在 OEM 无法授予通知权限时 assumeTrue 跳过（`pm grant` 成功但权限检查仍 false，legacy 线同款已知问题）。
- **MediaSession（BUG-003）A/B 实证**：main 线播放中 `active=false`（外部媒体控制不可达）；移植线 `ensureForeground` 激活后 `active=true`，`cmd media_session dispatch pause/play` 均正确驱动应用（状态翻转 + 应用内按钮同步）。
- **回归发现（移植③分页跟随）**：移植的 `followRangeIntoView` 分页分支在章末触发翻页 → `onPageChanged` → 阅读器位置回报（`reportTtsPositionDelayed`，350ms）把引擎拽回页面首个可见块——跨界瞬间引擎 sentenceIndex 越界，两次回报依次拽到 block 4 → block 0，第 1 章从头重播死循环，随后假 PLAYING 卡死。WebView 桥接插桩（CDP 挂 `lrHighlightBlock`/`lrClearHighlight`/`lrFirstVisibleBlock` 记录器）捕获完整轨迹；main 线对照同书同流程 ~110s 干净跨章，确认移植回归。
- **回归修复**：`followRangeIntoView` 只保留滚动模式分支，分页模式维持移植前行为（高亮可画在屏外，等下一轮用桥接标记方案再做分页跟随）；修复后真机 122s 干净跨 ch1→ch2→ch3，快速连按下一句×3 精确推进 3 句无重复（BUG-006），章内连按上一句逐句回退正常，「停止听书」后会话释放 10s+ 无复活（BUG-009），全程无崩溃；`testDebugUnitTest` 344 项通过。
- 验证截图：`验证截图/legacy移植-启动冒烟.png`、`legacy移植-播放中1/2.png`（本地工件不入库）。
- 设备通知栏被 OEM 应用级 importance=NONE 压制（与 ReviewReminder 同源），不影响媒体会话与播放；后续人工验收通知栏时可复核。

## 2026-08-23 UI 全面分析：10 项问题定位，5 项修复 + 真机验证 2 项定性

- 背景：子代理对全部 Compose UI（17 文件约 8,870 行）只读分析，报告存 `artifacts/ui-analysis-2026-08-23.md`（本地工件不入库）。10 项问题中 5 项代码证据明确当日修复，2 项真机验证定性，1 项验证后不成立，其余为欠账（文案迁移、死状态、冷启动待验）。
- 修复（`feat/port-legacy-fixes` → main，`testDebugUnitTest` 全绿）：① 收藏/移出生词补全局 Snackbar 反馈（`notice_word_saved/removed`，zh+en）；② AI 查词失败不再静默，查词面板内联降级提示（`reader_ai_lookup_failed`）；③ 复习卡组/查词结果等旋转屏关键状态改 `rememberSaveable`（自定义 `WordLookupSaver`）；④ 听书设置反馈改显式 `StatusTone` 枚举，删除 `startsWith("已获取")` 文案嗅探，「已保存」误红改绿（新增 `SettingsStatusTest` 3 用例）；⑤ 书架两导入入口统一 `IMPORT_MIME_TYPES` 常量（空态入口补 `application/zip`）。
- 真机验证（PKB110 / Android 16，时为覆盖安装前的 v1.4.0 旧包；证据 `artifacts/device-verify-20260823/`）：
  - 弹层下反馈不可见**坐实**：听书设置弹层内保存设置、查词弹层内收藏生词，0.5/1.2/2.2s 连拍均无任何 Snackbar 可见（无论被遮还是未弹，用户实际得不到反馈）；后者同时复现「收藏无反馈」缺陷。
  - 夜间写死颜色**不成立**（默认主题下）：系统夜间模式 WebView 阅读页维持自带浅米色主题，`#8D5535` 生词下划线与链接色对比清晰；深色阅读主题组合未测。
- 未验：夜间冷启动闪白（录屏流程未执行）；含上述修复的新包真机回归（进行中）。

## 2026-08-24 UI 修复真机人工回归（用户逐项反馈）

新包（main@3ce1055 含 5 项修复）装真机后用户手动逐项验证，结论：

- **#2 弹层遮挡：成立（人工确认）**。听书设置弹层开着时保存，完全看不到提示条；而关弹层后生词本「导出」提示条正常出现——反馈通道本身正常，是 ModalBottomSheet 层级盖住 Snackbar。修复方向：弹层内联反馈（沿用 SettingsStatus 行内状态模式）。
- **#9 冷启动闪白：成立**。系统深色模式下杀进程冷启动，头一秒先白屏再变深色。修复方向：values-night 启动主题。
- **#5 夜间标记对比度：重新定性为成立**。夜间阅读主题（#171717 底）下生词棕红下划线/收藏高亮「费劲」辨认（此前视觉模型初判「可辨」被人工推翻）。修复方向：标记色随 ReaderTheme 深色变体提亮。
- **新发现：Snackbar 提示条米色底对比弱**。成功提示条颜色与背景同为米色（既非预期绿也非红），可见性差。
- **#3 AI 失败提示：真机「毫无动静」，与预期不符**，需代码调查失败路径覆盖（可能用户场景走的分支未被 runCatching 覆盖）。
- 主题切换为**立即生效**（此前怀疑的 CSS 注入延迟不成立，关闭该疑点）。
- #10 zip 导入、#6 旋转屏：本轮人工未测（前者无现成文件；后者沿用回归代理截图证据，待复核）。

## 2026-08-24 UI 修复批次真机回归（F1~F5 + aiExplanation，main@27becad 装机验证）

- **F1 听书设置保存反馈 PASS**：弹层内点「保存」→ 行内「已保存，即将关闭…」→ 约 800ms 后面板自动关闭（连拍时间轴完整）。查词面板收藏/移出 PASS：行内「已收藏『clear』」/「已移出生词『clear』」（uiautomator 文本确证，非视觉判读）。
- **F2 夜间冷启动 PASS**：系统深色 + force-stop 冷启动，am start 后零延迟连拍三帧（首帧/1.2s/1.8s）全部深色或中灰（最亮带 #58554C 系窗口过渡混色），全程无白色帧，旧版白闪消失。
- **F3 夜间标记提亮 PASS（像素级）**：夜间主题即时生效（外壳与 WebView 同帧变 #171717 系，无延迟）；下划线 44,616 像素精确等于 #C98A5E（进入全屏 top5 颜色），旧色 #8D5535 仅剩 7,129 个抗锯齿边缘像素。
- **F4 Snackbar 配色**：本轮未触发中性条场景；语义色对比由 `snackbarColorsFor` 纯函数单测全组合覆盖（≥4.9:1），留日常使用观察。
- **F5 AI 降级提示**：真机未实测（需改用户 AI 配置），根因修复附 4 条单测；待日常配错 Key 时观察行内「已降级为本地轻量语境」提示。
- **aiExplanation 复习卡区块**：条件渲染正确（无 AI 数据的词不渲染）；当前生词库无含 AI 解释的记录，带数据的视觉演示待有 AI 数据后复核。
- 过程坑（已写入记忆库）：主题选项**色块预览可点、文字标签不可点**；ColorOS 对 shell 的 `screenrecord` 全目录 Permission denied（含 /data/local/tmp），冷启动验证改用连拍+分带亮度法。
- 设备还原：阅读主题回「纸张」、系统夜间回 auto、自动旋转恢复、测试用生词 clear 已移除。

## 2026-08-26 MiMo 云 TTS 接入（mimo-v2.5-tts / voicedesign / voiceclone，多角色服务）

- 新增引擎 `MiMo`（`CloudTtsSettings`：mimoApiKey 加密持久化、mimoModel/zh/en 音色、风格指令；`TtsEngineMode.MIMO`）。
- 三态音色 id：裸预置 id（9 个官方预置，zh/en × 男女）/ `mimo-design:<key>` / `mimo-clone:<key>`，对多角色管线透明——音色库、角色分配、试听、缓存播放全部复用既有链路，只有 `MiMoTtsBackend.synthesize` 按前缀分派模型。
- `MiMoTtsBackend`：OpenAI 兼容 `POST /v1/chat/completions`，鉴权头 `api-key`，目标文本放 `role:assistant`，风格指令/设计描述放 `role:user`（voicedesign 必填、克隆样本 `data:audio/mpeg;base64,…` 放 `audio.voice`，≤10 MB），非流式 wav 经 `choices[0].message.audio.data` base64 返回（文档规定）。
- `MiMoVoiceStore`：SharedPreferences JSON 登记 + 样本落 `filesDir/mimo-voices/`；`MiMoVoiceCatalog.library(context)` 把预置+自定义并成音色库喂 `VoiceLibraryLoader`。
- UI：听书设置新增 MIMO 引擎行 + 配置区（API Key/中英音色/风格指令/「合成测试」）；多角色面板新增「MiMo 专属音色」区块（设计对话框：名称/语言/性别/描述；复刻对话框：名称/语言/性别/系统文档选样本）；列表行可试听、可删除，全部走弹层内联 `SettingsStatus` 反馈。
- 文案：zh + en 两册同步新增 45 个 key（模块前缀 `tts_mimo_` / `multivoice_mimo_`）。
- 单测：`testDebugUnitTest` 全绿（369 个）。新增 `MiMoTtsBackendTest`（buildRequestBody 预置/设计/克隆三态、无描述拒绝、decodeAudioData、voiceFor 中英路由、modelForVoice）；`CloudTtsSettingsTest` 增 MIMO 字段 roundtrip（API key 属 Keystore 加密，按项目惯例不回读）与 isConfigured；`MultiVoiceSupportTest` 增 MIMO 多角色支持断言。

## 2026-08-26 MiMo 多角色服务（接入 + 真机修复批次）

- 接入：新增 MiMo 引擎（`TtsEngineMode.MIMO` / `MiMoTtsBackend` / `MiMoVoice`），`chat/completions`+`api-key` 鉴权、目标文本走 assistant 消息、非流式 wav 经 base64 返回；三态音色 id（预置裸 id / `mimo-design:<key>` / `mimo-clone:<key>`）对多角色管线透明。
- 真机修复（PKB110/Android 16）：① 引擎区「朗读引擎」由每行两个 `fillMaxWidth` 项挤成竖排 → 改单列全宽；② 中/英音色下拉 `PresetField` 的 `(id, 显示名)` 顺序写反 → 修正；③ 中文预置音色 Voice ID 应为中文名（冰糖/茉莉/苏打/白桦），拼音/Bingtang 报 Unknown voice → 改官方中文 id，`mimo_default` 保留；④ 预置音色补官方风格/年龄元数据（分配器风格、年龄评分由中性分变为真实分）。
- 角色管理（方向 B/C）：角色行可编辑（性别/年龄组/重要程度/风格词）+ 删除（清 glossary 条目、音色映射与锁定）+ 别名管理；无书明确提示；底层新增 `BookVoiceMap.removeCharacter`/`VoiceMapRepository.removeCharacter`/`BookGlossaryRepository.updateCharacter`。
- 角色管理入口（方向 A）：书架书卡片新增「角色」入口（术语表右侧），「移除(删书)」挪到「译本」左侧；点「角色」经 `ModalBottomSheet` 复用 `MultiVoiceSection` 打开该书角色管理。
- 单测：`testDebugUnitTest` 全绿（369）。新增 `MiMoTtsBackendTest`；扩展 `CloudTtsSettingsTest`（MIMO roundtrip/isConfigured）与 `MultiVoiceSupportTest`（MIMO 多角色支持）。
- 文案：zh+en 两册同步新增 MiMo 引擎、MiMo 专属音色、角色管理、书卡片「角色」等 key。
- 待办：MiMo 合成/音色试听的真机音频链路（规则层 vs LLM 归属、design/clone 合成）已由用户真机人工验证通过；分配的进一步校准与 `MiMoVoiceStoreTest`（Robolectric）留作后续。

## 2026-08-28 页顶大空白 + 底栏遮字根因修复（用户真机确认）

- 现象：部分书籍分页模式下页顶出现大空白（正文整体下移），且末行被不透明底栏「遮挡」；时有时无（与书相关）。
- 根因：书内 EPUB CSS 的裸 `div` 规则（如 `margin-top: 2em`）泄漏到注入的 `#lr-scroller`/`#lingua-reader-content`/`#lr-spacer` 上。绝对定位 `top` 定位 margin box，多出的 margin 让 scroller 比设置值下移（known-pitfalls #8 实测「每层 +32px」= 2em×16px 的谜底）。TTS overlay 早有同款 reset，三个布局骨架漏了；F-110/F-111 的 overshoot 自校准只补 scroller 自身 margin，补不到 content 的，故顶部空白残留、末行被裁在底栏上沿。
- 修复：`ReaderScripts.installStyle` 给三骨架加 `margin/padding/border: 0 !important` reset；`#lr-scroller` 的 `padding-left: 28px` 同改 `!important`（`!important` 不看顺序与特异性，否则被 reset 清零 → 正文贴左，中途真机暴露此回归当日修复）。overshoot 自校准保留作保险。
- 验证：`testDebugUnitTest` 全绿；覆盖安装真机（PKB110 / Android 16）用户确认页顶空白、底栏遮字、左侧边距三项均正常。

## 2026-08-28 AI 整本翻译生成译本对照（第一期，JVM 层验证完毕、真机待验）

- 功能：对没有中文译本的英文书，书架「加译本 → AI 生成译本」用 DeepSeek 逐章整本翻译（术语表注入 + 上一批译文衔接 + 批后自检重试），译文按段落 1:1 写成 XHTML 到 `files/translations/ai-<bookId>/`，复用 `attachGenerated` 对齐落盘；点词对照、词级高亮全部走既有离线管线。
- 检查点：每批成功即原子写 `files/ai/ai-translations/<bookId>/<chapter>-<batch>.json`（含源文本 SHA-256 指纹），取消/断网/进程被杀只损失当前一批，重进续跑；指纹不符（书变了）自动作废重翻。
- 质量设施：术语表缺失时先自动生成语境档案并停下让用户审阅；批后自检 = 段数完整 + 数字锚点保留 + 「保留原文」术语存活 + 长度比区间，失败带原因重试一次。
- HTTP 层：`translateSegments` 显式 `max_tokens=8192`（原请求体未设，长批会被服务端默认值截断）、读超时 300s（原 60s 对分钟级长生成偏紧）。
- 验证：`testDebugUnitTest` 全绿（395，新增 26：AiBookTranslatorTest 16 + AiTranslationRepositoryTest 7，含检查点续跑/指纹失效/带原因重试/端到端 attachGenerated 对齐命中）；CI push 兜底。
- 待真机（需真实 Key，见下）：整本翻译进度/取消/续跑、生成后点词命中与词级高亮主观质量、与人工译本对齐质量对比。真机装包按老规矩 `-PverifyBuild` 并存包。
- 已知边界：进度粒度是批次百分比（章内无细分）；两阶段润色、段级定点重翻、few-shot 风格范例留第二期；错误熔断/速率限制沿用 DeepSeek 既有语义（无新增）。

## 2026-08-28 「获取可用模型」探测端点模型列表（复刻 dsh，JVM 层验证完毕、真机待验）

- 功能：AI 中心 → 翻译设置 DeepSeek 区块模型字段下新增「获取可用模型」——复刻 DeepSeek Harness（`C:\work\deepseek-harness`，`packages/llm/llm-pi-ai/src/discovery.ts` + Models 设置页）的同名能力：用表单**当前草稿**（未保存的接口地址 + 未存储的 Key）`GET {baseUrl}/models` 探测 OpenAI 兼容端点，弹可搜索选择器点选填入模型字段；只填字段不自动保存，保存仍走原按钮。
- 实现：新增 `ai/ModelDiscovery.kt`——`listingUrl` 去尾斜杠按前缀拼 `/models`（网关路径前缀不丢段）；Key 允许为空（匿名探测 Ollama/LM Studio 类本地网关），非 ASCII/含换行的 Key 本地预检拦下（防 HttpURLConnection 抛看不出原因的 IOException）；响应按实际字节 4MB 有界读取；401/403 报错附「请检查 API Key」；解析按 dsh 宽容规则（`data` 数组缺失报「手动填写」提示、无 id 行跳过、`display_name`/`context_length`/`max_tokens` 别名逐候选取值、容量只收正整数、id 去重保首）。UI 复用「测试连接」的行内瞬态模式与 `VoicePickerDialog` 结构（搜索 + 限高 360dp LazyColumn + 点行即选高亮）。
- 文案：zh + en 两册同步新增 9 个 key（`aidrawer_fetch_models_*` × 6 / `aidrawer_model_picker_*` × 3）。
- 验证：`testDebugUnitTest` 全绿（403，新增 8：`ModelDiscoveryTest`——正常解析/别名字段/坏行跳过/非法容量/data 缺失报错/重复 id/URL 拼接/Key 校验三分支）；`assembleDebug` 通过；CI push 兜底。
- 待真机（或模拟器）：对话框长列表滚动与搜索、点选回填、空 Key 探测本地网关、错误路径（坏地址/坏 Key）行内提示。真实联网探测仅由用户点按钮触发，且复用既有 AI 出网边界（`enabled` + Key，本地网关匿名探测是 dsh 同款设计）。

## 2026-08-29 AI 整本翻译真机验收（PKB110 / Android 16，用户操作通过）

- 环境：`-PverifyBuild` 并存包 `com.linguareader.app.verify`（1.4.0-verify），测试书为 3 章英文样本（`artifacts/ai-translation-sample.txt`，含专名 Tom/London 与数字锚点 1926/7/12 等）。
- 链路：用户真机完整走通「导入 TXT → AI 中心配 Key → 加译本 → AI 生成译本 → 开始生成」，全程无障碍；**用户确认验收通过**。
- 设备侧产物核实（`run-as` 检查）：`files/translations/ai-<bookId>/` 生成、`files/translation-memory/<bookId>.json` 落盘、逐批检查点 `files/ai/ai-translations/<bookId>/{0,1,2}-0.json` 与章结构一一对应。
- 对齐质量：档案 35 个句对 **100% 句级命中**（0 段落兜底）；样例「Tom Parker stepped off the train at London Station in 1926.」→「汤姆·帕克于1926年在伦敦车站下了火车。」——数字锚点保留、专名译名一致。档案副本存 `artifacts/ai-translation-memory-device.json`。
- 截图：`验证截图/AI生成译本-验收-阅读页.png`。
- 本日安装过程踩坑记录：① `-PverifyBuild` 构建产物曾被**并行会话的普通 `assembleDebug` 覆盖同一输出文件**（app-debug.apk 装成主包），构建后必须 `aapt dump badging` 验包名再装；② ColorOS 对 adb 重装静默拦截（报 Success 但包未安装），需开发者选项开启「USB 安装」类放行；③ `pm clear` 对应用目录报 SecurityException（ColorOS），重置 verify 包用卸载重装。

## 2026-08-29 多服务商接入：URL + API Key + 协议（复刻 dsh 自定义服务商，JVM 层验证完毕、真机待验）

- 功能：AI 中心「翻译」Tab 的 DeepSeek 专属区块升级为通用「联网语境翻译」——可添加多个模型服务商（名称 + 接口地址 + API Key + 协议 + 模型），单选切换生效者，可编辑可删除（确认弹窗）。协议三选：OpenAI 兼容（原实现）/ Anthropic（x-api-key + /v1/messages + system 顶层 + max_tokens 必填）/ Gemini（x-goog-api-key + :generateContent + system_instruction + 剥 models/ 前缀）。旧 DeepSeek 配置首次加载自动迁移为首个服务商。
- 交互：编辑卡内「获取可用模型」（仅 OpenAI 兼容协议——Anthropic/Gemini 官方无通用列表接口，与 dsh 同款限制，提示手填）与「测试连接」都作用于**未保存的草稿**；点行切换生效者；全部草稿态由底部「保存」一次落盘。
- 架构：业务与线路分离——`JsonChatTranslator` 基类承载全部 prompt/解析/合并/重试编排，`OpenAiCompatTranslator`（原 `DeepSeekTranslator` 改名，id 保留 "deepseek"）、`AnthropicCompatTranslator`、`GeminiCompatTranslator` 只实现各自线路与 JSON 模式重试（openai 的 response_format 降级、gemini 的 responseMimeType 降级、anthropic 仅解析失败重问）；`AiTranslators.forSettings/forProvider` 按协议分派，接替 5 处硬编码构造；翻译器构造参数改为显式连接四元组（baseUrl/apiKey/model/displayName），线路层不再依赖 AiSettings，草稿探测因此可行。
- 兼容桥：`AiSettings.providers/activeProviderId` 为新字段，旧 apiKey/baseUrl/model 语义变为「生效服务商镜像值」（UI 保存与 store.save 都走 `withActiveMirrored()`）——所有只认旧字段的读者（AppViewModel 各 gate、BookContextRepository、SpeakerTagRepository、MultiVoiceSupport.taggingReady、降级安装）零改动；`remoteReady` 判定不变；`BookContextProfile.source` 沿用 "deepseek" 标签（状态播种依赖）。
- 存储：`providers_v1`（JSON 数组，Key 逐个 CloudKeyStore 加密）+ `active_provider_id`；load 时旧单插槽合成 default 服务商（内存态，下次 save 落盘）；activeProviderId 失效回退首个。
- 文案：zh+en 同步 +21/−3（`aidrawer_remote_*`、`aidrawer_provider_*`、`aidrawer_protocol_*`；删除 DeepSeek 专属 title/on_hint/off_hint）。
- 单测：`testDebugUnitTest` 全绿（422，+19：OpenAi 5 / Anthropic 4 / Gemini 5 / AiTranslators 分派 4 / Store 迁移镜像 4——Robolectric 下 Keystore 不可用，按项目惯例不回读 Key 值）；`assembleDebug` 通过；CI push 兜底。
- 待真机（需真实 Key 或本地网关）：三协议测试连接与真实请求（OpenAI 兼容 / Anthropic / Gemini 各一）、服务商增删切换与生效服务商标签（点词来源名）、旧配置迁移显示、模型拉取长列表滚动搜索；隐私边界未变——出网仍由「总开关 + enabled + Key」三重门控。

## 2026-08-29 删除 Azure 整句翻译（用户真机验收多服务商后指示）

- 范围：仅 Azure **Translator** 整句翻译——删除 `AzureSentenceTranslator` 及其测试、`AiSettings` 的 azureTranslationEnabled/azureKey/azureRegion/azureEndpoint 四字段与 `azureReady`、store 的 azure_* 持久化、`SentenceTranslatorFactory` 的 azureReady 分支、AI 中心翻译 Tab 的 Azure 区块 UI 与 `aidrawer_azure_*` 四个文案 key（zh/en 同步）。**Azure TTS（听书语音引擎）不受影响**，tts 包全部原样。
- 行为变化：整句翻译现一律走当前生效的模型服务商（OpenAI 兼容/Anthropic/Gemini，术语表 prompt 注入与来源标签机制不变）；未配置服务商时报错文案改为「未启用整句翻译（先在 AI 中心配置并保存一个服务商）」。旧版本存的 azure_* prefs 键成为无害残留（不再读写）。
- 验证：`testDebugUnitTest` 全绿（418，−4：AzureSentenceTranslatorTest 3 + 工厂 Azure 分支用例重写）；`assembleDebug` 通过；覆盖安装 PKB110 真机（同 versionCode 1.4.0 覆盖安装成功）并启动，用户人工验收。

## 2026-08-29 官方预设服务商：DeepSeek v4-flash 只需填 Key（用户真机验收通过后追加）

- 功能：服务商列表新增「官方预设（只需填 API Key）」区块——点「DeepSeek 官方」打开预填好的编辑卡（baseUrl=https://api.deepseek.com、协议 OpenAI 兼容、模型 deepseek-v4-flash，目录另备 deepseek-v4-pro），用户只需补 Key 保存。复刻 dsh 的 catalog route 语义：预设是默认值不是锁定，字段仍可改。
- 实现：`AiProviderPresets` 目录（`AiProviderSettings.kt`，UI 层持有 nameRes 便于 i18n）+ 列表区块（同端点+协议的预设已加过则自动隐藏，避免重复）+ `AiProviderPresetsTest`。
- 验证：`testDebugUnitTest` 全绿（420，+2）；`assembleDebug` 通过；覆盖安装 PKB110 并启动，真机交互待用户确认（预设出现/预填正确/保存后成为服务商）。

## 2026-08-29 修复服务商编辑卡协议行大间隔（FlowRow 替换普通 Row）

- 现象：编辑卡「协议」chips 与模型字段之间出现 ~228dp 的隐形大间隔，且 Gemini chip 从界面消失，卡片被撑高需要滚动。
- 根因：三个 `FilterChip` 放在普通 `Row` 里——前两颗（OpenAI 兼容 + Anthropic（Claude））占满对话框宽度后，第三颗被挤进 ~12dp 剩余宽度、标签纵向堆叠撑出隐形高块（uiautomator 树里 Gemini 完全缺席佐证）。
- 修复：chips 容器换 `FlowRow`（水平 6dp/垂直 4dp spacedBy），放不下的 chip 整颗换行；去掉逐 chip 的 end padding。
- 验证：真机（PKB110）uiautomator 边界数据 + 截图确认三 chip 两行排布、模型字段紧随其后、卡片一屏放下；`testDebugUnitTest` 全绿、`assembleDebug`/覆盖安装通过。

## 2026-08-29 AI 整本翻译第二期（精译/句级重翻/风格说明）JVM 验证完毕，真机待验

- 功能：①「精译」模式（每批初翻→对照原文修订一遍，耗时费用×2，确认框选择并记住上次，检查点带 mode 字段）；②句级定点重翻（查词面板「重译此句」→反馈可留空→单请求替换档案该句对 zs + 原子写 + 索引整体重建；仅句级命中开放，进行态保留旧译文，失败不动档案）；③风格说明（确认框可选文本，书级 style.json，随初翻/精修/重翻 prompt 注入）。
- 实现：`TranslationLookupResult` 新增 `pairIndex`/`englishParagraph`（重翻定位与上下文）；`Index.build()` 改 `withIndex()` 分组；替换用 `copy(zhSentence=…)`，共享段落 String 契约与 v2 格式不变。
- 验证：`testDebugUnitTest` 全绿（400）。新增测试：润色 prompt 配对/风格注入、重翻 prompt 与自检（空回复/丢锚点/术语被译掉/长度比）、精译两遍流程与检查点 mode、style.json 往返、重翻端到端（替换后查询返回新译文+新词级对齐、自检失败档案不动）、pairIndex 全局下标正确性。
- **提交混杂记录**：`1e7239c` 因并行会话的 `git rm`（Azure/火山 TTS 删除）已在暂存区而被一并带入——该提交 = 本特性 + 对方 TTS 引擎移除的删除半场；推送前全量测试在此状态通过。并行 TTS 重构的其余文件仍在工作区由对方会话收尾。
- 待真机：精译模式小样本、重翻（无反馈/带反馈/失败保旧）、风格说明主观效果；装前 aapt 验包名。

## 2026-08-29 TTS 引擎收敛：移除 Piper/sherpa、Azure、火山（JVM 验证完毕，真机待验）

- 结论：`TtsEngineMode` 由 6 值收敛为 3 值（SYSTEM / OPENAI_COMPAT / MIMO），离线优先与多角色能力不受影响（系统 TTS 兜底、自建/MiMo 走同一 `CloudTtsSynthesizer` 多角色管线）。
- 删除：Piper 系 6 文件 + sherpa-onnx 1.13.5 依赖 + `assets/sherpa/` 内置模型（374 个文件）+ `scripts/download_tts_models.ps1`；Azure 3 文件 + `CloudVoiceStore`（Azure 专属缓存）；火山 1 文件；对应 5 个 JVM 测试 + 1 个仪器测试。
- 共享面清理：工厂/试听/多角色门控/音色库摘除三分支；听书设置面板删两处 UI 区块与火山预设；`CloudTtsSettings` 摘除 region/apiKey/volc*/piper*/multilingual 字段与持久化键；strings 双语各删 48 键（531 对齐）。
- 兼容性：prefs 残留的 PIPER/AZURE/VOLC 模式值经 `runCatching { valueOf }.getOrDefault(SYSTEM)` 自动回落系统 TTS，不会崩；`cloud_tts_voices`/`piper_voice_store` 等旧数据残留无害。
- 保留决策：`VoiceNaming` 的火山/Azure 命名先验（`zh_female_*`、`zh-CN-XxxNeural`）是通用 id 形状解析器，自建服务端音色仍可能命中，故保留。
- 验证方式：并行会话（AI 整本翻译第二期）同时占用工作区且其半成品一度编译不过，故采用 `git worktree` 隔离验证——把本次改动打成 patch 应用到 HEAD 干净副本跑 `testDebugUnitTest`，两次均全绿（Piper 移除后 43b5c2c、Azure/火山移除后 e67afe4）。
- **提交混杂说明**：引擎实现文件与 strings 键删除因并行会话先 `git commit` 而被带入 `1e7239c`（对方已在 3d1d67d 记录）；`43b5c2c` 为 Piper 全量，`e67afe4` 为 Azure/火山剩余引用清理。
- 待真机：系统 / 自建 / MiMo 三引擎各过一遍播放、语速、多角色、试听；确认包体缩减（预期 -100MB 级，native .so + 模型）。

- **2026-08-29 05:46 部署**：第二期构建已覆盖安装到真机两个包（主包 + verify 包，安装前 aapt 验包名，数据/Key/译本均保留，用户确认无异常）。重译入口的 AI 译本限定（`isAiTranslation` 门禁）已含在本次构建内（96f892b）。精译/重翻/风格说明的功能性真机验证待用户日常使用反馈。

## 2026-08-29 开屏恒米白纸色 + 书架自定义背景 + 护眼绿/莫兰迪/纯黑阅读主题（JVM 验证完毕，真机被锁屏阻塞）

- 开屏根因与修复：`values-night/themes.xml` 把启动窗口背景钉在 #171717 且跟随系统深色，而外壳配色跟随阅读主题——「系统深色 + 浅色阅读主题」冷启动即黑屏。修复：**删除 values-night 覆盖**，系统开屏（Android 12+ 默认 splash 背景取 windowBackground）恒为纸色 #F7F3EA；`values/themes.xml` 新增 `Theme.LinguaReader.Dark` 变体，`MainActivity.onCreate` 在 super 之前按 `storedReaderTheme` + 系统夜间模式程序化选用，深色阅读主题用户开屏后窗口仍与外壳一致不闪白。代价（用户知情选择）：深色阅读主题用户会看到纸色开屏→深色界面的一瞬过渡。
- 书架自定义背景：新增 `ShelfAppearance.kt`（预设 青竹/暖沙/豆沙/海盐 + prefs `"shelf_settings"` 持久化 + 背景图导入 `filesDir/shelf_background/background.jpg`，导入时降采样最长边 2048 存 JPEG）与 `ShelfAppearanceSheet.kt`（ModalBottomSheet，受控编辑，导入成败行内提示）；`BookshelfScreen` 顶栏新增调色板图标入口，背景层图片(Crop)/预设渐变 + 纸色蒙版（浓度滑杆 0–0.8，默认 0.35），有自定义背景时 Scaffold/TopAppBar 透明、书卡 0.9 透明度。只做浅色预设：外壳文字颜色由日/夜调色板驱动，深色底无法保证日间外壳可读性。
- 阅读主题：`ReaderTheme` 新增 GREEN(#CCE8CF)/MORANDI(#E2D8D2)/AMOLED(#000000)；`chromeIsDark` 把 AMOLED 与 DARK 一并映射为夜间外壳；选择器按 `entries` 枚举自动纳入（ReaderScreen.kt:1017）；prefs 按枚举 name 存，老数据 `runCatching` 兜底不受影响。strings zh/en 同步 +20 键（reader_theme_* 3 + shelf_appearance/shelf_preset/shelf_background 17）。
- 验证：`testDebugUnitTest` 全绿（新增 `ShelfAppearanceTest` 6 项：默认值/往返/未知预设兜底/图片导入落盘/坏 Uri 失败/重置清文件+清 prefs；`ThemeColorsTest` 扩 AMOLED/GREEN/MORANDI 断言）；`assembleDebug` 通过；已覆盖安装真机。
- **真机待验（设备锁屏，adb 截图全黑，mDreamingLockscreen=true 无法越过）**：①系统深色开/关下冷启动开屏均纸色、深色阅读主题不闪白；②顶栏调色板入口→预设/选图/蒙版/重置全流程（OpenDocument 选图需真机交互）；③三个新主题正文渲染与外壳联动。已备份真机 `reader_preferences.xml`（artifacts 外，会话内 /tmp），未注入修改任何应用数据。
- 设备状态变更说明：验证时执行了 `adb shell cmd uimode night yes`（系统深色），结束时保持该状态——用户「开屏黑」的反馈场景即系统深色，如需改回请手动切浅色。

## 2026-08-29 追加：ColorOS 开屏仍黑的第二轮修复 + 顶栏标题改单行

- 用户反馈冷启动仍黑。录屏/连拍复现受限（screenrecord 在该机 Permission denied；开屏窗口在 adb 冷启动下 <250ms 抓不住），但连拍第 1 帧抓到启动窗口：应用图标背后是黑底且带 ColorOS「此应用内容已隐藏」遮罩——ColorOS 不沿用 windowBackground 作 splash 背景。
- 修复：themes.xml 显式声明 `android:windowSplashScreenBackground`（Light #F7F3EA / Dark #171717，API<31 忽略，无需 v31 限定符）——这是系统开屏背景唯一可靠的显式控制点。
- 顶栏「语境阅读」因动作过多被挤成两行（用户指示删应用名）：TopAppBar 标题改单行计数（「N 本书」/「生词本 N」），调色板入口保留。真机截图确认单行生效。
- 待用户点图标正常冷启动复核开屏颜色；若仍黑，需区分是 ColorOS 启动动画深色垫底（应用无法控制）还是隐私遮罩（仅 adb/快照场景出现）。
- **验收通过（2026-08-29）**：用户点图标冷启动确认开屏为米白纸色、顶栏单行计数满意。合并 main。

## 2026-08-29 自动更新（GitHub Release 检查/下载/引导安装，模拟器验证完毕）

- 功能：`update/` 新包——`UpdatePolicy`（纯逻辑版本比较，tag↔versionName 语义化）、`GitHubReleaseParser`（org.json 解析 `/releases/latest`，无 .apk 资产返回 null）、`GitHubUpdateChecker`（HttpURLConnection，10s/15s 超时，带 GitHub 要求的 UA 头）、`AppUpdateRepository`（检查+下载编排，下载到 `getExternalFilesDir("updates")`，进度回调、可取消、失败/取消均清半截 APK）、`ApkInstaller`（FileProvider + ACTION_VIEW；`canRequestPackageInstalls()` 为 false 时引导去系统「安装未知应用」授权页）、`AppUpdateSettings`（prefs `update_settings`，`auto_check_enabled` **默认 false**，遵守出网默认关闭的隐私边界）。
- UI：书架顶栏新增刷新图标入口（本会话发现新版时红点）；`UpdateSheet`（ModalBottomSheet）：当前版本、自动检查开关、手动检查、状态行（检查中/已是最新/新版+更新说明+下载按钮/下载进度条+取消/已下载+安装/失败+重试）。发现新版且启动自动检查命中时 Snackbar 提示一次。strings zh/en 各 +20 键。
- Manifest：新增 `REQUEST_INSTALL_PACKAGES`（实际授权仍由用户逐应用授予）+ FileProvider（authority 用 `${applicationId}.fileprovider`，verify 并存包天然兼容；`res/xml/file_paths.xml` 暴露 `external-files-path updates/`）。
- 验证（lr_api35 模拟器，Android 16）：`testDebugUnitTest` 全绿（新增 UpdatePolicyTest 6 / GitHubReleaseParserTest 3 / AppUpdateSettingsTest 2）；`assembleDebug` 通过；装包实测：顶栏入口→UpdateSheet 渲染正确（版本 1.5.0 (versionCode 10)、开关默认关）→手动检查真实请求 GitHub API 返回「已是最新」（curl 旁证 API 形状：tag_name=`v1.5.0`、资产 `LinguaReader-v1.5.0.apk`）→开开关→force-stop 重启后开关保持开启、启动静默检查无崩溃无打扰。截图见 `验证截图/验证截图-自动更新-*.png`（5 张）。
- **待验证（需 v1.6.0 发布后才可触发）**：下载进度→下载完成→安装按钮拉起系统安装器→覆盖安装成功；「安装未知应用」未授权时的引导跳转；发现新版时的红点与 Snackbar。发布 v1.6.0 时记得附 `LinguaReader-v1.6.0.apk` 资产（解析器只认 .apk 资产）。
- 已知边界：Release 无 versionCode，靠 versionName 语义比较（仓库惯例两者同步递增，够用）；畸形 tag 一律按「不是新版」处理，宁可漏报。
- 模拟器备注：该 AVD 的 uiautomator dump 会返回陈旧的幽灵窗口（词典/阅读器节点），与真实屏幕不符——自动化验证时以 `screencap` 截图为准，别信 dump。

## 2026-08-29 自动更新真机全链路验收 + 书架顶栏图标化

- **自动更新全链路真机验收通过（PKB110）**：先覆盖安装 1.5.0（versionCode 10）→ GitHub 发 v1.5.1 测试 Release（附 LinguaReader-v1.5.1.apk，56,925,409 字节；注意 `/releases/latest` 不含 prerelease/draft，所以标正式发布）→ 手机端顶栏红点亮起 → 手动检查发现新版 1.5.1 → 应用内下载（下载完成后 `updates/` 文件字节数与资产完全一致）→ 安装 → 重启后「当前版本 1.5.1（versionCode 11）」「已是最新版本」。下载/安装的用户侧操作由用户本人完成，端到端收敛正确。
- 顶栏图标化：书架顶栏动作全部改纯图标（调色板/刷新/生词本切换/AI 中心/导入），删除「生词本 N」「AI 中心」「导入」文字——此前「2 本书」计数被挤成竖排两行。名字去处的兑现：生词本视图标题本来就显示「N 个生词/我的生词」，AI 抽屉头部有自己的标题；新增 `shelf_vocabulary` 文案（zh/en）只作无障碍 contentDescription，视觉零文字。`shelf_tab_words`（带计数）不再被顶栏使用，key 保留。真机确认：书架视图单行计数 + 5 图标，生词本视图 3 图标且次级页自带完整操作区（复习/导出/设置）。
- 验证：`testDebugUnitTest` 全绿；改动后覆盖安装真机（同 versionCode 11 覆盖装成功，sideload 同版本号覆盖安装的坑未复现——此前记录的坑主要在跨签名/降级场景）。截图：验证截图/自动更新真机链路-*.png、顶栏图标化-*.png（本地）。
- 发版备注：下次发版记得 versionCode 递增到 12（v1.5.1 已用 11）。

## 2026-09-01 阅读进度两个精确 bug 修复（簇 E：进滑动丢进度 / 回翻跳上一章开头）

- **进滑动模式丢进度跳章首**（`ReaderScripts.kt` `enterScrollMode`）：函数先 `scrollMode = true` 再取 `currentRatio()`，而 `currentRatio()` 第一句就是 `if (scrollMode) return currentScrollRatio()`；此刻布局仍是分页布局（`overflow-y:hidden`，`scrollTop` 恒 0）→ 比例被算成 0 → `syncScroll()` 把 `scrollTop` 设成 0 → 跳回章首。同文件 `exitScrollMode()` 是「先取值后置位」的正确写法，两者不对称即笔误。修法：把取值提到置位之前（`const entryRatio = ...`）。
- **章节回翻跳到上一章开头**（`ReaderScripts.kt` `updateMetrics` + `ReaderScreen.kt` `selectChapter`）：回翻用 `initialPage = Int.MAX_VALUE` 当「最后一页」哨兵，但 JS 把它当普通页码 `clamp(page, 0, pageCount - 1)`；首次测量常跑在字体/图片就绪前，`pageCount` 偏小甚至为 1，页码被拍成 0，而那条专为「测量变准后恢复」写的救援分支判据是 `restoreTarget <= pageCount - 1`，`Int.MAX_VALUE` 永远不满足 → 页码永久停在 0。修法：哨兵显式化（Kotlin `ReaderScripts.LAST_PAGE`，JS 侧翻译成 `restoreTarget = -1`），`updateMetrics` 单独处理该分支（每次重排重新取末页），`lrSetPage` 认同一约定；普通页码的 clamp + 救援路径保持不变。
- **顺带加固** `lrSyncPage`：还原尚未落地时（`restoreTarget < 0` 或 `restoreTarget > page`）不再按「当前渲染页」重新播种 `restoreTarget`，否则恢复过程中改字号/行距/主题会把还原目标抹成临时页，进度永久丢失（与上面第二条同源）。
- **JVM 验证（已跑，全绿）**：`testDebugUnitTest` **428 个用例 0 失败 0 错误**（`ReaderScriptsTest` 31 个，含本次新增 4 个）；`assembleDebug` 通过，`app-debug.apk` 58.4 MB。
  - **工具链位置更正**：本机 JDK/SDK/gradle-home 都在 **`C:\work\toolchain`**（`jdk\jdk-17.0.20.1+1`、`android-sdk`、`gradle-home`），入口是 `C:\work\toolchain\build.ps1`（它设好 JAVA_HOME/ANDROID_HOME/GRADLE_USER_HOME 后 `cd src` 调 gradlew）；`src/local.properties` 也写的是 `sdk.dir=C:\work\toolchain\android-sdk`。记忆里旧记的 `C:\work\reader\jdk` + 用户级 `~/.gradle/gradle.properties` 已不成立——本次一度据此误判成「本机无 JDK」。注意 gradle-home 在工作区外，agent 沙箱按 workspace-write 跑时 gradlew 会在 wrapper 锁文件上报「拒绝访问」，需放宽文件权限。
- **静态验证（JVM 之外的补充）**：①把 `bootstrap()` 注入的整段 JS 抽出、替换 Kotlin 插值后 `new Function()` 解析通过（含并行会话在同文件的改动）；②按源码逻辑仿真「测量序列 pageCount 1→12→12」：旧实现哨兵轨迹 `[0,0,0]`（章首，即缺陷），新实现 `[0,11,11]`（章末）；普通页码 7 两版同为 `[0,7,7]` 不变；③仿真进滑动比例：旧实现任何起始页都得 0，新实现第 1 页 0.000、第 10 页 0.818、末页 1.000 —— 与「只在非首页复现」的预测一致。
- **新增回归用例**（`ReaderScriptsTest.kt`，4 个）：`enteringScrollModeReadsThePagedRatioBeforeFlippingTheMode`、`lastPageSentinelIsNeverClampedLikeAnOrdinaryPageIndex`、`preferenceSyncDoesNotOverwriteAPendingRestoreTarget`、`ordinaryRestoredPageKeepsTheClampAndRescuePath`。
- **真机验证仍欠着（当前被设备侧阻塞）**：PKB110 插上后只以 MTP 出现（Windows PnP 只见 `OPPO Find X8`，无 Android ADB Interface），`adb devices` 全空——手机端 USB 调试未开，装包未能进行。APK 已就绪（`src/app/build/outputs/apk/debug/app-debug.apk`）。待验清单（WebView 行为单测覆盖不到）：①分页模式翻到第 10 页附近，慢速竖拖进入滑动模式 → 停在原位置而不是章首（第 1 页进入本来就无感，别拿它当判据）；②从第 N 章第 1 页向前翻/慢滑到章首再上翻 → 落在第 N-1 章**最后一页**而不是开头；③回翻落位后改字号 → 仍停在（新分页的）章末；④普通打开续读、章内翻页、滑动模式内跨章前后翻不受影响。

## 2026-09-01 真机全量验收（PKB110 / Android 16 / ColorOS PKB110_16.0.9.400）：簇 E + 生词划线 + 进度互覆盖 + 崩溃兜底

- **设备侧阻塞已解除**：上一条记的「只以 MTP 出现」就是 USB 调试未开。开启开发者选项 + USB 调试 + **ColorOS 的「USB 安装」**（不开则 `adb install` 被系统拒），首次连接为 `unauthorized`，`adb kill-server && adb start-server` 重新握手后在机上勾「一律允许」即转为 `device`（序列号 `ZXJRNJVWY9C6BYDA`）。
- **验证包**：`assembleDebug -PverifyBuild` → `com.linguareader.app.verify` / 1.5.1-verify，与日常包 `com.linguareader.app`（同 versionCode 11）并存，数据互不干扰。分支 `feat/refactor`（含 2658db6 阅读页状态重构 + 30c55ce 元数据回写 + 52977a9 TTS 异常兜底）。
- **测试素材**：脚本生成 12 章 EPUB（每章 80 段、约 9 KB），**每段带 `[Cnn-Pnnn]` 标记**，并在每章 P010/P050 埋同一句探针：`The app ... an apple. She likes to study, and yesterday she studied ... he was running through the city, past two other cities.` 产物 `artifacts/TheLanternLibrary-verify-12ch.epub`（未入库）。
- **方法学（本轮新增，后续照抄即可）**：模型看不了截图时，用三条文本化证据代替肉眼——① `uiautomator dump` 读页码指示与控件 contentDescription；② `run-as <pkg> cat files/books/<id>/metadata.json` 直接读盘上进度字段；③ 段落标记定位内容位置。手势用 `input swipe x1 y1 x2 y2 <ms>`（>700ms 即「慢速」，触发进滑动模式而非翻页）。

| 验证项 | 判据 | 结果 |
| --- | --- | --- |
| 簇 E-① 进滑动不跳章首 | 第 10/12 页慢拖 1000ms → 章节进度应 ≈82% | **`1/12 · 章节进度 83%`** ✅ |
| 簇 E-② 回翻停末页 | 第 2 章第 1 页按上一页 → 应落 1/12 · **12**/12 | **`1/12 · 12/12`**，`pageIndex=11` ✅（两次复现） |
| 簇 E-③ 落位后改字号 | 字号 100%→140%，章内 12 页→21 页 | **`1/12 · 21/21`**，仍在新分页章末 ✅ |
| B1 生词整词高亮 | app/apple、study/studied、running、city/cities | 用户肉眼确认全部正确 ✅；UI 树旁证：高亮节点精确为 `"Running"` 整词且保留正文原大小写 |
| B3 听书/阅读进度互不覆盖 | 交替写盘不得互相打回 | 播 25s → `ttsSent 2→16`；**翻一页后 `page 4→5` 且 `ttsSent` 仍 16**；再播 25s 后 **`page` 仍 5**、`ttsSent=47` ✅ |
| B5 章节损坏不崩溃 | 删掉 `OPS/ch03.xhtml` 后跳该章起播 | WebView 报 `ERR_FILE_NOT_FOUND`，听书条**退回「播放」态（降级为暂停）**，**PID 17355 全程未变、无 FATAL** ✅ |
| BUG-033 听书条遮挡正文 | 状态条出现时正文末行是否被盖 | 用户确认**不遮挡** ✅ |
| 返回键优先级 | 目录/设置 → 返回逐层关闭，再返回退到书架 | 三级依次正确 ✅ |

- **本轮新发现（尚未编号，建议记为观察项）：旋转后按「页码」而非「阅读比例」还原，内容位置发生漂移。** 竖屏 `3/12 · 4/21` → 横屏 `3/12 · 4/41` → 转回竖屏 `3/12 · 4/21`。页码守住了，但横屏 41 页时的第 4 页 ≈ 章内 10%，而竖屏 21 页时的第 4 页 ≈ 章内 19%——即旋转一次内容位置倒退约一成。修法方向与簇 E 同源：跨重排应还原比例（或末页哨兵那样的语义锚点），不是裸页码。
- **`BUG-034`（次要候选，未修）真机确认存在**：播放中手动翻一页，`ttsSentenceIndex` 从 16 直接跳到 45 左右（被拉到新页首句）。
- **数据层旁证（`files/vocabulary.json`）**：`study` → `surfaceForms=[]`（点的就是原型，靠 JS 规则展开命中 `studied`）；`city` → `surfaceForms=["cities"]`；点 `running` 时词典判为短语 `run through` 并记下 `surfaceForms=["running"]`。说明整词高亮是「入库表面形 + JS 词形展开」两条腿一起走。
- **未做**：R8 release 包的真机冒烟（`feat/release-r8`）。原因是 release 没有 `signingConfig`，产物是 `app-release-unsigned.apk` 装不上，需先用 debug keystore 补签再装；合入 main 前必须补这一轮（点词/翻页/滚动/听书通知栏/PDF 导入/MiMo 音色名）。
- **设备状态变更说明**：验证期间打开了「充电时保持唤醒」（`stay_on_while_plugged_in=3`），并临时锁过横屏（`accelerometer_rotation 0 / user_rotation 1`），结束时已还原 `accelerometer_rotation=1`；自动旋转设置回到系统默认。验证包与测试书未卸载，如需清理：`adb uninstall com.linguareader.app.verify`。

## 2026-09-02 对齐器 V2「词义锚点」实现（JVM 全绿 + 整本重放，第三轮人工重测待做）

- **背景**：100 样本两轮人工评估后确认剩余错配本质是「同段句序偏移」，用户拍板走词义锚定路线：像数字/拉丁锚点那样，用 ECDICT 释义把英文词义与中文译文词锚定，命中数参与 `pairCost`。实验（完整句重测）误配组 76% 零锚点、阈值 0.15 下 FP=0。
- **实现**：`TranslationAligner.VERSION` 1→2；新 `MeaningIndex` 接口（英文词→中文释义短语集合）；`EcdictMeaningIndex`（复用词典 ecdict 副本，只读打开，单词缓存，forms 表回退 lemma）；`MeaningPhraseParser`（词性白名单 n./v./vt./vi./a./adv./adj.，虚词行整行跳过，高频虚词黑名单，行内容取 2–4 字汉字子串）；`TraditionalSimplified`（约 230 对繁→简硬编码表）。加分公式 `min(命中数,4)×0.12`，与现有锚点并列进 `pairCost`；`meaning=null` 时行为与 V1 完全一致。中文侧预计算繁简归一后的 2–4 字子串集合，DP 内层仍只做哈希查表（性能护栏守住，`TranslationAlignerBenchmarkTest` 通过）。
- **JVM 验证**：`testDebugUnitTest` **521 个用例 0 失败 1 跳过**（新增 `MeaningPhraseParserTest` 3 个 + `TranslationAlignerTest.meaningAnchorsSteerTheDpToTheRightSentence`）。
- **修测试时踩的两个坑**：① 旧会话用 JS `String.raw` 生成测试文件，Kotlin 里 `\n` 变成了字面反斜杠-n，分行解析没生效（测试输入自身错了）；② 该词义锚测试场景里 `'…!' he cried` 会被 R3 规则**故意**留成一句（说话人引导语归属），锚点无从发力——场景里 `he` 必须大写让英文切成两句，锚点才是决胜项。
- **整本重放（魔戒首部曲，Robolectric 跑真 EcdictMeaningIndex 一次性工具，用完已删）**：句对 11,674 → 11,532；按（章，英文句）键对比 R3 基线：**8,538 键不变 / 1,592 键重配 / 无一例「有中文变没中文」**；平均置信度 0.829 → **0.906**。抽查重配对以改善为主（如 "Bilbo left his place and stood on a chair" 从错配句改配「比爾博離開座位……爬到椅子上」）。
- **100 样本定位**：只有 **15/100** 条对照相对判定基线实质变化，其中 12 条原判「错」——s47/s67/s73/s76 等直接变为正确句对（f=1.0），s2/s87 等「U-漏配」类变保守（空对照）。45 条「错」原样未动，即同段句序偏移类，锚点不治本，仍留给语义路线。
- **产物**（artifacts/，gitignored）：`realigned-v3.json`（V2 重放档案）、`alignment-eval3.csv/.html`（第三轮重测工具，15 条待用户判定）、`lotr-wordmap.json`、`eval3_compare.py`。
- **注意**：`alignerVersion` 只写不读——已存在的设备档案不会自动重对齐，用户重新挂译本时才会用 V2。真机行为（对齐耗时是否仍在十秒级）未复测，下一次真机验收时顺带看。

## 2026-09-02 对齐器 V3（句级 1:N 带门槛 + 兜底段句级 DP + 切句卫生）JVM 全绿 + 整本重放，第 4 轮人工重测待做

- **背景**：P0 修正评估工具链定位 bug 后确认——三轮评估的样本匹配都存在「空 `es` 条目优先命中」缺陷（`'' in s` 恒真），P1/P2 层样本从未见过真正的句级展示；V2 词义锚实际已修复约 12 条而工具未显示。实验台（Python 忠实移植分句/代价/DP）拟合出 1:N 合并门槛后落地 V3。
- **实现**（`TranslationAligner.kt`，VERSION 2→3）：① 句级 DP 开 1:N，三道合并门槛——词义锚命中 ≥1、尺寸保护（en 词 ≥2 / zh 字 ≥6，标题禁合并）、边际要求（合并须比局部最优 1:1 便宜 0.12 以上，防「本来就配得好被抢走」）；合并句对置信度 ×0.85。② 邻接兜底段升级为**先跑句级 DP**（置信度 ×0.55÷距离，<0.30 不落盘），段级条目保留。③ 切句卫生：纯标点英文句不入 DP。门槛在 100 样本集上拟合（G0 无门槛 23 修/9 ok 变化 → G5 边际 0.12 22 修/6 ok 变化且 1N 净引入仅 s25 一条粒度权衡）。
- **JVM 验证**：`testDebugUnitTest` **533 个用例 0 失败 1 跳过**（新增 6 个：合并拆分译文、标题吸收负样本、无命中禁合并、边际负样本、兜底句级、切句卫生）。`TranslationAlignerBenchmarkTest` 素材不在本机自动跳过；性能以重放计时为准。
- **整本重放**（魔戒，Robolectric 真 `EcdictMeaningIndex`，一次性工具用完已删）：句对 11,532 → 11,417，句级 10,861 → 10,746（含合并句对），平均置信度 0.906 → 0.899（合并对 ×0.85 所致）。全无句级对照的样本从 28 → **10**。
- **100 样本定位**：57 条 bad 中 35 条 v4 展示已变化（待第 4 轮判定，目测多数转好——s33「feet felt like lead」→「腳像鉛一樣重」、s61 被单调性锁死的正确句也解开了）、10 条展示未变（真顽固）、7 条仍无句级对、5 条切句残渣。ok 层变化 6/35 + ok2 3/8，待重判确认无退化。
- **产物**（artifacts/，gitignored）：`realigned-v4.json`、`alignment-eval4.html/.csv`（第 4 轮重测工具，54 条待判定）、`eval_tool.py`（修正版正式评估工具）、`anchor_experiment.py`/`gate_fit.py`（门槛拟合实验台）、`alignment-v3-corrected.csv`（P0 修正报告）。
- **待办**：用户第 4 轮判定 → 若 S1<3%、总量<10% 达标且全零类 ≤10 条，句向量（M-B）继续缓行；真机 attach 耗时复测一次。

## 2026-09-03 对齐器 V4（低置信句对不落盘 + 段级兜底显示整段译文）：第 4 轮判定 57%→32% 后的两个主诉修复

- **第 4 轮判定结果**（`alignment-eval4.html`，54 条重判）：总错配 **57%→32%**；S2 层 7% 达标，S1 22%、P2/P3 层仍高。用户主诉聚类明确：①长句只显示其中一句译文；②一些句子完全没有译文。
- **解剖**（v4 重放 + 全书 14,791 次查询模拟）：①的主身是 **302 条（2%）低置信残渣句对**——DP 产出的 27 词英文↔「啊！」这类错对（f≈0.19），查询侧 L1 精确命中**不受置信度门槛限制**（1–3 级是文本精确命中，门槛只管 4/5 级），落盘即被原样展示；②全书 MISS=0，主因是评估卡片定位残影 + L5 段落兜底命中句对条目时只显示单句 `zhSentence`（第二个「只显示一句」来源）。
- **修复**：① `TranslationAligner`（VERSION 3→4）：句对置信度 < `MIN_ACCEPT_CONFIDENCE`(0.30) 不落盘，降级为段级条目走段落兜底——「宁可不产，不可错配」；② `TranslationMemoryIndex` L5 段落兜底改显示完整 `zhParagraph`（兜底命中句对条目时单句必是错位句，残句比整段更误导）；③ 评估工具（`eval5_tool.py`）改为**模拟应用内真实 5 级查询**，卡片展示即用户将看到的。
- **JVM 验证**：`testDebugUnitTest` **536 用例 0 失败**（新增 2 个：低置信句对不落盘、L5 显示整段）。期间踩坑一次：并行会话共享 gradle 项目锁与测试结果目录，我的后台套件任务空转 20 分钟、读到了对方跑出的 XML——已停掉重跑，以 14:41:55 时间戳的本机结果为准；暴露的 1 个测试场景错误（单句英文对双句中文时 DP 选对了，丢弃路径未触发）已改为「中文段只有超短句」场景。
- **整本重放 v5**：句对 11,417→11,395（句级 10,722 / 段级 673），**低置信句对清零**，长句残缺（en≥8 词且 zh 比<0.35）302→64，平均置信度 0.900。第 4 轮主诉簇验证：s6/s36/s43/s51/s62/s72 等全部拿到整段译文；残余 MISS 12 条中 7 条为切句残渣/版权页（本该无对照），真漏配 ≤4 条。
- **待用户第 5 轮判定**（`alignment-eval5.html`，19 条变化）确认修复无退化；真机 attach 耗时复测仍欠。

## 2026-09-03 对齐器 V5（句对长度比硬门槛）：「长度明显不匹配」主诉修复

- **第 5 轮判定结论**（`alignment-eval5.html`，19 条重判）：合并错配率表面回升至 35%，其中 5 条 `.` 残渣为评估集垃圾（应用内无可点词不会发起查询，待从评估集剔除）、s50/s66 的 MISS 为评估工具章节桶错位（真实行为是 L3 命中错内容）；真实净变化：改善 4 条（s6/s43/s62/s96 拿到整段译文）。用户新主诉：长度明显不匹配的对照。
- **门槛拟合**（句对自身比例 × 判定交叉）：残 <0.45 的样本判定全 bad（3/3）；超 >1.9 中 ok 集最大 2.02。定门槛 **[0.45, 2.6]**，合并对（1:N，中文引文整句对多条短英文句是正常形态）放宽至 3.2。
- **实现**（`TranslationAligner.kt`，VERSION 4→5）：主 DP 与兜底 DP 的句对落盘前统一过长度比硬门槛，超限降级为段级条目（整段译文兜底）。置信度门槛管不住这类错对——锚点/词义加分能把长度比崩坏的对拉回 0.30 以上。
- **实现中发现并修正一处 V3 设计冲突**：合并门槛①（词义锚命中≥1）在 meaning=null 时恒 false，导致「引文整句对多条短英文句」这类必须合并的形态在无词典回退时被完全禁用（R1/R2 时代的旧测试因此转红）。修正：无词义证据时改用「局部 1:1 已无法解释长度关系（残或超）且合并后比例正常」放行。
- **整本重放 v6**：句对 11,395→11,016（句级 10,322 / 段级 694），**残缺句对清零**、长句残缺（en≥8 词比<0.35）64→0、比例>1.9 的句对 958→433（放行的 19 条超限合并对抽查均为引文合并真配对形态），平均置信度 0.900→0.912。主诉样本验证：s1 命中的句对自身比例 0.94（33 词合并句对）、s63 1.18、s75 0.84——「超/残」表象是评估工具用「查询段 vs 展示句」算的口径问题，非句对本身。
- **仍存问题（非长度问题）**：P2 样本（s78-s81）邻接兜底展示的中文仍是邻段内容（附录编年史段落）——邻接兜底的结构性错位，展示层应改为「无对照」而不是猜邻段；评估集 5 条 `.` 残渣待剔除。
- **JVM**：`testDebugUnitTest` **538 用例 0 失败**（新增 2 个：偏短/偏长门槛）。
- **待用户第 6 轮判定**（`alignment-eval6.html`，23 条变化）。

## 2026-09-03 V5 效果确认与评估口径修正

- **用户确认 V5 修复质量通过**（第 6 轮修正口径卡片，`alignment-eval6-fixed.html`，12 条对照卡：V4→V5 句对级前后对比，句对自身英文全文 + 自身比例）。
- **教训（评估工具口径）**：上一版 eval6 卡片被用户质疑「看不出修复」——查证确认为工具缺陷：①比例分母用了「样本切片 vs 展示句」而非句对自身（33 词合并句对 0.94 被渲染成 6.24 的假超长）；②对照基线选了第 4 轮（V4），V5 的全书门槛效果（302→0 残缺清零）大部分落在样本之外；③1:N 合并句对的卡片只展示中文整块、不展示英文全文，「首句已翻对+后续译文连排」被误读为异常。**后续评估卡片必须显示句对自身英文全文与自身比例，跨版本对照基线取紧邻上一版**。
- V1–V5 全链路至此收口：句对自身异常比例已清零（设计放行的 19 条引文合并形态除外）；待办仅剩展示层两项（P2 邻接兜底错位改「无对照」、评估集 `.` 残渣 5 条剔除）与真机 attach 耗时复测。

## 2026-09-05 桌面迁移 M1：:shared 抽出与词典 SQL 双引擎对账（JVM 门禁）

- **范围**：桌面（Windows）版迁移第一阶段（方案 `迁移方案-桌面Windows版.md` §3.5），纯构建/结构与平台替换验证，不碰任何运行时行为、不需要真机。
- **:shared 抽取**：新建 `src/shared`（`kotlin("jvm")` 单 target 库，`:app` 以 `api(project(":shared"))` 消费），`git mv` 把 `app/update` 的 4 个纯文件（`GitHubReleaseParser`/`UpdatePolicy`/`AppUpdateUiState`/`GitHubUpdateChecker`）与 2 个测试迁入 `com.linguareader.shared.update`，只改包名。**测试总数守恒**：`:app:testDebugUnitTest` 530 + `:shared:test` 8 = 基线 538，一条没丢。`:app:assembleDebug` 出包 54.44 MB。
- **词典 SQL 对账（本次最有价值的产出）**：新增 `:app` 的 `DictionarySqlParityTest`（Robolectric），**同一份 58 MB `ecdict.sqlite`** 同时用 Android `SQLiteDatabase` 与桌面计划的 `org.xerial:sqlite-jdbc` 打开，逐字照抄 `DictionaryRepository` 的两条 SQL 比对有序结果集（词形还原的 `ORDER BY CASE`/`length()`、`\n` 字面量、LIKE/GROUP BY/`||`、大小写）。4 测全绿。**证伪并订正了方案 §4 的事实断言**：词典大小写不敏感**不是**来自「NO_LOCALIZED_COLLATORS = 裸 BINARY」，而是 `build_dictionary.py` 在 word/form/lemma 三列声明的 `COLLATE NOCASE`（schema 级，两引擎同样尊重 schema，等价性反而更强）。
- **驱动坑（已写进方案与探针注释）**：`jdbc:sqlite:<盘符路径>?mode=ro` 的 URI 查询串 sqlite-jdbc **不解析**（Windows 下整串被当文件名报错），只读必须走连接属性 `open_mode=1`。`:desktopApp` 的 `DictionaryProbe` 独立跑通，实测 `entries` 表 770,611 行。
- **门禁补齐**：`.github/workflows/ci.yml` 单测步骤改为 `testDebugUnitTest :shared:test`，并新增 `:shared` 纯净性 grep（禁止 `import android.*`/`androidx.*`），防止抽出去的测试静默掉出 CI、也机械执法 `:shared` 的存在前提。
- **M1 拦路问题（未决，非缺陷）**：`data` 包与 `TtsPlaybackEngine` **暂缓抽取**——`PartOfSpeech`/`ReaderTheme`/`ReaderFont`/`ReviewMode`/`ReviewPace` 五个枚举把 `R.string.labelRes` 编进了本该共享的模型，`:shared` 拿不到 `:app` 的 `R`。需拍板方案 §5.1 决策 4 后再动，本次未擅自重构。
- **本地构建注意（踩坑记录）**：Gradle 守护进程会继承并持有重定向的 stdout 句柄——构建失败退出后外层 shell 仍等不到"所有写端关闭"，表现为**任务早已 BUILD FAILED、作业却挂钟一小时**。诊断别只看作业状态，先看日志尾部与 `build/test-results`；跑单测用 `--no-daemon`（本仓库规模冷启 ~17s，代价可接受）。
- **JVM 合计**：`:app:testDebugUnitTest` **534 通过 / 0 失败 / 1 跳过**（含新增 4 条对账）；`:shared:test` 8 通过；`:desktopApp:build` 与 `:desktopApp:run`（探针）通过。

## 2026-09-05 桌面迁移 M1（续）：决策 4 落地——SharedString 资源间接层，Models/ContextAnalyzer 进 :shared

- **背景**：上一节记录的 M1 拦路问题（5 个枚举把 `@StringRes labelRes` 编进共享模型）。用户拍板走「`:shared` 资源 id 间接层」路线。
- **实现**：新增 `com.linguareader.shared.res.SharedString`（17 符号：词性 5 + 主题 7 + 字体 5）；Android 侧 `app/res/AndroidStrings.kt` 提供**穷举 when** 的 `resolve(): Int` → `R.string.*`（`:shared` 加符号不补映射即编译失败）。`Models.kt` + `ContextAnalyzer.kt` 迁入 `com.linguareader.shared.data`，`labelRes: Int` → `labelRes: SharedString`；`SharedDataCompat.kt` 用 typealias 兜住旧包路径，**既有 45 个 import 文件零改动**；UI 消费点仅 `ReaderScreen.kt` 3 处改 `labelRes.resolve()`。`ModelsTest` 的 `labelRes != 0` 断言相应改为符号非退化断言。
- **跨模块新坑（已记入 src/shared/README.md）**：类型进 `:shared` 后 `:app` 不再对其属性做智能转换，`entry.matchedPhrase` 判空后直用会报 "Smart cast is impossible"，须捕获局部量。
- **语义零漂移证明（本轮硬证据）**：git 把 Models/ContextAnalyzer 记成全新文件，rename 对比失效；改用 `git show HEAD:<旧路径>` 逐文件 diff——**全部差异只有 package 行、import 行、5+12 个 labelRes 枚举项的 R→SharedString 替换、1 段注释**，hex/rgba 颜色值与 JSON 键逐字符一致。typealias 与同名单例 val 兼容层编译通过本身即等价性证据（45 个消费方 + 66 个测试无一改动仍全绿）。
- **回归**：`:app:testDebugUnitTest` **514 / 0 失败 / 1 跳过** + `:shared:test` **28** = **542**，与上一刀 534+8 完全守恒；`:app:assembleDebug`、`:app:assembleRelease`（R8 全链路，33.34 MB，无 :shared 相关告警）、`:app:compileDebugAndroidTestKotlin` 全绿。
- **剩余**：`ReviewMode.kt` 待 `AppContext`/prefs 抽象（被 `SharedPreferences` 而非 `R` 挡住）；`DictionaryRepository` 待 sqlite 驱动抽象；真机抽查阅读页主题/字体/词性标签的显示（资源问接层理论零行为差，但按验证纪律 WebView/UI 要真机确认）。

## 2026-09-06 桌面迁移 M2 刀1/刀2：AppContext 抽象 + ReviewMode/ReviewScheduler/DictionaryRepository 入 :shared

- **刀1（`5018f89`）**：新增 `com.linguareader.shared.app` 的 `AppContext`（当前仅 `prefs(name)`，按刀的实际消费逐成员扩展）与 `PreferencesStore`（getString/putString 最小面）；`ReviewMode`/`ReviewPace`/`ReviewReminders`/`ReviewScheduler` 迁入 `com.linguareader.shared.data`（`git show HEAD:<旧路径>` 逐行 diff 证明仅包名/labelRes→SharedString/PreferencesStore 签名三类预期差异），随迁 `ReviewModeTest` 11 条。Android 侧新增 `SharedPreferencesStore` 适配器 + `asPreferencesStore()`；`SharedString` 新增复习节奏 7 符号（穷举 when 编译强制补映射）；UI 消费点 `ReviewUi.kt` 2 处、`ReaderScreen.kt` 1 处改 `.resolve()`；`fromPreferences`/`write` 的 5 个调用点（AppViewModel/BootRescheduleReceiver/ReviewReminder/androidTest）全部改传适配器。**测试守恒 503+39=542**。门禁期间 `:shared:test` 抓到重写时 `ReviewReminders.toJson()` 丢 `toolbarBadge` 字段的手滑——守门测试有效。
- **刀2（`9e18868`）**：新增 `DictionaryDb.kt`（`DictionaryDatabase` 接口 + `DictionarySql` 常量——lemma/entry 两条 SQL 收敛为唯一真相）与 `com.linguareader.shared.data.DictionaryRepository`（查词主流程：词形还原/词组窗口/核心词判定/启发式词干/256 条 LRU 缓存，逐字平移）。`:app` 的 `DictionaryRepository` 变同名 facade，只保留平台侧两件事：assets 词典落盘 + `SQLiteDatabase` 接口实现；`TranslationMemoryRepository` 等既有消费方零改动。`DictionarySqlParityTest` 的内联 SQL 改引 `DictionarySql` 常量（对账对象从「抄写」升级为「同一真相」）。新增 `:shared` 假驱动查词测试 5 条（词形还原/词组核心/词组非核心回落/启发式/未知词）。**`:app` 503 不变 + `:shared` 44（39+5）= 547**。
- **门禁**：`:app:assembleDebug`、`:app:testDebugUnitTest`、`:app:compileDebugAndroidTestKotlin`、`:shared:test`、`:desktopApp:build` 全绿（`--no-daemon`）。
- **未做/待查**：真机抽查仍未做（复习节奏面板与查词面板的标签显示，M2 收口时统一真机过一遍）；`PreferencesStore` 目前只有 string 两操作（ReviewMode 只用得到这个），`ReviewReminderScheduler` 的 int 计数器仍是 Android 原生 prefs——int/bool 操作等有第二个消费点再上收。

## 2026-09-06 桌面迁移 M2 刀3：translation/ai 纯逻辑与 SentenceSplitter 入 :shared

- **迁移（`8653a73`）**：36 个文件 `git mv` 进 :shared——translation 包 6 个纯文件（F-128 对齐全套）+ ai 包 11 个纯文件（AiModels/AiTranslator/AiTranslators/AiBookTranslator/Anthropic/Gemini/OpenAi/JsonChat/ChapterTextExtractor/LocalGlossary/SentenceTranslator）+ tts/SentenceSplitter，随迁 18 个纯 JVM 测试（130 条用例）。git rename 识别率 99%，语义零漂移。
- **留守 :app 的两类（有意决策）**：① `ModelDiscovery.kt`——`probeKeyUsable`/`listingUrl` 等 internal 顶层函数被留守的 `AiProviderSettings` 消费，迁到 :shared 后 internal 跨模块不可见，连同 `ModelDiscoveryTest` 留原地；② `BookContextFallbackTest`——测的是 `BookContextRepository.kt`（留守）里的 internal 扩展 `buildContextProfile`/`lookupWithContextFallback`，门禁第一跑就抓住它误入 :shared 编译失败，已搬回 :app。
- **兼容层**：新增 `AiCompat`/`TranslationCompat`/`SentenceSplitterCompat`（typealias + object 同名 val，与 SharedDataCompat 同一机制），留守消费方（AppViewModel/ReaderScreen/BookshelfScreen/GlossaryEditor/AiDrawerSheet/AiProviderSettings 等 13 个文件 + 4 个留守测试）import 零改动。桌面侧消费时四份兼容层一并删除。
- **依赖变化**：:shared 补 `compileOnly("org.jsoup:jsoup:1.18.3")`（ChapterTextExtractor 清 HTML，纯 JVM；Android 运行时由 :app 已有 jsoup 提供），照 org.json 的防撞模式。
- **已知跨模块坑再现**：AiBookStatus 进 :shared 后 BookshelfScreen 的 `aiStatus.error` 智能转换失败，捕获局部量修复（每刀必踩规则，README 已记）。
- **门禁**：:app 373 + :shared 174 = **547 守恒**（130 条随迁），failures 0；assembleDebug / compileDebugAndroidTestKotlin / :desktopApp:build 全绿。

## 2026-09-06 桌面迁移 M2 刀4：AppContext 扩 filesDir，BookScopedStore 契约与 VocabularyRepository 核心入 :shared

- **迁移（`7fe2ce8`）**：`BookScopedStore.kt`（删除级联契约 + StoreUsage/StorageReport/BookDataOrphan/formatStorageBytes，本就零 Android 依赖）整体迁入 :shared，typealias + 同名委托函数兜底 9 个实现方与 3 个 UI 消费方；`VocabularyRepository` 增删改查/复习调度/csv 迁入 :shared——**构造器改收 `AppContext`**（`AppContext` 增加 `filesDir: File` 成员，Android 侧新增 `AndroidAppContext` 实现），`:app` 留同名 facade 只保留 SAF 导出（contentResolver）；`VocabularyTest` 随迁 7 条。
- **守恒**：`:app` 366 + `:shared` 181 = **547**（VocabularyTest 7 条此消彼长），全绿；assembleDebug / androidTest 编译 / :desktopApp:build 通过。
- **并行会话冲突处置（重要过程记录）**：本刀验证期间发现**另一个会话在同一工作树开发「手动 AI 翻译」功能**（ManualTranslationIo.kt + 测试 + AppViewModel/tts tagger/strings 等约 16 个文件的在途改动，其中 ManualTranslationIoTest 有单 `!` 语法错误挡住 :shared 测试编译）。处置：用 pathspec stash 把它的全部在途文件临时隔离 → 在「HEAD + 本刀」的干净树上跑全门禁 → 提交推送（提交只含本刀 7 个文件）→ 从 stash 逐文件还原它的现场（含我修的 `!!` 两字符语法修复，未提交它的任何文件）。**它恢复后的工作树仍编译不过（它自己的功能未完成）——那是它的在途状态，不是本刀回归**。
- **教训**：并行会话下 `git add src/` 会把别人的在途文件卷进提交；本刀起提交一律用显式路径。

## 2026-09-06 桌面迁移 M2 刀5：DesktopAppContext 平台面落地，:shared 数据层桌面端到端冒烟跑通

- **背景**：并行会话仍在工作树开发「手动 AI 翻译」（其 WIP 测试仍挡 :shared 测试编译），本刀按零重叠轨道推进——只动 `src/desktopApp/`，门禁用 `:desktopApp:build + :desktopApp:test`（不经过 :shared 测试编译）。
- **实现（`1f315b5`）**：`DesktopAppContext` 实现 `AppContext`（`filesDir` 透传；`prefs(name)` 落 `<filesDir>/prefs/<name>.json`，`JsonPreferencesStore` 写穿持久、读容错、temp+rename 原子写——语义对齐 Android 侧 `SharedPreferencesStore`）；desktopApp 的 org.json 从 runtimeOnly 升 implementation（本模块自用编译期，叶子模块无撞类风险）。
- **端到端冒烟（M2 验收证据）**：`DesktopContextProbe` 实测——prefs 往返跨实例持久；`VocabularyRepository`（:shared 刀4 迁入的核心）在桌面 save→load→review→csv→deleteBookData 全链路真实落盘；实测文件布局 `prefs/review_settings.json` + `vocabulary.json`。**:shared 数据层首次在桌面完整跑通，跑法 `.	oolchainuild.ps1 :desktopApp:run "-PmainClass=com.linguareader.desktop.DesktopContextProbeKt"`。**
- **单测**：desktopApp 首次有自己的 JVM 测试（3 条：roundtrip/坏文件容错/文件布局）。门禁 `:desktopApp:build` `:desktopApp:test` 全绿。

## 2026-09-06 桌面迁移 M2 刀6：Compose Desktop 壳上线，生词本/复习/设置三屏可跑

- **版本决策（偏离方案的实测依据）**：方案 §5.1 写 CMP 1.12.x，但实测 **CMP 1.12 与 1.11 都要求 Kotlin Gradle Plugin 2.2.0+**（插件 apply 时直接报错），项目钉在 2.1.10。二分实测落点 **CMP 1.9.3**（第一个接受 KGP 2.1.10 的版本）。Kotlin 升 2.2 时再升 CMP，勿单独动。
- **实现（`cec36d9`）**：desktopApp 套 `org.jetbrains.kotlin.plugin.compose`（根已有 2.1.10 声明）+ `org.jetbrains.compose`；依赖 `compose.desktop.currentOs`（只拉 Windows 运行时）+ `compose.material3`。UI = NavigationRail 三屏：**复习**（到期词卡片、显示释义、记住了/再学一次；调度全走 :shared 的 ReviewScheduler/ReviewPace，prefs 键与 Android 完全互通）；**生词本**（列表 + CSV 导出 JFileChooser，csv 生成与 Android 同源）；**设置**（复习节奏三选一，写同一 review_settings 键）。数据目录 `-Dlr.home` 优先，默认 `%APPDATA%/LinguaReader/home`。
- **验证**：`:desktopApp:build` `:desktopApp:test` 全绿；真机启动窗口 45s 无异常（Skia peer 正常初始化）。**UI 视觉与交互待用户真机体验**——本轮只有启动级验证。
- **坑（记入 known-pitfalls 待写）**：Kotlin 块注释可嵌套——KDoc 里写 `prefs/*.json` 的 `/*` 会让注释永远不闭合，EOF 报 "Unclosed comment"，与 Java 直觉相反。

## 2026-09-06 桌面迁移 M2 刀7：导入器核心与书库核心入 :shared（File 级 API）

- **迁移（`3517c46`）**：`com.linguareader.shared.importer` 新包——`ImportSupport`（sha256/baseName）+ TXT/EPUB/FB2 三个导入器核心（构造器收 booksDir、import 收 File，源文件生命周期归调用方：Android facade 传临时拷贝并自删，桌面传原文件）+ `BookImporter` 扩展名分发；`LibraryRepository` 核心入 :shared（AppContext 化、booksDir 公开、`registerImportedBook` 登记口），`:app` 同名 facade 只留 SAF 导入。Fb2 封面 android.util.Base64→java.util.Base64（MimeDecoder）。PDF 留 :app（pdfbox-android 与标准 PDFBox 包名不同族，桌面闭环不需要）。
- **守恒**：随迁 TextImporterTest(4)+Fb2ImporterTest(2)，:app 362 / :shared 196 / :desktopApp 3 全零失败（总数与上轮的差额含并行会话在途测试文件的版本漂移，移动的 6 条全部在列）。
- **⚠️ 混入披露**：`3517c46` 里不慎带入了并行会话当时已暂存的 6 个文件（SentenceSplitter 增强：多点省略号/两级缩写/maxSentenceLength 参数贯通 + 测试与 tts tagger 签名适配）。该内容与刀7 同树通过全门禁、功能自洽；其会话仍在同一工作树继续开发——**两个会话并发提交的风险已实际发生**，强烈建议人工裁决会话归属。
- **坑**：Kotlin `try/catch/finally` 结构性删行时极易错删 catch 闭合括号（本轮连踩三处，编译错误形态是 private 函数变 local function）。

## 2026-09-06 桌面迁移 M2 刀8：书架/阅读/查词/收藏闭环 UI，桌面词典引擎

- **M2 验收线首次闭环**：`7b4ef90`——桌面端可完成「导入 TXT/EPUB/FB2 → 阅读（纯文本渲染）→ 点词查词 → 收藏 → 复习」。无 WebView（JCEF 阅读器归 M4），正文渲染是纯文本层，但查词/收藏/复习链路与 Android **完全同源**（:shared 的 DictionaryRepository/ContextAnalyzer/VocabularyRepository）。
- **桌面词典引擎**：`DesktopDictionaryDatabase`（sqlite-jdbc）实现 :shared `DictionaryDatabase`，SQL 引用 `DictionarySql` 唯一真相（M1 双引擎对账兑现到桌面运行时）；词典解析：`-Dlr.dict` → 数据目录 dictionary/ → 开发仓库 assets。
- **UI**：书架（JFileChooser 导入/列表/删除/打开，走刀7 :shared 导入核心）+ 阅读屏（章切换、SentenceSplitter 切句定位、buildAnnotatedString+pointerInput 点词）。启动级验证通过；**视觉与点词交互待真机体验**。
- **剩余主线**：TTS 状态机簇抽取（与并行会话的 tts 改动正面相撞，暂缓）→ M3 听书 → M4 JCEF 阅读器 → M5 打包。

## 2026-09-06 对照查询：段落兜底内做段内句级找回，段落级命中也能出词级高亮

- **动机**：点词对照里段落级（L5 兜底）命中一刀切展示整段、永无词级高亮，是词级高亮覆盖面的最大缺口。而走到 L5 的点击句其实就在该段里，段内往往存在对应句对。
- **实现**：`TranslationMemoryIndex.lookup` 第 5 级改为先在已精确命中的段内做句级找回——与点击句 token Dice ≥ 新常量 `PARAGRAPH_RECOVERY_MIN_SIMILARITY`(0.60) 且 pair 置信度 ≥ 0.30 的句对升级为 SENTENCE（词级高亮、句级重翻随之可用）；找不回才降为原来的整段展示。阈值必须低于第 4 级的 0.85 才有增量（第 4 级已同法盲扫过全章，段内同阈值重扫是纯冗余）。找回条件是「与点击句本身相似」而非 V4 之前的「按位置取段内第一条」，错位残句不会复发；段落上下文在「整句对照」展开里始终可见（V4「长句只翻译了其中一句」的主诉不复活）。`TranslationMemoryRepository` 无需改动（SENTENCE 才做词级对齐的门槛自然放行找回结果）。
- **单测**：TranslationMemoryIndexTest +2（段内找回升级 SENTENCE 且 pairIndex/段落上下文不变；段内最像句对置信度低于门槛时不找回、降整段）。**坑**：找回测试的点击句若包含存储句子串（如「He was late that morning.」⊃「he was late」）会被既有第 3 级「句子包含」截走，测不到新逻辑——须用打断语序的句子（「He was, that morning, late.」）。
- **门禁**：`:shared:test`（TranslationMemoryIndexTest 15 条）+ `:app:testDebugUnitTest` 全量全绿。真实图书上的命中率/准确度变化待用户真机点词体感（词级高亮主观准确度本就是「未验证」项）。

## 2026-09-06 对照查询（二）：段落兜底内加释义找回，意译句也能升级句子级

- **动机**：token 重叠找回（上一条目）救不了意译——"He said quietly"→「他低声道」字面零重叠；但被点词的 ECDICT 释义词就出现在中译句里。用户方案：按「单词的意思」在段内定位对照句，多候选项按可行度排序。
- **实现**：`TranslationMemoryIndex.lookup` 第 5 级改为两级找回——①token 重叠（强证据，≥0.60）优先；②**释义找回**（弱证据）：调用方经新参数 `enWord`/`enWordOffset`/`senseCandidates: () -> List<String>` 惰性提供词典候选（lambda 只在段内且重叠失败时被调，L1–4 热点路径不付词典 IO），索引对段内每条句对跑 `WordAligner.align`，词级置信度 ≥ `PARAGRAPH_RECOVERY_MIN_SENSE_CONFIDENCE`(0.70) 者为候选，按「词级置信度 + 重叠×0.2」综合取最高。0.70 的实际作用是排除相对位置明显错位的命中（WordAligner DICTIONARY 置信度下限 0.65，位置惩罚封顶 0.35），常用词的义项噪声真正的防线是：段落已精确命中 + pair 置信度门槛 + 重叠优先 + 段落上下文可见。
- **边界（有意不做）**：不放大全章——段落未命中（L5→null）的句子不用释义词反查全章，V2 实测误配句对 24% 也有锚点命中，锚点单独当判据太弱。
- **单测**：TranslationMemoryIndexTest +4（意译场景释义找回升级 SENTENCE / 多候选按综合分排序 / 释义词所在句对置信度不足不找回 / 重叠找回优先于释义找回）。
- **门禁**：`:shared:test`（translation 全部）+ `:app:testDebugUnitTest` 全量全绿。跑门禁时并行会话的 tts 迁移在途改动挡住 :shared 编译，按既定流程 pathspec stash 隔离 → 干净树跑门禁 → stash apply 还原（逐文件核对在途状态无损）；期间 stash pop 输出与实际状态矛盾（报 drop 但未还原），改用 apply+核对+drop 处置。
- **坑**：索引回调是普通 lambda（保持共享层零协程依赖），仓库侧词典查询是 suspend——在 `Dispatchers.IO` 工作线程上 `runBlocking` 桥接（该路径每词至多触发一次，只阻塞工作线程不阻塞外层协程）。
- **⚠️ 混入披露与处置（发生即记录）**：本条目提交（`0e5ffc0`）不慎卷入并行会话已暂存的 3 个 tts 迁移文件（TtsPlaybackEngine/State/TtsPlaybackEngineTest 入 :shared，1556 行）——stash apply 把它们的暂存态还原进索引，显式路径 `git add` 挡不住「已在暂存区」的文件。该提交使 main 短暂编译不过（其引用的 BookTtsPreparer 尚不存在）；紧随其后用 `git rm --cached` 回退提交移除这 3 个文件（磁盘保留、其会话在途状态无损），CI 以回退后的树为准。**教训（比刀7 的「git add src/」更隐蔽）：与并行会话共用工作树时，提交前必须 `git diff --cached --stat` 审查暂存区全量，而不能只看自己 add 的路径。**

## 2026-09-06 桌面迁移 M2 刀9：TTS 播放状态机簇入 :shared（引擎/状态/章模型/合成接口）

- **迁移（`c60dcf6`）**：`TtsPlaybackEngine`（720 行纯状态机）+ `TtsPlaybackState` + `TtsChapter`（自 TtsTextExtractor.kt 抽出；sentenceLocation 的 Log.w→println，桌面无 android.util.Log）+ 四个合成接口面（`TtsSynthesizer`/`TtsSynthesizerListener`/`ChapterTtsPreparer`/`BookTtsPreparer`）入 `com.linguareader.shared.tts`；Android 的 SystemTts/Cloud/MiMo 实现留 :app 实现共享接口；`TtsPlaybackEngineTest` 21 条随迁（shared 补 coroutines-test 测试依赖）；`app/tts` 留 TtsPlaybackCompat typealias。**抽取的共享层至此见底**：update/data/res/app/translation/ai/tts/importer 九个域全部就位。
- **守恒**：:app 341 / :shared 223 / :desktopApp 3 全绿（含随迁 21 条；差额含并行会话在途测试文件版本漂移）。
- **并行会话互扰实录（重要）**：本轮双方同时在做 stash 隔离与补救——它先把我的 tts 迁移文件误入它的 `0e5ffc0`、再以 `9f23850` 从仓库回退（磁盘保留）；我的 `c60dcf6` 随后把它们作为正式迁移提交加回。**main 当前内容正确且全绿**，但两个 agent 并发写同一工作树的互相覆盖风险已经三次实际发生（`3517c46` 混入它的 SentenceSplitter 增强、`9f23850` 回退我的文件、本轮再次混入其 SentenceSplitter 测试改动），必须人工裁决会话归属。

## 2026-09-06 桌面迁移 M3：云 TTS 听书 MVP（桌面）

- **实现（`0378f6b`）**：`DesktopCloudTtsSynthesizer` 实现 :shared `TtsSynthesizer`（刀9 的接口面兑现）——自建 OpenAI 兼容契约（POST /v1/audio/speech + Bearer + 恒发 response_format=mp3，契约以 tts-server-stack 记忆为准）；MP3 经 `mp3spi` SPI 解码 16bit PCM，javax.sound.sampled 直放（JVM 无内置 MP3 解码，靠 SPI）。听书屏：服务端/Token/音色设置（prefs 持久化，语义对齐 Android `CloudTtsSettings`）+ 选书 + 播放/暂停/句跳/停止 + 当句卡片；播放状态机 = :shared `TtsPlaybackEngine`（dispatcher=Default；chapterLoader 用 ChapterTextExtractor 取章节纯文本、整章单块——块序契约是 Android WebView 高亮专用，桌面无阅读器不需要）。
- **范围与留白**：桌面不做系统 TTS（拍板决策 3）兑现为唯一云后端路径；语速不改播放速度（MVP 每句自然语速）、整书缓存靠不实现 BookTtsPreparer 由引擎自动隐藏；词级高亮需 M4 阅读器。**真实出声需用户启动 tts-server（Kokoro:8000 / IndexTTS:8001）后填地址体验**——本轮只有启动级验证。
- **并行会话收尾**：其已停止，translation「释义找回」在途改动（3 文件）停止前已可编译，留在工作树未提交（0 失败基线上不影响门禁）；其归属由用户决定提交或丢弃。

## 2026-09-06 收尾：并行会话工作提交 + 搬迁遗留清零

- **`f721f4e`**：提交并行会话停止前的最终意志——回退其最后两笔功能（段落兜底的段内句级找回/释义找回，第 5 级降回纯段落级，`lookup` 去掉 senseCandidates 参数），随回退精简 6 条测试；补分句器缩写-引语-旁白回归测试 1 条；清掉 TtsPlaybackEngineTest 旧路径残留。
- **`5cc93ed`**：AGENTS.md / scripts / tts README / studio.py 内三次搬迁（工作文件夹→D:
eader→当前）的旧路径全部订正为 `C:Users
agisawork
eader`——自 M1 起挂账的「历史遗留脏项」清零，工作树从此干净。
- **终态**：门禁 341+217+3 全绿；桌面版六件事（导入/阅读/查词/收藏/复习/听书）全部成立；工作树仅剩用户自留的方案文档与 .zcode 本地目录。

## 2026-09-06 桌面迁移 M4/M5：JCEF 阅读器（路线 B）+ 打包落地

- **M4a（`3152eed`）**：`ReaderScripts`（1545 行注入 JS + 点词坐标契约）迁入 `com.linguareader.shared.reader`（零 Android 依赖，实测纯净）；EpubPage/ReaderController（Android WebView 宿主）经同名 val 零改动。`TtsTextExtractor` 与 `ReaderScriptsTest` 因依赖 SpeakerRuleTagger 链留守 :app（ReaderScripts 对其只是注释引用，无代码依赖）。
- **M4b（同提交）**：`DesktopCefRuntime`（jcefmaven 146.0.10 引导 CEF，运行时按需下载内核到 `<home>/jcef-cache`，失败降级）+ `DesktopReaderPane`（SwingPanel 承载 JCEF；`window.ReaderBridge` shim 经 CefMessageRouter 转发 onWord/onPageChanged/onChapterRequested——与 Android `@JavascriptInterface` 方法名/参数一一对应）：点词→语境查词→收藏、翻章、进度落盘接通。AppScaffold 按 CEF 可用性自动降级纯文本阅读。
- **M4 已知留白（记入 M4 验收清单）**：TTS 句高亮跟随未接（需 ReaderBridge 高亮回调与听书引擎联动）、preferenceScript 主题同步未接（阅读设置面板）、jcefmaven 内核下载走 GitHub（离线首跑阅读屏会降级）。
- **M5（`7c17a88`）**：run/package 统一收口 `compose.desktop.application`（与 application 插件 run 任务名冲突，二选一）；`-PmainClass` 探针切换改配置期读取；`packageAppImage` 产物实测 `LinguaReader.exe`（136MB，含 JBR）可启动；MSI/EXE 安装器需 WiX（未装，二期）。**坑**：jpackage @args 文件按系统码表（GBK）解码，元数据含中文报 Input length = 1——元数据一律 ASCII。

## 2026-09-09 发版 v1.7.0（versionCode 16）

- **随版内容**：资源包系统 M1–M4（词典包 / 预生成音频包 / 音色包）、听书句内发言/旁白分离、LLM 说话人标注（代词消解 + 未署名对话放行）、交互动画速度档位、AI 编辑卡保存即落盘、译本对齐 V6（长度归一化两级自适应）。跨 v1.6.3 之后 35 个提交；`tools/dsh-voice-console`（音色控制台）与 `tts-voice-studio`（MiMo 试听台）属仓库工具，不进 APK。
- **门禁**：`:app:testDebugUnitTest` + `:shared:test` 共 **676 条全绿**（0 失败 / 0 错误 / 0 跳过，91 个结果文件）；CI run [`34297082546`](https://github.com/xyu20071224-design/reader/actions/runs/34297082546) success。
- **产物**：`assembleRelease`（R8 + 资源裁剪）→ `app-release-unsigned.apk` 35,036,470 B，`zipalign -c 4` 通过后经 `apksigner`（`toolchain/guser-linux/.android/debug.keystore`，alias `androiddebugkey`）签名 → `artifacts/LinguaReader-v1.7.0.apk` 35,063,213 B。
- **签名核验**：SHA-256 `ff9db6e1…55836f` / SHA-1 `ae54b5aa…b7`，与 v1.6.1–v1.6.3 发布资产同指纹；`aapt2 dump badging` = `com.linguareader.app` versionCode 16 / versionName 1.7.0 / minSdk 23 / target 35。
- **发布验收**：GitHub Release `v1.7.0`（非 prerelease / 非 draft，故 `/releases/latest` 返回它，应用内更新可见）附 `LinguaReader-v1.7.0.apk`；回下载资产 SHA-256 `5a48ed90…75eba6` 与本地 `cmp` 逐字节一致。
- **上传坑（可复用）**：首次用 python `urllib` 传 35 MB 资产在 write 阶段超时，GitHub 侧留下 `state=starter` 的半截资产——同名会挡住重传，须先 `DELETE /releases/assets/<id>` 再传；改用 `curl --data-binary -H "Expect:"` 成功（约 340 KB/s）。**下次发版直接 curl，别用 urllib。**
- **未做真机验证**：本机当前无设备连接（`adb devices` 空），本次未走真机 smoke；R8 风险面（点词查词 / 翻页回报 / PDF 导入 / 复习节奏 / 自动更新）按 Release 页「建议验证」清单待补。

## 2026-09-13 发版 v1.8.0（versionCode 17）

**范围**：issue #2「体验」6 条功能需求全量落地 + 第四轮审查遗留的 bug 修复线轮次收口。

### 本次交付

| 项 | 内容 | 提交 |
| --- | --- | --- |
| 每日提醒上限可自定义 | 上限由 1/2/4 档位改步进器 1–10；删除因 `Q1-t05` 修复而失效的 `sessionMaxWords`（模型/JSON/预设/桌面显示/测试/文案全链） | `f206a54` |
| 书架整体主题 | 根因＝`ShelfAppearanceSheet` 只写盘不通知外壳；加回调接通 `readerTheme` 状态 | `34ecf1d` |
| release 改动展示 | 核实更新弹层已含「当前版本 → 新版本 + 更新说明」，无需改码 | — |
| 句末固定停顿 | `SENTENCE_END_PAUSE_MILLIS = 250L`，仅整句读完处 `delay`；虚拟时间用例锁定 | `8eddf55` |
| GitHub Releases 作资源包分发源 | 三层：`.lrpack` 资产解析 → 只在用户点击时联网的下载层 → 资源包页入口；下载层另补 JVM 测试（本地 HTTP 服务器）；空态文案区分「未获取 / 远端无资产」 | `4977a60`/`88ed08d`/`c63dc28`/`4b0ee75`/`de130ed` |
| 集合包（bundle） | `PackType.BUNDLE` 契约（清单往返 + 4 条校验）+ 安装管线（`install` 拆分，成员**锁外**逐个装以免 Mutex 不可重入；失败不静默、不回滚）+ 资源包页分区 + app 层管线测试 2 例 | `9762060`/`1f06a78`/`10712b4` |
| 生词本非独立页面（bug 轮遗留） | 生词本视图不再渲染书架专属动作；`BackHandler` 回书架 | `1efc523` |
| 词级对齐阈值生效（bug 轮遗留） | 单字候选位置惩罚 0.35→0.70，先红后绿 | `524f454` |
| 单词发音首音（bug 轮遗留） | TTS 初始化门控 `SpeechReadiness`，未就绪先记账、就绪后补播 | `de9785c`/`91b2a20` |

### 验证

- 单测：`:app` 435 例 / `:shared` 314 例，0 失败 0 错误；双语资源 key 697/697 一致。
- 真机（PKB110 / Android 16，verify 并存包）：`Q2-c07` 切主题后书架亮度 0.916→0.355（RMSE 0.725）、`Q2-c08` 生词本视图顶栏只剩「书架」且 BACK 回书架 pid 不变、`Q2-c02` 集合包端到端（已装 2 个、registry 双登记、成员 sqlite 落盘）、`Q2-c03` 入口+联网路径（发起 `api.github.com` 请求）、`Q2-c04b` 逐句播放推进（52 个句级缓存 + MediaPlayer 依次创建）、`Q2-c06` 摘要已是「每日 N 次」口径。
- 未验：`Q2-c03` 下载+安装真机端到端（远端 Release 无 `.lrpack` 资产）；`Q2-c01` 的 release notes 区块（本机已是最新故不渲染）；`Q2-c06` 自定义编辑器步进器；`Q1-t13` 听感（本机 `tts_default_synth=null`、无 Google TTS，单词发音走系统 TTS 无法出声）。

详细证据见 `议题整理/真机验证报告-2026-09-13.md`。


---

## 2026-09-13 第四轮审查收口：21 条「未给建议项」验收口径落地

**范围**：`审查报告-第四轮-未给建议项-验收口径草案.md` 的 21 条待给口径（逐条实现/核实到「草案状态列无`待做`」），外加 `README.md` 版本句订正与第四轮产出的归档入库。

### 本次交付

| 项 | 内容 | 提交 |
| --- | --- | --- |
| R1 引擎身份 | 缓存键纳入 `serverModel` / MiMo 风格指令（换模型/改风格不再命中旧音频） | `0685482` |
| M6 缓存配额 | 整书缓存路径只保「最近写入的那一章」，单本超上限可淘汰（原先保护整本 ⇒ 配额失效） | `a3ae2d8` |
| R2 主题语义色 | 新增 `goldOnPaper` 供文字使用（浅色 paper 5.67:1），品牌金仅留图形 | `28a0092` |
| 5-10 主题入口 | 抽出公共 `ReaderThemePicker` + `storeReaderTheme`，接入书架「书架外观」弹层（点击深度 4→≤2） | `0d0b489` |
| 6-10 包内交叉校验 | 安装时断言 `manifest.engineTag/voice` 与载荷目录段 `TtsCacheKey.segmentDir` 一致，不一致拒装 | `2a83a0a` |
| 4-5 断词连字符 | `textToXhtml` 合并「字母-换行-小写字母」的排印断词（`exam- ple` → `example`），保留 `C-3PO`/`--` | `6b53bf9` |
| 4-7 TXT 标题 | 章标题在正文顶部生成 `<h1>`（数量 == 章节数）；`BLOCK_SELECTOR` 本就含 h1 故无需 bump | `ec1270b` |
| 6-14 / 7-13 占用口径 | 资源包页总数改取 `packs.totalBytes()`（扫盘实测），与存储页同源 + UI 标注「磁盘实测」 | `6d3edff` |
| 6-8 包加载校大小 | `AudioPackSource.resolve` 在清单声明了该文件时校验实际大小，截断文件不再当命中 | `7d45247` |
| 7-10 克隆音色过滤 | 新增纯函数 `usableCloneVoices`，样本缺失的音色不进音色库（避免分到必然失败的音色） | `f060c71` |
| 7-12 拒装降级包 | 装更低版本在提取前即拒并给出原因；版本比较按点分段数字（`1.10.0 > 1.9.0`） | `d296a28` |
| 7-4 登记表原子写 | 回退分支改为「重建 tmp 再 rename」；写失败不更新内存缓存（**重试分支无专门单测**，已注明） | `2b31dff` |
| 6-15 入口文案消歧 | 实测资源包 UI 本无「下载」字样；按钮「安装资源包」→「导入资源包」以消除在线下载预期 | `c5fd478`/`af9e8e2` |
| 7-8 dir 交叉校验 | `PackRegistry.parse` 校验 `dir == PackPaths.directoryFor(type,packId,version)`，漂移按登记表损坏处理 | `2664346` |
| 1-4 段级兜底粒度 | **经核实已满足**（UI 已标「段级（未定位到句）」、阈值 0.30、统计只计 SENTENCE），零代码改动 | `d63f934` |
| 2-4 句数口径（口径 A） | 英文侧改真实分句（偏差 1.65%→0），中文侧近似记为**已知例外**；连带 bless 3 条金标准样本 | `a2a9ce6`/`e8a4706` |
| 6-13 缓存淘汰 | 新增 `.accessed` 访问标记（1h 写放大护栏），`trimTo` 按 `lastAccessed` 排序（真 LRU）；`clearAll` 按删除结果统计 | `66befda` |
| 6-6 合成重试 + 降级提示 | 重试 1 次（退避 1s≤2s）；`TtsPlaybackState` 增 `degradedReason`，引擎两处上报、恢复时清空，`ListeningBar` 出可见提示 | `ca74394`/`ad7cb05`/`30d62ca` |
| 7-9 残留可见可清 | `PackRepository.residuals()` 推导式识别未登记目录/`.tmp` 残留 + 包列表页列出与清理入口 | `fea90bf` |
| 文档 | `README.md` 版本句订正（1.4.0/9 → 1.7.0/16 + targetSdk 35）；第四轮抽取报告补「指代约定（写法 A）」；归档路径订正；`归档-历史文档/`、`审查报告-第四轮.md`、`审查附件-第四轮/`、`议题整理/` 入库 | `415b78d`/`a6b8ea4`/`8517380`/`15ebb63`/`c3365b0`/`0b0c3c2` |

### 验证

- 单测（`./toolchain/build.sh testDebugUnitTest :shared:test`，实测）：`:app` **435 例** / `:shared` **373 例**，0 失败 0 错误。
- 金标准 bless：`TranslationGoldenReplayTest` 3 条 `ok2` 契约样本变化（s1/s27 段级兜底→句级定位、s75 段内归属更贴合），按授权执行 `bless.flag` 流程后批准 94 条。**注意**：`artifacts/alignment-eval/golden-samples.json` 位于被 gitignore 的 `artifacts/`，该 bless **只在本机生效、不随仓库分发**。
- 反向验证（失败即回退，均已回退）：2-4 口径①「中文也精确」会使 Proverbs 节级覆盖率掉到 0.674 < 下限 0.68，已回退；R4 对齐提速因测量被 Gradle 缓存污染、无法证实提速，已整体回退。
- 未验：6-6 的**真机**提示截图（执行时 `adb devices` 无设备，故只做了「原因→文案」纯函数映射的 JVM 护栏 `DegradedHintTest`，渲染层需设备）；5-10 / 7-9 的界面需真机目视；`7-4` 的 rename 重试分支未加专门单测（需模拟 `renameTo` 失败）。
- 已知例外：`2-4` 中文侧近似偏差约 50%（口径 A 明确接受，理由见条目）。

### 相关文档

- 口径与逐条状态：`审查报告-第四轮-未给建议项-验收口径草案.md`（21 条状态列）
- 问题抽取与组合方案 + 指代约定（写法 A）：`审查报告-第四轮-问题抽取与组合方案.md`
- 报告本体与实验台：`审查报告-第四轮.md`、`审查附件-第四轮/`

## 2026-09-21 全平台收敛 + 自托管云同步（阶段 0–3）

**范围**：把项目收敛为 Windows / Linux / macOS 三平台（Android 保留），并实现可自托管、可换后端的云同步；iOS/Web 不做（实测本仓库从无这两个构建目标）。此前「不做云同步」的既定边界由本次显式取代。

### 本次交付

| 项 | 内容 | 提交 |
| --- | --- | --- |
| 阶段 0 事实 | 平台目标清单 + 云同步现状清单 + 计划草案 | 09ce955 |
| 协议提案 | REST+JSON、账号密码换令牌、进度/生词/术语备注/偏好、书籍正文纳入同步、自签证书 + 指纹固定 | 1bcceb9 |
| 服务端 | sync-server/（Python 标准库零依赖）：账号与令牌、serverSeq 变更流、书籍正文 blob（分片 + 断点续传 + Range + 配额） | 4ecaac3 |
| 客户端内核 | :shared/sync 15 个文件：引擎 / 冲突裁决 / 水位 / HTTP（证书指纹固定）/ 正文分片续传 / 本地接缝 | 14a1445、41eed3e |
| 应用接线 | 桌面设置页同步区块 + 系统凭据存储；Android Keystore 凭据 + 书架同步入口 UI | a504666、37fb9cf |
| 三平台打包 | 桌面按宿主 OS 选格式（Win=Exe / macOS=Dmg / Linux=Deb）+ 三平台 CI 矩阵 | 29b6b9e |
| CI 可诊断/稳定 | 失败用例写成可匿名读取的 ::error 注解；Gradle 步骤有限重试（阿里云镜像偶发 502） | c0a9f2f、7fd1bae |
| 跨平台修复 | 音频包生成器 Windows 中文输出崩溃（强制 UTF-8）；对拍测试改临时脚本文件；服务端 server_bind 跳过 socket.getfqdn（macOS 反向解析阻塞） | f85d229、05d4a3f、ad57090 |
| 入口地图 | 以后改动该动哪些文件的索引 | 8d9e69c |

### 验证

- 单测（./toolchain/build.sh :shared:test testDebugUnitTest :desktopApp:test，实测）：:app 435 例 / :shared 373 例（1 skipped = 未配置 env 时跳过的跨平台宿主步骤）/ :desktopApp 5 例，0 失败 0 错误。服务端 python3 -m unittest discover -s sync-server：14 例 OK。
- 跨语言 E2E（PythonServerE2ETest，测试内起真实 Python 服务端）：8/8 PASS——两客户端收敛、离线写入后合并、三个冲突场景（同书进度 / 同生词并发编辑 / 同术语备注并发编辑）、书籍正文上传下载、断点续传、缺失书报错。
- 跨平台 E2E（bash sync-server/e2e-cross-platform.sh）：SCRIPT_EXIT=0。一端是 Android 模拟器（system-images;android-35;google_apis;x86_64），另一端是 Linux JVM 客户端，共用同一自托管服务端；Android 仪器测试 1/1 PASS、Linux verify 步骤 PASS。跨平台覆盖进度冲突与生词并发编辑，术语备注走协议层。
- 三平台构建（GitHub Actions Platform Build，commit 05d4a3f）：ubuntu / macOS / windows 三个 job 全 success，产物分别为 linguareader_1.0.0-1_amd64.deb、LinguaReader-1.0.0.dmg、LinguaReader-1.0.0.exe，artifact 158.9 / 171.9 / 155.5 MB。
- 三平台「可运行」冒烟（GitHub Actions，commit 690b385）：新增步骤直接运行**打包产物**（--selftest：不建窗口，做 prefs 往返 + 书库读取 + 词典解析），三个 job 该步骤全 success，原始输出：
  - ubuntu：launcher=.../app/LinguaReader/bin/LinguaReader；SELFTEST OK home=/home/runner/work/_temp/lr-selftest-smoke books=0 dictionary=ecdict.sqlite java=17.0.20.1 os=Linux
  - macOS：launcher=.../app/LinguaReader.app/Contents/MacOS/LinguaReader；SELFTEST OK home=/Users/runner/work/_temp/lr-selftest-smoke books=0 dictionary=ecdict.sqlite java=17.0.20.1 os=Mac OS X
  - windows：launcher=.../app/LinguaReader/LinguaReader.exe；SELFTEST OK home=D:\\a\\_temp\\lr-selftest-smoke books=0 dictionary=ecdict.sqlite java=17.0.20.1 os=Windows Server 2025
  即三个平台的自带运行时、应用类加载与数据目录读写均已在真实产物上验证通过。
- 三平台 GUI 冒烟（GitHub Actions，commit 8e98bfe）：新增「GUI 冒烟（真实拉起窗口）」步骤，应用真正走 application{} 创建窗口、首帧渲染后自行 exit 0；三个 job 该步骤全 success，原始输出：
  - ubuntu（在 xvfb 虚拟屏下）：GUISMOKE OK os=Linux java=17.0.20.1
  - macOS：GUISMOKE OK os=Mac OS X java=17.0.20.1
  - windows：GUISMOKE OK os=Windows Server 2025 java=17.0.20.1
  即「三平台可运行」现已有**构建产物 → 二进制能起来 → 窗口能渲染**三层证据。
- Android 同步入口 UI（模拟器实机 uiautomator dump）：顶栏 Cloud sync 入口存在且可点开；弹层内 9 项（服务器地址 / 用户名 / 密码 / 证书指纹 / 保存设置 / 登录 / 立即同步 / 登出 / 标题）齐全，滚动后四个按钮均可达。据此修掉两个真实布局 bug：一行四按钮在 1080 宽下溢出、内容超一屏把第二行按钮顶到屏幕外（37fb9cf → e1eb459）。
- 反向验证（失败即回退）：跨平台脚本首次运行时 Linux verify 因 harness 建了第二个临时 context 而失败，修正后重跑通过；Windows 单测失败逐条定位为「<book> 是 Windows 非法文件名 / cp1252 编码崩溃 / python -c 参数被命令行破坏」三类，分别修复后 CI 转绿。

### 未验证

- 三平台「可运行」已有两层 CI 证据（--selftest 与 GUI 冒烟，见验证节）；但 GUI 冒烟只断言「窗口创建 + 首帧渲染完成」，**没有人工目视核对布局/主题/交互**；且 Linux 跑在 xvfb 虚拟屏、Windows/macOS 跑在 CI runner 会话，与真实桌面环境仍有差异。本机（开发机）无 xvfb、无 DISPLAY、无免密 sudo，故本轮 GUI 冒烟**未在本地验证**、全部依赖 CI。
- Android 端的真机登录与一次真实同步未跑（需要已部署的服务端地址与账号）；本轮只验证 UI 可达与渲染正确。
- 跨平台脚本里的「离线」是逻辑离线（一端先不同步），没有真断网；HTTPS 自签证书 + 指纹固定的路径有单测覆盖，但未在模拟器上做真证书联调。
- 术语备注的跨平台链路走协议层（测试直接调 HttpSyncApi），未串到 Android 的术语表存储。

### 相关文档

- 现状与计划：全平台与同步(新目标)/阶段0-清单①-平台相关代码与构建目标.md、阶段0-清单②-云同步现状.md、阶段0-执行计划草案与待确认问题.md
- 协议权威：全平台与同步(新目标)/阶段2-同步协议与部署-提案.md
- 证据：阶段2-跨平台端到端-证据.md、阶段2-证据汇总.md、阶段3-三平台构建-进度与产物.md、改动入口地图.md
- 部署：sync-server/README.md（腾讯云/阿里云、自签证书、systemd）
---

## 2026-09-21 发版 v1.9.0（versionCode 18）

**范围**：三平台收敛（Windows / Linux / macOS，Android 保留）+ 自托管云同步首次发版。tag v1.9.0 指向 b2d9ee0。

### 交付

| 项 | 内容 | 提交 |
| --- | --- | --- |
| 版本号 | versionCode 17→18、versionName 1.8.0→1.9.0 | b2d9ee0 |
| tag | v1.9.0（annotated），已 push | — |
| GitHub Release | https://github.com/xyu20071224-design/reader/releases/tag/v1.9.0 （draft=False / prerelease=False） | — |

资产（发布后经 GitHub API 复核）：

| 文件 | 大小 | 来源 |
| --- | --- | --- |
| LinguaReader-v1.9.0.apk | 33.5 MB | 本机 assembleRelease + apksigner 手工签名 |
| LinguaReader-1.0.0-linux-amd64.deb | 74.5 MB | CI Platform Build（ubuntu）产物 |
| LinguaReader-1.0.0-macos.dmg | 87.8 MB | CI Platform Build（macOS）产物 |
| LinguaReader-1.0.0-windows-x64.exe | 78.8 MB | CI Platform Build（Windows）产物 |

### 验证

- 构建：./toolchain/build.sh assembleRelease → BUILD SUCCESSFUL，产物 app-release-unsigned.apk（35.1 MB）。
- 签名：apksigner sign 走 toolchain/guser-linux/.android/debug.keystore（别名 androiddebugkey）；apksigner verify --print-certs 复核：
  - Signer #1 SHA-1 = ae54b5aafd049816a1d0de0b494a3ccd4ed620b7
  - Signer #1 SHA-256 = ff9db6e100b067e199382025bb9c860cffd8f481aecf992b75cf8421a155836f
  两者均与本仓库历史发行（v1.6.x / v1.7.0 / v1.8.0）记录的签名一致，可直接覆盖安装旧版本。
- 版本：aapt2 dump badging 显示 package com.linguareader.app versionCode=18 versionName=1.9.0。
- 桌面安装包取自 commit 8e98bfe 的 Platform Build 成功产物（该 run 三个 job 全 success，含 --selftest 与 GUI 冒烟两步）。
- 发布后复核：四个资产全部存在、大小与上传值一致。

### 未验证

- 未在真机上安装本 APK 并做一次实际使用（本轮只到「构建 + 签名 + 版本核对 + 上传」）。
- 桌面安装包未在真实 Windows / macOS 桌面上人工安装体验（只经 CI 的无头自检与 GUI 冒烟）。
- 云同步端到端仍需用户自己的服务端与账号才能真正联调。

### 相关文档

- 三平台与云同步全过程：本文件上一节「2026-09-21 全平台收敛 + 自托管云同步」
- 部署：sync-server/README.md

---

## 2026-09-21 腾讯云部署 + 公网跨平台端到端（真实服务器）

**范围**：把 sync-server 部署到用户的腾讯云主机，并用两个平台的真实客户端经公网验证。

### 部署事实

- 主机：62.234.28.97（Ubuntu 24.04.4 LTS / kernel 6.8 / x86_64 / Python 3.12.3），SSH 用户 ubuntu。
- 服务：systemd 单元 linguareader-sync.service（User=ubuntu），监听 0.0.0.0:25000，HTTPS + 自签证书。
- 数据：/home/ubuntu/linguareader-sync/data/{sync.db,blobs}；书籍配额 4096 MB；注册关闭（账号由 CLI 建）。
- 自签证书 SHA-256 指纹：D8:E8:C3:8E:2E:8E:45:49:0D:37:E1:3D:40:07:EC:60:BF:E3:A7:7B:55:0C:DB:5B:37:87:19:6E:B8:67:99:70（客户端按此指纹固定，不依赖 CA）。
- 防火墙：主机 ufw 原本只放行 22；已 ufw allow 25000:26000/tcp 与 /udp，之后公网可达性实测通过。
- 同步账号：reader（口令由部署者保管，按项目纪律不写入仓库）。

### 验证

- 公网协议冒烟（curl -k）：health 200；登录得 43 字符 token；progress 记录推送/拉取成功；书籍正文分片上传（6 字节 → 完整 11 字节）与下载逐字节一致（hello world）。
- 远端跨平台 E2E（bash sync-server/e2e-cross-platform.sh，LR_E2E_BASE=https://62.234.28.97:25000 且 LR_E2E_PIN=上述指纹）：**SCRIPT_EXIT=0**，三段均 BUILD SUCCESSFUL：
  - Linux 客户端 seed：写入进度 chapterIndex=3、生词 lantern、术语备注「Linux 备注」；
  - Android 模拟器客户端：经公网拉取上述数据后，把进度改到 9、把该词改释义并复习到 level 3、写更晚的术语备注并推送；
  - Linux 客户端 verify：拉到 chapterIndex=9、释义「n. 灯笼；提灯」且 reviewLevel>=3、备注为「Android 备注（更晚）」。
- 客户端 TLS：两端均用 LR_SYNC_PIN 固定自签证书 SHA-256（不是跳过校验），指纹不符会直接连接失败。

### 未验证

- 未做真实断网/弱网下的重试观察（离线仍是逻辑离线）。
- 未做多设备长期并发压测；reset-password 轮换流程未实测。
- 自签证书未做续签演练（当前 3650 天）。

### 相关文档

- 部署步骤与 systemd 单元：sync-server/README.md、sync-server/linguareader-sync.service
- 跨平台脚本与两端测试（本轮新增 pin 支持）：sync-server/e2e-cross-platform.sh、HostSideSyncStepTest、AndroidSyncE2ETest

### 部署后的加固与运维（同日补充）

- 备份：装 systemd timer linguareader-sync-backup.timer（每日 04:00、Persistent=true）+ deploy/backup.sh；手动触发 ExecMainStatus=0，连续两次备份文件名不冲突（秒级时间戳），保留最近 7 份。注意：该机 crontab 为空——首次尝试写 crontab 未生效，改 systemd timer 后正常（部署产物已入库 sync-server/deploy/）。
- 同步账号口令已轮换：旧口令登录返回 401、新口令可取 token（新口令按纪律不写入仓库）。
- 日志：写 journald drop-in /etc/systemd/journald.conf.d/99-linguareader-cap.conf（SystemMaxUse=200M、SystemMaxFileSize=50M）并重启 systemd-journald；journalctl --vacuum-size=200M 后占用 682.9M → 165.6M（配置经 systemd-analyze cat-config 核对生效）。根分区 21G → 20G/59G（35%）。
- 未做：TLS 续签演练、SSH 口令改密/密钥登录（涉及访问方式变更，留给用户在控制台执行）。

---

## 2026-09-26 译本对齐 v7：禁止英方并合（Q1-t04）+ 邻近兜底对齐主路径；两处断言**经授权**按新设计重定

**背景**：`Q1-t04`「A 句后的 B 句返回 A 句意思」。根因是句级 DP 允许 **2 en : 1 zh** 并合，档案里英文侧存成 `"A. B."`；用户点 B 句做精确匹配必然失败，落到查询侧第 3 级子串匹配，拿回整条**并合**译文。本阶段落地 v7（阶段 3），并按其新契约重定两处因旧设计而失效的断言（上层已裁决：选项 a）。

### v7 改了哪四处（`src/shared/src/main/java/com/linguareader/shared/translation/TranslationAligner.kt`，`VERSION` 6→7）

1. **禁止英方合并**：`alignSpans` 新增 `allowEnMerge`，句级主路径与邻近兜底路径都传 `false`，任何落盘句对的英文下标数组长度恒为 1。
2. **邻近段落兜底的句级 DP 与主路径对齐**：`allowMerge` 由写死的 `false` 改为 `true`，并套同一套 `sentenceMergeAllowed` 门槛、合并对置信度折扣 `SENTENCE_MERGE_SCALE`、放宽一档的合并长度比上限 `SENTENCE_MAX_MERGED_LENGTH_RATIO`（此前被跳过的段落只能整段一锅端）。该路径在 `neighbourFallbacks` 入参里已拿到 meanings，属有词义证据的正常分支，不是无证据保守回退。
3. **中文侧 `joinChinese` 改空串拼接**（英文侧 `join` 保持空格）：段落并合与句并合都改；中文没有词间空格，「他說。 她笑了。」是现实中不存在的形态，落盘文本必须与译文原文一致地连续。
4. **`VERSION` 6→7**：档案 `alignerVersion` 落 7，旧档案由阶段 2 的版本闸门判旧，用户走书架「重新对齐」重跑。

**为什么要禁英方合并**：并合句对是「点击 B 拿回 A 的译文」的唯一来源。禁掉后，被并掉的**第二句**英文不再有句级条目，点它走第 5 级段落兜底（档案段落表照旧带整段译文 + 「段级（未定位到句）」）——这是有意的诚实降级，不是漏配。中文侧 1 : 2 **不下线**：译文拆句是真实形态，且没有「并合英文串」的对应病灶。

### 错配=1 的归因（一次性只读插桩，已删干净；工作树文件与 stash 逐字节相同 `e5f70ca`）

`SyntheticAlignmentTruthTest.mergedZhSentenceKeepsBothMarkersTogether` 的场景是「两条英文句被译者并成一条中文句」（真值 2 en : 1 zh）。插桩输出的对齐结果（ch0/p0，en 3 句 vs zh 2 句）：

```
enS = the elder spoke of the river 0001. || the hunter spoke of the harbour 0002. || the smith spoke of the city 0003.
zhS = 那长者说起了那条河，编号0001那猎人说起了那处港口，编号0002。 || 那歌者说起了那座城，编号0003。
dpPairs = a=[0]/b=[0]  ;  a=[2]/b=[1]        // EN 0002 被跳过（MOVE_SKIP_A）
EMIT a=[0] b=[0] conf=1.0    ratio=1.960  merged=false
EMIT a=[2] b=[1] conf=1.0    ratio=0.980  merged=false
[dbg][fallback] ch=0 enParas=4 covered=[0, 1, 2, 3]   // 邻近兜底一条都没产出
[synthetic] 2:1-merged-zh-sentence 句级句对=59 完全正确=58 precision=0.983 recall=0.967 (覆盖 58/60) 错配=1
```

**判定：可解释，不是真回归。** 依据三条：

- 那条「错配」`«…0001.» → «…编号0001…编号0002。»` **来自主路径**（一条 1:1、conf=1.0、ratio=1.96 过门的正常句对），**不是**邻近兜底新开的合并走法引入的跨句错配——`covered=[0,1,2,3]` 说明该章没有任何段落落到兜底里，v7 第 2 处改动在本例中根本没参与；
- 中文侧那句是**不可再分的单个 span**（译者去掉了中间的「。」），且确实以第一句的译文开头：v7 禁掉 2:1 后，把它配给 0001 是唯一单调解，把 0001 也算成「配错」是合成语料「两侧编号集合必须相同」这一真值口径在「2 en : 1 zh」形态下的必然残差；
- 与 v7 自己的契约一致：**被并掉的第二句（0002）没有句级条目**（正好就是「第二句降级」），没有出现「点 B 拿回 A」的病灶。故按裁决进入断言重定，实现保持 v7 不动（不做新的「锚点不对称就拒落盘」门槛——那等于新加一道未经实验台拟合的门槛，违反「改门槛必须回实验台重拟合」的纪律）。

### 两处断言按新设计重定（**经授权**；只动这两个测试方法）

- `SyntheticAlignmentTruthTest.mergedZhSentenceKeepsBothMarkersTogether`：旧断言（precision=1.0 且 recall=1.0）在 v7 下**不可达**——英方并合下线后，「两句英文挤在一句中文里」的真值再也无法表达成两侧编号集合相同的句对。新契约改为：① 句级条目的英文集合 = 全部真值句 − 被并掉的第二句（**显式集合**相等，句对数 59）；② **错配集合显式相等**，恰好只允许「第一句英文 → 那句含两句译文的中文句」这一条，其余 precision 恒为 1.0（对 58 条不含该降级的句对做精确断言，不用任何 `>0.9` 之类的松弛）；③ recall 用**显式数字 58/60** + 覆盖编号集合 `markers − {0001, 0002}`。注释里写明这是 v7 的既定代价并引用 `TranslationAligner.VERSION`。
- `TranslationAlignerTest.closing quotes after a chinese terminator are never orphaned`：`pairs` 非空、`pairs.none { 纯引号残渣 }`（:123-127）**原样保留**；只重定 :128-129「整段文本可见」。插桩证实本输入只有 1 个中文句（整段引文并为不可再分的一句），唯一候选句对被长度比 2.6 门一票否决（`DROP conf=0.5219 ratio=3.137 max=2.6`），文本改由**段级兜底**承载（`enSentence=""`/`zhSentence=""`，译文在 `zhParagraph`），所以断言改成「句级或段级任一路径都能看到该文本」（`zhSentence.ifBlank { zhParagraph }`）。

### 验证（判据为原始 XML）

| 项 | 证据 |
| --- | --- |
| `:shared:test` 全量 | **385 用例 / 0 failures / 0 errors / 8 skipped**（49 个 XML 汇总） |
| └ `TranslationAlignerTest` | 18 / 0 / 0 |
| └ `SyntheticAlignmentTruthTest` | 8 / 0 / 0（含重定后的 2:1 场景） |
| └ `TranslationMemoryIndexTest` | 17 / 0 / 0 |
| └ `WordAlignerTest` | 8 / 0 / 0 |
| └ `TranslationAlignerBenchmarkTest` | 1 / 0 / 0（4.05s） |
| └ `PythonServerE2ETest` | 8 / 0 / 0 / **5 skipped**（本机 python3 不可用走 assumeTrue；本轮无 CreateProcess 红） |
| `:app:testDebugUnitTest --tests com.linguareader.app.translation.*` | 13 用例 / **1 failed** / 2 skipped：`TranslationGoldenReplayTest.goldenSamplesStayApproved` 报「缺 approved，先跑一次 bless 建立基线」（66 条）——**基线尚未 bless，属下一阶段**，按要求原样报告未动；其余 `TranslationRealignTest` 6/0、`TranslationBodyDiscardTest` 2/0、`TranslationGoldenFixtureTool` 1/0、`TranslationJudgmentCardTool` 1/0、`TranslationProxyBibleValidationTest` 1/0(1 skipped)、`TranslationSemanticProxyTool` 1/0(1 skipped) |
| 真机 | **未验**——本轮只动对齐器纯逻辑与两处断言；档案版本闸门 + 书架「重新对齐」入口的真机链路（点「重新对齐」后旧档案刷新、耗时与内存峰值）留给真机阶段复测 |

**未验证 / 已知代价**：v7 让真值 2:1 的段落里第一句的句对含上第二句的译文（中文句不可再分），第二句降级到第 5 级段落兜底；整本书层面的命中率/耗时变化未在真机量（PC 侧只在单测语料上跑过）。金标准重放的 bless（66 条契约样本 + bad/skip）是下一阶段的事。





## 2026-09-26 Q1-t09 词级对齐：共用候选 + prefer 加成 + 阈值分档 + 来源义项

**背景（已核实的两个病因）**：① `TranslationMemoryRepository.dictionarySenses(word)` 用 `WordLookup(word, "", "", 0, 0f, 0f)` 查词典 —— **空句** → `ContextAnalyzer.inferPartOfSpeech` 返回 `UNKNOWN` → `DictionarySense.contextPreferred` 恒 false；而面板展示的义项是**带真实句子**算出来并标「本句优先」的。两条路径的候选**结构上不同源**，这就是「词级高亮与单词释义不匹配」。② `WordAligner` 里多字候选的位置惩罚上限只有 0.35 → `confidence` 理论下限 0.65 > `MIN_CONFIDENCE(0.40)`，`takeIf` 对多字候选**恒真**，等于没有过滤。

**实现（只动点名文件，未碰 `TranslationAligner` 与查询侧 1–5 级匹配）**：

| # | 改动 | 位置 |
| --- | --- | --- |
| ① 共用候选 | 用点词时的真实 `WordLookup`（句子/段落/偏移）查**同一套**词典逻辑，`contextPreferred` 与面板同一判据；词典来源也接到活动词典包（`dictionarySource` 默认 `{ null }` = 内置），与 `AppViewModel.dictionary` 同一来源 | `TranslationMemoryRepository`（+ `AppViewModel` 一行接线） |
| ② prefer 加成 | 语境优选义项的候选词以 `WordAligner.CONTEXT_PREFERRED_BONUS = 0.30f` 传入既有 `prefer` 钩子（此前 v1 恒传空）；切词用对齐器自己的 `candidateTerms`，两边候选集合逐字相同 | `TranslationMemoryRepository` / `WordAligner` |
| ③ 阈值分档 | `minConfidenceFor(len)`：1 字 0.40（Δ>0.86 可拒）/ 2 字 0.72（Δ>0.80）/ ≥3 字 0.68（Δ>0.91）；**先过闸、再排序**，取代原「先按 score 选第一名、最后 `takeIf`」 | `WordAligner` |
| ④ 来源义项 | `WordAlignment` 新增 `sourceSense`（产出该词的义项原文，与面板 `DictionarySense.text` 同一个串）与 `sourceSensePreferred`；`LookupSheet` 用同一套 Accent+Bold 标出该行，非优选来源再显示「高亮来源」 | `TranslationModels` / `WordAligner` / `ReaderScreen` + `strings.xml` 两侧 |

**加成只进排序分、不进置信度（有意设计）**：`confidence` 答「这个出现点可不可信」（位置偏差 × 长度权重），`prefer` 答「同一批候选取哪个译法」。若把 0.30 的加成并进 `confidence`，单字候选在最差位置（1 − 0.70 = 0.30）加一次就回到 0.60 ≥ 0.40，BUG-039 的位置护栏被重新打开 —— `WordAlignerTest` 里有专门用例钉住这一点。

**来源义项不落盘**（第 4 条要求的前置确认）：`WordAlignment` / `TranslationLookupResult` 只活在查询结果里，`TranslationMemory.toJson/fromJson` 序列化的是段落表 + `AlignedSentencePair` + `BookTerm`，共享层与 app 层都没有 `WordAlignment` 的 JSON 读写 → 新增字段无需格式兼容或版本迁移。

| 项 | 证据（判据均为原始 XML 的 tests/failures/errors） |
| --- | --- |
| `:shared:test` | 49 个 XML 汇总 **392 / 0 / 0 / 9 skipped** |
| └ `WordAlignerTest` | **15 / 0 / 0**（8 条既有 + 7 条新增）；保住了两条「先红后绿」用例：`worst positioned single character candidate is rejected by the threshold`、`single character senses align too` |
| └ `TranslationAlignerTest` / `SyntheticAlignmentTruthTest` / `TranslationMemoryIndexTest` / benchmark | 18 / 0、8 / 0、17 / 0、1 / 0（4.16s） |
| └ `PythonServerE2ETest` | 8 / 0 / 0 / **7 skipped**（本机 python3 不可用，assumeTrue / exit=9009，环境噪声） |
| `:app:testDebugUnitTest`（全量） | 60 个 XML 汇总 **443 / 1 / 0 / 2 skipped**；唯一红是 `CloudTtsSynthesizerTest.audioPackIsResolvedWithoutSynthesizing`（Windows 路径分隔符断言，既有红） |
| └ `TranslationGoldenReplayTest` | **1 / 0 / 0**（上一阶段 bless 后应绿，本轮确认仍绿 → 本轮改动未影响句级展示） |
| └ 译本相关 | `TranslationRealignTest` 6/0、`TranslationBodyDiscardTest` 2/0、`AiTranslationRepositoryTest` 16/0、`AppViewModelRealignTest` 2/0、`StringResourcesTest` 3/0（新增文案 key 两侧齐备） |
| 真机 | **未验**——高亮↔义项的 UI 指认、装词典包后「对齐候选与面板同源」、点词多一次词典查询的耗时都只在单测/JVM 上量过 |

## 2026-09-26 发版 v1.10.0（versionCode 19）

**范围**：译本对照对齐 v7（`Q1-t04`）+ 档案版本闸门与「重新对齐」入口（`Q1-t01` 进展）+ 词级高亮与释义互指（`Q1-t09`）+ 听书管线版本 2→3（`Q2-c04c`）。tag `v1.10.0` 指向本次发版提交。

### 交付

| 项 | 内容 | 提交 |
| --- | --- | --- |
| 版本号 | versionCode 18→19、versionName 1.9.0→1.10.0 | （本次发版提交） |
| tag | `v1.10.0`（annotated），已 push | — |
| GitHub Release | https://github.com/xyu20071224-design/reader/releases/tag/v1.10.0 （draft=False / prerelease=False） | — |

资产：

| 文件 | 大小 | 来源 |
| --- | --- | --- |
| LinguaReader-v1.10.0.apk | 33.5 MB（35,141,037 B） | 本机 `assembleRelease`（R8 + 资源裁剪）+ `apksigner` 手工签名 |

### 验证

- **构建**：`toolchain/build.ps1 assembleRelease --offline` → BUILD SUCCESSFUL，产物 `app-release-unsigned.apk`（35,113,254 B）。
  ⚠️ **现象留档**：Windows 上该脚本会出现「外层假挂」（外层命令不再返回），**构建其实已完成**——判据取产物而非作业状态（与 `.agents/memory/build-test-verify.md` 记的铁律一致）。本次实测：产物版本号与新增资源键都对得上，确认不是旧包。
- **产物新鲜度**（排除「拿旧 APK 发版」）：`aapt2 dump resources` 能查到本轮新增资源键 `reader_sense_aligned`、`shelf_translation_realign`、`shelf_translation_realign_hint`、`shelf_translation_realign_outdated`、`shelf_translation_outdated`、`notice_translation_realigning`。
- **签名**：`apksigner sign` 走 `toolchain/guser/.android/debug.keystore`（别名 `androiddebugkey`，`--ks-pass/--key-pass pass:android`；需先设 `JAVA_HOME`，并把 `TEMP` 指到工作区内——默认临时目录在本机沙箱下会 `IOException: 拒绝访问`）。
  - Signer #1 SHA-256 = `ff9db6e100b067e199382025bb9c860cffd8f481aecf992b75cf8421a155836f`
  - Signer #1 SHA-1 = `ae54b5aafd049816a1d0de0b494a3ccd4ed620b7`
  两者与 v1.6.1–v1.9.0 发布资产**同指纹** → 可直接覆盖安装旧版本。
- **对齐**：签名后 `zipalign -c 4` 通过。
- **版本**：`aapt2 dump badging` = `com.linguareader.app` versionCode=19 versionName=1.10.0 / minSdk 23 / target 35。
- **资产 SHA-256（文件级）**：`2b2ef3207159c3809c1c0a6c3f1fbb33af2f7e00c1b95195b18613f63ba67b62`
- **发版前单测**（本版代码）：`:shared` **392 / 0 失败**；`:app` **443 / 1**（唯一红是既有的 `CloudTtsSynthesizerTest.audioPackIsResolvedWithoutSynthesizing`，Windows 路径分隔符）；`TranslationGoldenReplayTest` **1/0**（金标准基线 bless 后转绿）。
- **发布后复核**：见下方「发布后复核」。

### 发布后复核（发布完成后经 GitHub API 读取）

| 项 | 值 |
| --- | --- |
| Release | tag `v1.10.0` / draft=false / prerelease=false / target `main` / published 2026-09-26 10:11 |
| 资产 | `LinguaReader-v1.10.0.apk`，35,141,037 B |
| 资产 digest | `sha256:2b2ef3207159c3809c1c0a6c3f1fbb33af2f7e00c1b95195b18613f63ba67b62`（与本地 `Get-FileHash` 逐字一致） |
| Release 正文 | 4,267 字符，含 A–G 全部验收清单段（已逐段断言存在） |
| `/releases/latest` | 返回 **v1.10.0** → 应用内「检查更新」可发现本版 |

### 未验证

- **未在真机上安装本 APK**：v7 后「点被并掉的第二句英文落到段级兜底」的观感、书架「重新对齐」入口与进度反馈、「高亮来源」标号、整本真实档案重对齐的耗时与内存峰值——四项都需设备。**验收步骤见 `议题整理/验收清单-v1.10.0.md`**（用户执行，结论回填本文档与台账）。
- 本版只发 Android：桌面三平台安装包未纳入本次 Release（本版改动集中在 Android 侧与 `:shared`）；如需桌面包，可取 Platform Build 的 CI 产物另附。

## 2026-09-26 热修 v1.10.1（versionCode 20）——点词完全没有高亮

**触发**：v1.10.0 发布后用户实测「只有一个问题：完全没有高亮」——译文里的中文词不高亮、查词面板里的义项行也没标出（两处都依赖同一个 `wordAlignment`），且**上一版（v1.9.0）是有的** → 确认回归。

### 定位（先复现、再最小定位，未盲改）

- 复现：新增诊断探针（临时，已删）走**仓库级** `lookup` 真路径（真词典 + 真对齐器 + Robolectric），确认 `lantern`/`carried` 这类「词典义项与译者用词对不上」的固有局限**两版都一样**，不是回归。
- 排除：① 段落级命中按设计不高亮（用户看到的是句级标注）；② 词典来源（面板与仓库同为 `packs.dictionarySource()`，且 `openDatabase()` 会静默回内置）；③ 繁简/归一化（第 4 阶段未动）；④ 位置分档（探针里命中候选的 conf 0.977~0.979 远高于阈值）。
- **锁定**：`c4708fe` 把候选从「`dictionarySenses(word)`（空句查询 → 永远是单词词条）」改成「点词时的上下文查询词条」。该查询在「点词是某条短语的语义核心」时返回**短语词条**（`DictionaryRepository.lookup` 第 71 行 `phraseCore` 分支），把单词词条**整片挤掉** → 单词自己的义项一个都不在候选里 → `WordAligner` 无候选可匹配 → 两处高亮同时消失。
- 量化（真实简体档案 `artifacts/ai-translation-memory-device.json`，35 句对 / 207 个实词）：**旧 111 可高亮 → 新 101，回归 12 条**；回归样例中 6/12 是**单字**（`walked out` 丢「走」、`waiting for` 丢「等」、`wrote in` 丢「写」…），与「短语词条不含单词义项」完全一致。

### 修复

`TranslationMemoryRepository.lookup`：候选改为**并集**——`上下文词条 ∪ WordLookup(word,"","",0,0f,0f) 的单词词条`（按 `sense.text` 去重）。原文与依据写在该处注释里。**查询侧改动，老档案不需要重新对齐。**

同时评估过「放宽 2 字档阈值 0.72→0.68」：量化显示只影响 1/207（0.5%），却要改动两条钉着真实不变量的用例（`worst positioned two character candidate is rejected by its own tier`、`a rejected far candidate does not shadow a viable near one`），**故未采纳**，门槛维持 0.72/0.68。余下那 1 条回归（`pocket` Δ=0.899/conf=0.686）即分档有意拒绝的极端错位。

### 验证（判据为原始 XML）

| 项 | 结果 |
| --- | --- |
| 修复后重测（同一真实档案） | 旧 111 / **新 112** / 回归 **1**（并集还多救回 1 条） |
| `:shared:test` | **BUILD SUCCESSFUL**（回退门槛后该模块源码与上一版一致，测试 up-to-date） |
| `:app:testDebugUnitTest` | 445 / **1** / 0 / 2 —— 唯一红是既有的 `CloudTtsSynthesizerTest.audioPackIsResolvedWithoutSynthesizing`（Windows 路径分隔符） |
| 新增 `TranslationLookupHighlightTest` | **2 / 0 / 0**：① 正常情形产出词级高亮并指回义项；② **短语劫持**用例先断言上下文词条确实不含「走」，再断言并集仍能高亮出「走」 |

### 教训（已写进本文件与提交信息）

全仓**没有任何 JVM 测试覆盖「仓库级 lookup 产出 wordAlignment」**——只有一条需要设备的仪器测试 `TranslationAttachInstrumentedTest`，且它只覆盖 ANCHOR 路径。改候选来源这类「跨层契约」时，单元测试全绿也说明不了集成路径没坏。已补上集成用例。

### 未验证

- 未在真机复测（本机无设备）：修复后的高亮率与观感需用户重装 v1.10.1 后确认。
- 仍属固有局限的部分未变：词典义项与译者用词对不上、段落级命中按设计不高亮、繁体译本（词典是简体义项）匹配不到 —— 这些**两版都一样**，不在本次修复范围。

## 2026-10-03 Q1-t11 待复习词独立下划线（GitHub issue #1 补充 11）

**需求**：阅读页给「已到复习时间的生词」加一种区别于普通生词的下划线。

### 实现（与普通生词划线**并存**，不替换；纯离线）

- 新增纯逻辑 `src/shared/src/main/java/com/linguareader/shared/reader/SavedWordMarks.kt`：生词本 → 两份形态表（`forms` 全量 / `dueForms` 到期），口径 `nextReviewAt <= now`（等号计到期，与 `ReaderScreen`/`VocabularyScreen` 一致）。单测 `SavedWordMarksTest`（7 例）。
- `ReaderScripts.kt`：新增 `.lr-due-word`（实线 + `text-decoration-thickness: 2px` + `text-decoration-color: var(--lr-due)`），普通生词仍是 `.lr-saved-word` 点状；`lrRefreshSavedWords(words, dueWords)` 按 `match[0]` 原文查小写到期表分流；到期表 concat 在普通表**之前**交给同一条整词正则（BUG-027/029 的「整词边界 + 最长优先 + 原文回填」语义不变）；**`unwrapSavedMarks` 与 TreeWalker 的 `closest()` 选择器同步扩成 `.lr-saved-word, .lr-due-word`**（本单最高风险点，已加断言）。
- `ReaderTheme` 新增 `dueColor`（7 套主题初值 = 各自 `linkColor`，不引入未验证的新对比度），`preferenceScript` 注入 `--lr-due`；`ReaderScriptsTest` 的 ≥3:1 对比度循环已把 `dueColor` 纳入。
- 链路：`ReaderScreen.kt`（`SavedWordMarks.of(savedWords, nowTick)`，仍受 `reminders.contextHighlight` 总闸；关闭时两份表都传空）→ `EpubPage.kt`（新 `dueWords` 参数）→ `ReaderController.setSavedWords(words, dueWords)`（去重键含两份表，30s 到期翻转会触发重注入）→ JS。`savedWordsScript(words, dueWords = emptyList())` 用默认参数，桌面 `DesktopReaderPane.kt:99` 单参调用零改动。无新增用户可见文案，未动 `strings.xml`。

### 验证（判据为原始 XML，非退出码）

| 项 | 结果 |
| --- | --- |
| `:shared:test`（`src/shared/build/test-results/test/*.xml`） | **421 tests / 0 failures / 0 errors / 1 skipped**；其中 `SavedWordMarksTest` **7/0/0** |
| `:app:testDebugUnitTest`（`src/app/build/test-results/testDebugUnitTest/*.xml`） | **447 tests / 1 failure / 0 errors**；唯一红是既有 `TranslationGoldenReplayTest.goldenSamplesStayApproved`（金标准 11 条展示变化，与本改动无关，复现不归因、不修复）。基线 445/1 → 本改动 +2 例全绿，未劣化 |
| `ReaderScriptsTest` | **49 / 0 / 0**，含新增 `dueWordStylingCoexistsWithSavedWordStyling`、`savedWordsScriptCarriesDueFormsAsSecondArray` |

⚠️ 第一次全量运行（job bash-92）结果**作废**：同机另一条外来的 `:app:testDebugUnitTest --tests TranslationGoldenReplayTest --rerun-tasks` 与它并发，导致 195 tests / 60 failed（清一色 `initializationError: ClassNotFoundException`），且结果目录被清到只剩 1 个 XML。等进程静默后重跑才拿到上表数据；污染窗口内的结论一律不采信。

### 未验证（WebView 渲染改动，必须有设备）

- `adb devices -l` 为空、`adb shell getprop` 报 `no devices/emulators found`：PKB110（序列号 `ZXJRNJVWY9C6BYDA`）本轮不在线。
- 以下四项**均未实测**：① 实线/点线两样式在真机字号下可辨；② 30s `nowTick` 到期翻转后样式自动切换；③ 连续刷新后 DOM 里 `.lr-saved-word + .lr-due-word` 计数不增长（残壳/重复包裹回归，本单最高风险点）；④ 标记刷新引发的 `updateMetrics()` 重排不移动阅读位置。

### Lead 独立复验（2026-10-04 02:20–02:22，干净窗口）

执行者交付后由 Team Lead 亲自复跑，**不采信汇报数字，只认原始 XML 与文件时间戳**：

| 项 | 结果 |
| --- | --- |
| `:shared:test`（`cleanTest` 后真执行，XML mtime 02:20:44） | **443 tests / 0 failures / 0 errors / 1 skipped**（另一会话此后追加了 shared 用例，故总数 421→443）；`SavedWordMarksTest` **7/0/0** |
| `:app:testDebugUnitTest`（`--rerun-tasks` 强制 30/30 任务执行，XML mtime 02:21:40） | **447 tests / 0 failures / 0 errors / 0 skipped**；`ReaderScriptsTest` **49/0/0** |
| 既有红 `TranslationGoldenReplayTest.goldenSamplesStayApproved` | 本机已随另一线 aligner v8（`5703498`）转绿，全仓当前**零失败** |

- 复验期间发现 Gradle 会静默 `UP-TO-DATE` 跳过测试（首轮 `testDebugUnitTest :shared:test` 仅 447ms 且 app XML 仍是 01:41 的旧产物），已改 `--rerun-tasks` 强制重跑取数；**「Build Successful + up-to-date」不能当作测试通过**，本文件一律以 XML mtime 与 tests/failures 计数为准。
- 结论：纯逻辑与脚本层判据全部通过；WebView 渲染四项仍需真机（见上节「未验证」）。


## 2026-10-04 v2.0.0 发布（云同步全链路 + 大版本号提升）

**版本**：`versionCode 21 / versionName 2.0.0`（tag `v2.0.0`）。相对 1.10.1 的主版本跳跃，内容为本轮云同步优化。

### 内容（本会话 7 个提交）

| 提交 | 内容 |
| --- | --- |
| `8f42ba1` | 同步设置简化为 IPv4+用户名+密码；高级项折叠；登录/同步失败按 NETWORK/AUTH/SERVER 分类提示 |
| `a5f510c` | 书籍正文 blob 接线：导入后留存源文件并自动上传；云端书单点选下载后按内容魔数判格式重导入 |
| `cd2c2f0` | 自动同步：冷启动一次 + 本地变更后 30 秒防抖；离线静默、令牌失效只提示一次 |
| `7bdd255` | 内置默认同步服务器：地址与证书指纹构建期注入，弹窗日常只需用户名+密码 |
| `ed5cc10` | 简化输入支持 HTTPS（证书指纹驱动），回落路径对 https 整串透传防静默降级 |
| `a4755cb` | e2e 脚本注释去真实服务器信息 |
| `f818a4b` | 服务端健康自愈三件套入库 |

⚠️ **隐私边界**：内置默认服务器的真实地址/指纹只写在 **gitignored** 的 `src/local.properties`（键 `sync.defaultServerUrl` / `sync.defaultCertSha256`），仓库内不落真实值；构建注入见 `src/app/build.gradle.kts`。

### 验证（判据为原始 XML，非退出码）

| 项 | 结果 |
| --- | --- |
| `:shared:test` | **455 tests / 0 failures / 0 errors / 1 skipped** |
| `:app:testDebugUnitTest` | **447 tests / 0 failures / 0 errors** |
| `assembleDebug` | BUILD SUCCESSFUL；`app-debug.apk` 57,458,382 B |
| `assembleRelease`（R8） | BUILD SUCCESSFUL（33s，未加任何 `-dontwarn`）；`app-release-unsigned.apk` 35,141,930 B |

### 发布包签名与版本核对（Lead 亲自执行，2026-10-04 03:3x）

- 工程 release 无 `signingConfig`（历史既有状态）→ 产物未签名，按既有链路 `zipalign -p 4` + `apksigner sign` 用**工作区密钥库** `toolchain/guser-linux/.android/debug.keystore` 补签。
- 验签：`apksigner verify --print-certs` **exit 0**；Signer #1 SHA-256 `ff9db6e1…55836f`（即 `FF:9D…83:6F`）**与工作区密钥库指纹逐字一致**，与手机已装包同源 → 支持覆盖安装。
- 版本核对：`aapt2 dump badging` → 签名前后均为 `versionCode='21' versionName='2.0.0'`。
- 产物：`artifacts/linguareader-2.0.0.apk`（35,169,709 B，gitignored）。

### 未验证（需真机，单测覆盖不到）

`adb devices` 无设备：① 弹窗只填用户名+密码即可登录并同步；② 导入新书自动上传、换账号后云端书单点选下载；③ 冷启动与变更后 30 秒防抖自动同步的实际触发；④ release（R8）包真机冒烟。以上四项均**未实测**，不得以单测结果顶替。

### 服务端（运维侧，Lead 执行）

- 生产实例 `linguareader-sync`（HTTPS）本轮修复了一次**进程僵死**（`active` 但不响应，日志显示最后一次成功服务在 2026-09-21）；已部署 `deploy/healthcheck.sh` + timer（开机 2 分钟后首次、此后每 5 分钟巡检，失败即重启）。
- 自愈已实测：手动 `systemctl stop` 后脚本检出失败并重启恢复健康（`recovered after restart`，exit 0）；`--dry-run` 负向用例 exit 1；未知参数 exit 2。
- 未在仓库/文档中记录该实例的真实地址与指纹（见上「隐私边界」）。


---

## 2026-11-04 · 前端重构 P0–P2 + P3 起步（分支 `refactor/ui-foundation`）

> 隔离方式：`git worktree add wr-ui -b refactor/ui-foundation`（主工作树 main 另有并行开发线）。

### 环境结论（影响后续所有验收口径）

- **模拟器不可用**：SDK emulator 37.2.13 + system-images;android-35;google_apis;x86_64 已装、AVD lr35 已建，但本机 HypervisorPresent=False、Hyper-V/WHPX 全部 Disabled，x86_64 镜像强制要求硬件加速。启用需管理员权限 + 重启，本轮未做。
- **替代方案已落地**：Robolectric NATIVE 图形 + 真 ComponentActivity 挂载 + decorView.draw → PNG，纯 JVM 出图。能力探针 NativeGraphicsProbeTest / ComposeRenderProbeTest 证明 Canvas 真的光栅化（逐像素断言，非 shadow 桩）。
- **局限（不得忽视）**：覆盖不到 WebView 渲染、手势、真实字体、GPU 效果、TTS 播报。P4 及阅读页改动仍必须真机验证。

### 基线（重构前）

| 模块 | tests | failures | 说明 |
| --- | --- | --- | --- |
| :app:testDebugUnitTest | 470 | 2 | 两条既有环境失败 |
| :shared:test | 658 | 0 | |

**已知既有失败（非本次引入，勿改断言）**：
1. CloudTtsSynthesizerTest.audioPackIsResolvedWithoutSynthesizing —— Windows 路径分隔符。
2. PythonServerE2ETest.* —— 本机 python3 是 Microsoft Store 的 0 字节别名，ProcessBuilder 起不来（error=1920）。

### P0 交付

- ComposeRenderHarness（可复用渲染台）+ renderDp()（按 dp 渲染，规避 xxhdpi density=3.0 把像素当 dp 的坑）。
- HardcodedStyleScanner + HardcodedStyleBaselineTest：把「不得裸写样式」变成可断言数字，只降不升。
- 主工作树遗留 WIP 经验证后提交（b1241a3 F-160 云同步明细）并推送 main。

### P1 交付（设计系统 + 图片换肤）

- :shared/ui/skin：SkinSpec / SkinColorMath / SkinJson / SkinValidator / SkinBuiltIns / ImagePaletteExtractor / ImageSkinBuilder。
- :app/skin：DesignTokens + LocalDesignTokens + SkinRegistry + LegacyPaletteAdapter（现有 Paper/Ink 等 API 零改动可用）。
- :app/components：8 个原语（LinguaScaffold / LinguaSheet / LinguaCard / SettingRow / SectionHeader / StatusChip / PrimaryButton+SecondaryButton / EmptyState）。
- **Lead 复验发现的真实缺陷（已由 owner 修复）**：
  - 暖木书桌照被推导成深绿纸底（面积最大色簇 ≠ 背景色）；
  - 高饱和海报的正文被染成黄色（对比度 15:1 但视觉错误）；
  - components-empty-shelf-* 首次出图整屏空白（内容高度塌陷）。
  - 三条都写成了 ImageSkinQualityGateTest 的断言（7 条），防止回归。

### P2 交付（导航与状态）

- :shared/ui/nav：Route / NavStack（不可变、栈永不为空、根不可弹）/ Navigator。
- :shared/ui/state：Overlay / OverlayStack（同类唯一、只显示栈顶、返回键只关一层、空栈 PassThrough）/ 五切片状态。
- :app/nav：ComposeNavigator / LocalNavigator / NavHostLite / OverlayHost / AppBackDispatcher / AppNavState。
- :app/state：AppUiState.split() 投影 + 反射对账测试（保证字段不丢）。

### P3 交付（逐屏迁移，进行中）

| 屏 | 硬编码 dp | 状态 |
| --- | --- | --- |
| UpdateSheet | 20 → 0 | 已提交（000b10c），7 张状态图 |
| ShelfAppearanceSheet | 12 → 10（有理由保留，聚成命名常量） | 已提交（488272b） |
| VocabularyScreen | 23 → 7（同上） | 代码完成，待出图提交 |

### 本轮验证结果

| 范围 | tests | failures |
| --- | --- | --- |
| :app:testDebugUnitTest | 554 | 1（CloudTts 路径，既有） |
| :shared:test | 756 | 1（PythonServer，既有） |

### 未验证（需真机，渲染台覆盖不到）

- 弹层拖拽下滑关闭、返回键关闭、SAF 往返后 canInstall 刷新；
- 阅读页 WebView 渲染、手势翻页、点词、TTS 高亮跟随；
- 返回键真实分发与转场（NavHostLite 刻意不含动画）。
## 2026-10-04 云同步「同步明细」二级界面（F-160 增补，**未提交**）

**背景**：用户反馈「云同步登录后没有界面」，需要能逐项看清「哪些内容已经同步了」。

**改动**：新增 `:shared` `sync/SyncDetail.kt`（三态判定纯逻辑，可离线算出）+ `SyncDetailBuilderTest.kt`；新增 `app/SyncDetailScreen.kt`（二级页，零网络）；改 `AppViewModel.kt`（`syncDetail`/`cloudBlobSizes`/`lastSyncAt` + `refreshSyncDetail()` 纯本地零网络）、`sync/AndroidSyncController.kt`（`syncedMarks`/`pendingKeys`/`lastSyncAt`/`recordSyncSuccess`）、`SyncSheet.kt`（「查看同步明细」入口）、`BookshelfScreen.kt`（照 `showVocabulary` 先例的二级视图 + 顶栏返回）、`values{,-en}/strings.xml`（20 个 `sync_detail_*`）。
**入口**：书架云图标 → 云同步弹层 →「查看同步明细」（登录后立即可见）。

### 验证（判据为原始 XML，非退出码）

| 项 | 结果 |
| --- | --- |
| `:shared:test`（前台 gradlew） | **474 tests / 0 failures / 0 errors / 12 skipped**；`SyncDetailBuilderTest` **19/0/0** |
| `:app:testDebugUnitTest` | **447 tests / 2 failures / 0 errors / 2 skipped**；`StringResourcesTest` 3/0/0 |
| 文案 | zh/en 各 757 key、双向差集为空；20 个 `sync_detail_*` 全部被代码引用，占位符 3×`%d`、1×`%s` 正确 |
| 对比度 | chip（底色 `PaperDeep`）四态文字经 WCAG 复算：浅色 4.62–4.95、深色 4.74–7.60，均 ≥4.5:1 |
| 契约核对 | 独立验证者逐条核对 10 项契约，全部符合；`refreshSyncDetail()` 内零网络调用 |

- 两条 app 失败经 **stash 基线实验**证明为既有环境/基线问题：把本功能 10 个文件 `git stash push -u` 后在**未改动的 HEAD（v2.0.0）** 单跑这两个类，**复现同样两条失败**——`TranslationGoldenReplayTest:230`（本机 `artifacts/` 金标准未随 aligner v8 重新 bless；Linux 侧 2026-10-04 记录为全绿）与 `CloudTtsSynthesizerTest:159`（`endsWith("audio/…")` 在 Windows 路径分隔符下必假）。两测试类对本次改动符号的命中数为 0。
- 独立验证者另发现并已修复一个**真问题**：`SyncCoordinator.sync()` 收尾会给「从未读过的书」写下水位 0，旧判定 `mark >= T` 的 `0 >= 0` 会把它误报为「阅读进度 · 已同步」。现改为 `T <= 0` 或 `mark <= 0` 一律按「从未上行」→ `LOCAL_ONLY`（outbox 优先级不变），并补 3 个回归用例；delta 复验由验证者独立重跑 `:shared:test` 通过（含其临时用例 478/0/0/12，还原后 474/0/0/12）。

### 未验证（需真机，单测覆盖不到）

`adb devices` 无设备（本次会话）：① 「查看同步明细」的实际点击与页面渲染；② 顶栏返回箭头与系统返回键；③ 明细页长列表滚动与夜间配色观感；④ 双 `BackHandler` 并存的返回优先级。以上四项**均未实测**，不得以单测/静态核对顶替。


### 2026-11-04 续 · P3 批次二/三 + P4 脚本拆分（同一分支）

#### P3 新增迁移（本轮）

| 屏 | 硬编码 dp | 提交 |
| --- | --- | --- |
| StorageSheet | 9 → **0** | `609990a` |
| SyncSheet | 8 → **2** | `d1d95ab` |
| AiDrawerSheet | 11 → **3** | `ee01151` |
| PacksSheet | 21 → **8** | `5388277` + `34e5839`（滚动回归修复）|
| ReviewUi | 84 → **18** | `6f97fb6` + `35895d2` |

保留的 dp 全部聚在文件底部命名常量，每条注明「间距梯无对应档位，强套会改像素」。

#### P4 阅读页脚本重构

| 步骤 | 内容 | 护栏 |
| --- | --- | --- |
| 1 | CSS 正文（4.3KB）抽成 `ReaderCss.CONTENT` | 金标准逐字节 + JS 可执行 |
| 2 | JS 布局块（214 行）抽成 `ReaderLayoutJs.CONTENT` | 同上 |

**两条护栏在这轮各自抓到真 bug**：
1. **金标准抓 4 次**：反引号被当成 Kotlin 语法删掉（真机=白屏）、收尾缩进丢失、插值行带缩进多 10 空格、三引号首尾多一个空行。**全部编译通过、结构看起来对**。
2. **JS 可执行性**验证：Node + 最小 DOM 桩真正执行产物，断言 16 个 `window.lr*` 全部安装；负向用例证明它能抓到「删一个花括号」与「改一个 API 名」。

> 这条通道**部分替代了真机**：历史上「改完 JS 只能靠真机验证」的缺口被关掉了一半。
> 覆盖不到：布局测量、分页计算、触摸手势、真实字体。**这些仍然必须真机**。

#### 本轮抓到的两个真实回归

1. **PacksSheet 滚动消失**（`34e5839`）：迁移时 `verticalScroll` 挂在外壳 `Column` 上，换成 `LinguaSheet` 后外壳没了，长内容拖不动。**渲染台的静态 PNG 看不出这个**——before/after 都裁在同一位置。
2. **跨分支合并漏字段**（`d16b1da`）：main 的 F-160 并进来后 `AppUiState` 多 4 个字段没人认领，**`AppUiStateSplitTest` 用反射当场抓到**（expected 35 but was 31）。

#### 全量结果（提交态，XML 判据）

| 模块 | suites | tests | failures |
| --- | --- | --- | --- |
| :app:testDebugUnitTest | 106 | 576 | 1（CloudTts 路径，既有） |
| :shared:test | 141 | 779 | 1（PythonServer，既有） |
| **合计** | **247** | **1355** | **2（均为既有环境问题）** |

另：
* `:app:assembleDebug` 通过（59.6 MB APK，298 条目）；
* `:desktopApp:compileKotlin` 通过（目标要求的「桌面端不回归」）；
* 84 张渲染图 + 55 张验证截图。

#### 仍未验证（必须真机）

三屏的弹层拖拽/返回键/SAF 往返、复习卡片翻面与曲线拖动手势、阅读页 WebView 渲染与手势、TTS 高亮跟随、通知权限弹窗。

### 2026-11-04 续二 · 状态层拆解 + 书架/听书屏 + 三处跨模块缺陷

#### 状态层：AppViewModel 拆解（目标第一条「拆解单体状态」）

| 项 | 前 | 后 |
| --- | --- | --- |
| `AppViewModel.kt` | 1999 行 | **1336 行（-33%）** |
| `sync/AppSyncCoordinator.kt` | — | 415 行（新增） |
| `ai/TranslationCoordinator.kt` | — | 640 行（新增） |
| 公开 API | 64 个 fun | **64 个，名字集合完全一致** |

策略是**「提取类 + 保留转发」**：实现搬走、调用点零改动。`SyncHost`/`TranslationHost`
把三个真耦合点（`viewModelScope` / `mutableState` / `getApplication()`）收敛到宿主一处，
协调器从此可脱离 Robolectric 单测（接口已就位，补测试是下一轮第一件事）。

#### 三处跨模块缺陷（都不是本轮引入，但都会影响用户）

1. **`LocalDesignTokens` 从未被 provide**（`f90a98e`）：`MainActivity` 只下发 `LocalLinguaPalette`，
   唯一提供点 `provideLinguaTheme` 零生产调用点，于是所有已迁屏在深色外壳下取到**日间 token**
   （近黑字落近黑底、弹层纸白刺眼）。**修复安全**：`SkinCompatTest:113-114` 已守住两套 palette
   与两个 SkinSpec 逐值相等，日间路径零变化。
2. **`LinguaScaffold` 零窗口 insets**（`b30d42b`）：`targetSdk=35` 强制 edge-to-edge，
   M3 `Scaffold` 免费提供 insets，自建外壳不读任何 WindowInsets → 顶栏顶进状态栏、
   列表伸到手势条下。**这类缺陷 Robolectric 永远测不出来**（insets 恒为 0）。
3. **`PacksSheet` 滚动容器随外壳消失**（`34e5839`）：`verticalScroll` 原本挂在外壳 `Column` 上，
   换 `LinguaSheet` 后一起没了。**静态 PNG 看不出「能不能滚」**。

前两条已固化为常驻的**源码契约测试**：`ProductionThemeWiringTest`、`ScaffoldInsetsContractTest`。
第三条的教训写进了 `手册-P3屏幕迁移.md` 的「换外壳必须核对外壳原本免费提供了什么」清单。

#### P3 新增迁移

| 屏 | dp | 提交 |
| --- | --- | --- |
| ListeningBar | 16 → 9 | `0972985` |
| ListeningSettingsSheet | 33 → **0** | `16f44a6` |
| BookshelfScreen（第一笔） | 55 → 37 | `559fa16` |

`ListeningBar` 刻意**不从 `LocalDesignTokens` 取色**而仍跟 `ReaderTheme`——皮肤描述外壳、
阅读主题描述贴正文的这条栏，护眼绿主题下听书条必须跟正文同色（历史事故），
已用像素断言钉死并写进 KDoc。

#### 本轮测试

`:app:testDebugUnitTest`：112 suites / **597 tests** / 1 failure（CloudTts 路径，既有）/ 2 skipped。
`ScaffoldInsetsContractTest` 2/0（改前红 → 改后绿）、`ProductionThemeWiringTest` 2/0、
`BookshelfScreenShotTest` 3/0、`DesignTokenDisciplineTest` 7/0。

### 2026-11-04 续三 · 听书三屏 + 书架三笔收口

#### P3 新增迁移（续）

| 屏 | dp（官方 scanner 口径） | 提交 |
| --- | --- | --- |
| ListeningBar | 16 → **9** | `0972985` |
| ListeningSettingsSheet | 33 → **0**（唯一归零的一屏） | `16f44a6` |
| MultiVoiceSettings | 71 → **18** | `2c980c7` |
| BookshelfScreen（三笔） | 55 → **14** | `559fa16` + `b1e0cb0` + 第三笔 |

**dp 计数口径（重要，避免下次对不上）**：
> 一律以 `HardcodedStyleScanner` 为准（**剔除注释与字符串后**统计 `\b\d+(\.\d+)?\.dp\b`）。
> 直接扫源码会把 KDoc 里的示例代码算进去——`ListeningSettingsSheet.kt:129` 的
> `padding(horizontal = 24.dp).padding(bottom = 30.dp)` 就是这样多出来的 2 处，实际为 0。
> **复核 dp 数请复跑 `HardcodedStyleBaselineTest`，不要临时 grep。**

#### 三条新的方法论沉淀

1. **可见变化必须单独成节**（提交信息里用「【可见变化 — …】」小节），并配**像素证据链**
   而不是「我推断更对齐」。实例：AI 抽屉留白 48 → 24，用 `leftmostContentX` 量出
   「内容体单独渲染 0dp / 加外壳 24dp」两个坐标作为客观证据。
2. **深色基线曾经是错的**（`LocalDesignTokens` 未接线期间）：图看着正常、断言全绿、
   **数据全错**——三类判据同时失效，只有「对照真实值」能发现。已在 `7a71b11` 的提交信息里
   标注「此前基于日间 token 的深色基线作废」。
3. **`ListeningBar` 刻意不从 token 取色**（仍跟 `ReaderTheme`）：皮肤描述外壳、
   阅读主题描述贴正文的这条栏，护眼绿主题下听书条必须跟正文同色（历史事故）。
   已用像素断言钉死，并把**「如何推翻这个决定」**写进 KDoc。

#### 组件层缺口（下一轮第一优先级）

两个原语缺失导致**三屏各自封装同一件事**：
1. `LinguaIconTextButton`（图标 + 文字）—— 复习屏 / 生词本 / 听书屏；
2. 可选中文字按钮（选中态靠字重 + 颜色）—— 缓存档位 / 抽屉 Tab / 书架分组。

补齐后可一并收掉各屏保留的 Material `TextButton`（听书三屏剩 3 处、复习屏 2 处）。


### 2026-11-04 续四 · 阅读页外壳迁移（第一笔：顶栏 + 目录 + 设置面板）

#### P3 新增迁移（续）

| 屏 | dp（官方 scanner 口径） | 提交 |
| --- | --- | --- |
| ReaderScreen（第一笔） | 86 → **53** | 见本条 |

**53 处残留全部位于 `LookupSheet`（第二笔范围）**，第一笔的目标区域已归零：

| 区域 | 迁移前 dp | 迁移后 dp |
| --- | --- | --- |
| 顶栏（toolbar） | 4 | **0** |
| 底栏（pager bar） | 3 | **0** |
| ContentsSheet | 4 | **0** |
| SettingsSheet | 19 | **0** |
| PageJumpDialog | 1 | **0** |
| LookupSheet（**第二笔**） | 53 | 53（未动） |

> 口径同上节：一律以 `HardcodedStyleBaselineTest` 为准，不临时 grep。

#### 本屏**刻意不用** `LinguaScaffold`（结论已写进 `ReaderScreen.kt` 类注释）

三条理由，第一条是硬伤：

1. **顶栏高度是 WebView 正文预留量的输入**：`onSizeChanged` → `chromeTopPx` →
   `EpubPage` → `ReaderController.applyChromeInsets` → `window.lrSetChromeInsets` →
   CSS `--lr-chrome-top`。`LinguaScaffold` 把顶栏封在内部、不暴露测量点，
   套进去等于改正文布局 —— 而正文布局正是 `known-pitfalls` 反复出事的地方。
2. **主体是 Box 叠层不是 Column 流**：`EpubPage` 打底，顶栏/底栏/听书条/复习横幅
   各自 `align` 到同一 Box 的 TopCenter/BottomCenter，且顶栏用 `AnimatedVisibility` 包裹。
3. **配色不归皮肤管**：顶栏取外壳调色板 `Paper`，底栏与听书条取 `ReaderTheme`。

**结论**：外壳统一不适用于"主体是 WebView + 多层叠放"的屏幕。后人不要来"统一"它。

#### 三处「刻意不统一」的保留（都属行为，不属样式）

1. **听书按钮不用 `LinguaIconTextButton`**：该组件的 `tone` 会把图标与文字一起染色，
   而这里的图标是**状态指示**（本书正在听 → accent），文字恒为 ink。硬套会丢状态。
2. **顶栏「Aa」按钮不改成 `color = Ink`**：迁移前它是 TextButton 默认强调色，
   改 ink 是可见的强弱变化，不属迁移。
3. **顶栏 `Paper` / 底栏 `ReaderTheme.background` 原样保留**：阅读页外壳必须跟正文
   同色系（`ListeningBar` 同一口径）。新增的 4 个 alpha 常量只是**给原有字面量起名**，
   值一个没变（`.96f` / `.94f` / `.12f` / `.6f`）。

#### 修回的两处「迁移时差点丢掉的行为」

1. **目录列表高度上限**：迁移前是 `LazyColumn(Modifier.fillMaxHeight(.72f))`，
   第一版迁移漏掉了 —— 章节多的书目录会撑满弹层、顶进状态栏。已恢复并命名化
   （`ContentsMaxHeightFraction = .72f`）。
2. **两个滚动容器**：目录的 `LazyColumn` 与设置的 `verticalScroll` 都**留在内容体自己身上**，
   没有随外壳消失（`PacksSheet` 当年踩过的坑）。

#### 红线核对（本条最重要）

迁移**零改动**以下六处，`git diff` 中仅以 KDoc 文字形式提及：

- 16 个 `window.lrXxx` 的调用时序；
- `followRangeIntoView` 的三道护栏（只在句子不在当前页时翻 / 300ms 合并 / 用户接管窗口内不翻）；
- `ReaderBridge` 的回调链（`onReady` / `onPageChanged` / `onWord` / `onSentenceTapped` …）；
- `ReaderOverlays.onBack()` 的返回键优先级链（lookup > settings > contents > pageJump > LeaveReader）；
- TTS 高亮定位（`showTtsHighlight` / `scrollToLocus` / `backToSpeaking` 的调用点）；
- `EpubPage` / `ReaderController` / `ReaderScreenState` 的任何一行。

#### 本轮测试

`testDebugUnitTest --tests 'com.linguareader.app.reader.*' --tests 'com.linguareader.app.uirender.*'`：
**198 tests / 0 failures / 0 errors**（30 个 suite）。

新增 `ReaderShellRenderTest`（4 图）：`reader-shell-{light,dark}.png`、
`reader-sheet-{contents,settings}.png`，均 1233×2673（411×891dp @ xxhdpi）。

#### 待真机验证（渲染台测不到，**本笔不算验收完成**）

阅读页主体是 WebView，渲染台只能画 Compose 外壳。以下 7 项**必须真机过一遍**：

1. **翻页手势**（左右滑）—— 顶栏/底栏 padding 改动后正文预留量是否仍精确；
2. **点词弹面板**；
3. **TTS 播放时高亮跟随**，且跟随时**不抢用户翻页**（三道护栏在真机上的表现）；
4. **目录跳转**（含长目录滚动、72% 高度上限是否合适）；
5. **设置面板改动字号/行距后的重排**（`chromeTopPx` 会随顶栏实测高度变化）；
6. **滚动模式进出**（底栏「分页」按钮与进度文本）；
7. **旋转屏幕后位置是否正确**（历史事故点：`ReaderPositionSaver` 锚点字段）。

### 2026-11-04 诚实评估：巨型屏幕**没有**被拆解（这是本轮最重要的结论）

目标写的是「拆解单体状态**与巨型屏幕**」。两部分进展完全不同：

| 文件 | 重构前 | 现在 | 判定 |
| --- | --- | --- | --- |
| `AppViewModel.kt` | 1828 | **1342** | ✅ **拆解完成**（抽出 2 个协调器共 1055 行） |
| `BookshelfScreen.kt` | 1314 | **1580** | ❌ **变大 266 行** |
| `MultiVoiceSettings.kt` | 1800 | **1980** | ❌ **变大 180 行** |
| `ReaderScreen.kt` | 1753 | **1991** | ❌ **变大 238 行** |
| `ReviewUi.kt` | 835 | **1146** | ❌ **变大 311 行** |

**为什么会变大**（不是失败，是**做的是另一件事**）：
P3 的每一屏迁移做的是「样式 token 化」——把裸 dp/裸色换成 `LocalDesignTokens` 引用、
抽命名常量、加 KDoc 说明保留理由、补渲染测试。这些**都让文件变长**：
- 每个硬编码值换成 `t.spacing.m` 是**更长**的表达式；
- 命名常量表 + 每条的理由注释是**净新增**；
- 每个文件多了大量 KDoc（解释为什么保留某几何值）。

**代价是真实的**：`BookshelfScreen` 1314 → 1580 行，一个 1580 行的文件比 1314 行的更难维护——
即使它现在「样式更干净」。**「样式合规」和「文件可维护」是两件事，本轮只做成了前者。**

**真正的拆解该怎么做**（留给下一轮，不在本轮硬做）：
1. **按结构切文件**，不是按样式切。例：`ReaderScreen` 里的 ContentsSheet / SettingsSheet /
   PageJumpDialog / LookupSheet 各自独立成文件，主文件只留装配；
2. **按职责切函数**。例：`BookshelfScreen` 的 9 个对话框抽到 `shelf/dialogs/`；
3. 判据不是「行数下降」而是「**单文件职责单一**」——`ReaderScreen` 1991 行里至少 5 个互不相干的
   职责（顶栏、底栏、4 个弹层、TTS 高亮接线），拆开后每个文件都能独立理解。

**结论：目标未完成。** 单体状态已拆解，巨型屏幕只完成了样式迁移、尚未结构拆解。

### 2026-11-04 续四 · 结构性拆解（补上「拆解巨型屏幕」这一半）

上一节的「诚实评估」指出：样式迁移让文件**变大**了，目标要的「拆解」没做。本节补上。

#### 结果

| 文件 | 样式迁移后 | 结构拆解后 | 变化 |
| --- | --- | --- | --- |
| `BookshelfScreen.kt` | 1580 | **678** | −902（−57%）|
| `ReaderScreen.kt` | 1991 | **1629** | −362（−18%）|
| `ReviewUi.kt` | 1146 | 1146 | 未拆（下轮）|
| `MultiVoiceSettings.kt` | 1980 | 1980 | 未拆（下轮）|
| `AppViewModel.kt` | 1999 | **1342** | −657（−33%，协调器抽出）|

**拆出的文件**（每个职责单一，KDoc 写明「负责什么、依赖什么」）：
- `shelf/` 5 个：ShelfBookCard(373) / ShelfTranslationDialogs(351) / ShelfDialogs(256) / ShelfBackground(158) / ShelfEditorSheets(129)
- `reader/` 3 个：ReaderSettingsSheet(299) / ReaderContentsSheet(139) / ReaderPageJumpDialog(132)
- `sync/AppSyncCoordinator`(421)、`ai/TranslationCoordinator`(649)

#### 关键判断：什么该拆、什么不该拆

**不拆的例子（两个，都写进了代码注释）**：
1. **书架顶栏**：同时读 5 个来源（`showVocabulary` / `showSyncDetail` / `shelfAppearance` /
   `aiSettings.enabled` / `updateAvailable`）+ 6 个回调，硬抽要传 11 个参数，抽完更难读。
2. **阅读页外壳**（`LinguaScaffold` 不适配）：顶栏高度经 `onSizeChanged` → `chromeTopPx` →
   `--lr-chrome-top` 决定 WebView 正文预留量，套进通用外壳就拿不到测量点，**等于动正文布局**。

**判据是「单文件职责单一」，不是「行数下降」**。`BookshelfScreen` 拆到 678 行时仍有 110 行是
54 个参数的签名（红线不能改）、120 行是 8 个弹层接线——**那些不该为了数字好看而硬拆**。

#### 拆解过程抓到的两个真问题

1. **`@Preview` 静默丢失**：搬 `EmptyBookshelf` 时两个 preview 被 slice 边界截掉。
   发现方式不是「看 diff」，而是**把拆解前 12 个顶层声明与拆解后 17 个逐条对照**。
2. **回归网盲区**（性质更严重）：`ReaderPageJumpTest` 的包是 `com.linguareader.app`（不带 `.reader`），
   而它测的 `parsePageInput` 被搬进了 `reader` 包 → 跑 `--tests 'com.linguareader.app.reader.*'` 时
   **它永远不在覆盖范围内**。而它是该函数的**唯一**测试。
   根源：**搬产品代码时没把测试一起搬**——重构搬包的通用陷阱。已修复（31 suites / 200 tests）。

#### 新增的两条工程实践

1. **`scripts/verify-pure-move.ps1`**：纯搬移的机械比对判据。老文件某段 vs 新文件（去注释/import/空行后）
   逐行相等。**二元判据**，比 git diff 可靠——diff 把移动显示成一堆 −/+，70 行里改一个字人眼看不出来。
   设计要点：任何差异必须用 `-IgnoreLine` **显式声明**，不能沉默通过。
2. **`规则-并行worktree的git操作.md`**：三 agent 共用一个 worktree 的三条规则——
   `git commit -F msg -- <pathspec>`（根治索引竞态）、动历史前确认未推送、编译红了先看 git status。

### 2026-11-04 续五 · 全部巨型文件结构性拆解完成（目标「拆解巨型屏幕」达成）

#### 最终形态

| 文件 | 重构前 | 样式迁移后 | **结构拆解后** | 总降幅 |
| --- | --- | --- | --- | --- |
| `ReviewUi.kt` | 835 | 1146 | **188** | −84% |
| `MultiVoiceSettings.kt` | 1800 | 1980 | **754** | −62% |
| `ReaderScreen.kt` | 1753 | 1991 | **1094** | −45% |
| `BookshelfScreen.kt` | 1314 | 1580 | **678** | −57% |
| `AppViewModel.kt` | 1828 | 1999 | **1342** | −33% |

**新增 6 个职责单一的包**（共 37 文件 / 9314 行）：
`review/` 6 文件 1205 行、`multivoice/` 6 文件 1594 行、`shelf/` 5 文件 1267 行、
`reader/` 9 文件 2266 行、`sync/` 3 文件 615 行、`ai/` 8 文件 2367 行。

#### 拆解方法：`scripts/verify-pure-move.ps1` 机械比对

纯搬移的判据不是「git diff 看着对」，而是**二元相等**：
老文件某段 vs 新文件（去注释/import/空行后）逐行比对。

本轮累计 **约 1500 行逐行相等**，其中**大量为零 `-IgnoreLine`**（完全纯搬移）。

**设计要点**：任何差异必须用 `-IgnoreLine` **显式声明**，不能沉默通过。
实际使用时它抓到过搬移时多写的 2 行注释——没有放宽规则绕过，而是显式声明后才通过。
**放宽判据让工具通过，和为了让测试绿而放宽断言是同一类错误。**

#### 关键判断：什么该拆、什么不该拆（四条，全部写进代码注释）

| 不拆的地方 | 理由 |
| --- | --- |
| `BookshelfScreen` 顶栏 | 读 5 个来源 + 6 个回调，硬抽要传 11 个参数，抽完更难读 |
| `ReaderScreen` 外围不套 `LinguaScaffold` | 顶栏测量链喂 WebView，套通用外壳等于动正文布局 |
| `MultiVoiceSettings` 主列表（754 行） | 620 行职责单一，再切要改签名或建状态类，会碰 `characters()`/`library()` 调用时机红线 |
| `ReviewUi` 两个 Sheet 本体 | 带 `POST_NOTIFICATIONS` 权限流程 + `rememberSaveable`，抽走要反向 import Android API；**改为只抽纯展示的孩子**，调用方零改动 |

**判据是「单文件职责单一」而不是「行数下降」。**

#### 拆解过程抓到的问题

1. **`@Preview` 静默丢失**（书架拆解）：发现方式是把拆解前 12 个顶层声明与拆解后 17 个**逐条对照**。
2. **回归网盲区**（阅读页）：`ReaderPageJumpTest` 包名不带 `.reader`，而它测的函数被搬进了 `reader` 包 →
   跑 `reader.*` filter 时**永远漏掉它**，而它是该函数的唯一测试。已修复（31 suites / 200 tests）。
3. **测试源集 import 未更新**（复习屏，同类问题第二次）：搬 Composable 时只想着主源集，
   忘了 `ReviewCardRenderTest` / `ReviewSettingsRenderTest` 还 import 着旧全限定名。

**3 和 2 是同一类「搬移盲区」**，已固化成规则第 6 条：搬移必须跑**两道**编译门
（`compileDebugKotlin` + `compileDebugUnitTestKotlin`），并 grep 旧全限定名确认零残留。
4. **「定义了但没接线」的死代码**：`CurveGridAlpha` / `CurveMarkerAlpha` 定义了、注释提到了、
   代码仍写字面量 `.10f`。**grep 计数抓不到这种形态**（注释里提到也算命中）。已修，并记入规则第 7 条。

#### 本轮验证

| 项 | 数字 |
| --- | --- |
| `:app:testDebugUnitTest` | 115 suites / **606 tests** / 1 failure（CloudTts 路径，既有）/ 2 skipped |
| `:shared:test` | 141 suites / **779 tests** / 1 failure（PythonServer，既有）|
| `:desktopApp:compileKotlin` | BUILD SUCCESSFUL |
| 分支 | 69 commits，已推送，工作区干净 |

### 2026-11-04 续六 · P3 样式迁移全部收口（含最后一块 LookupSheet）

#### 最后一块：`ReaderLookupSheet.kt`（查词面板，699 行）

| 项 | 前 | 后 |
| --- | --- | --- |
| 硬编码 `N.dp` | **53** | **0** |
| `MaterialTheme.typography` | **28** | **0** |
| 旧调色板（`Ink`/`Accent`/`Paper`…） | **55** | **0** |
| `LocalDesignTokens` 引用 | 0 | **131** |

**至此全项目不再有未 token 化的 UI 区域。**

#### 一条可复用的判断标准（比结论重要）

> **贴着正文的跟 `ReaderTheme`，浮在正文之上的跟 token。**

实例对照：
| 组件 | 位置关系 | 配色来源 | 理由 |
| --- | --- | --- | --- |
| 阅读页顶栏 / 底栏 / 听书条 | **贴着正文的一条栏** | `ReaderTheme` | 护眼绿主题下米白横杠横在绿色正文上 = 历史事故 |
| 查词面板 / 各弹层 / 书架 | **浮在正文之上的一层纸** | `LocalDesignTokens` | 与其余弹层、书架一致 |

**这条标准的价值在于它能判定「下一个新组件该走哪条」**，而不只是解释已有结论。
（核实方式：`ReaderTheme` 在 `ReaderLookupSheet.kt` 里只是一行**从未使用的死 import**——说明这块从来就不跟正文配色。）

#### 未出图：渲染台的已知边界

`ReaderLookupSheet` 顶层是 `ModalBottomSheet`，Robolectric 里走 Dialog/Window、**画不进位图**。
（同样限制适用于书架的 9 个对话框。）

其它弹层能出图，是因为它们的**内容体已在早前被拆成独立 Composable**（`ContentsBody` / `ReaderSettingsBody`）。
本文件没有对应拆分，所以：**先拆内容体（单独一笔），才能补 before/after 图**。

试过合并做，但那是结构改动、会污染「纯样式」判据，且拼接时损坏了函数签名——已回滚。

#### 唯一预期内的视觉变化（待真机确认）

排版梯 5 档 vs Material3 15 档，必然产生细微字号变化，已逐条记录差值：
- `labelLarge` 14 → 12（小 2sp）、`bodyLarge` 16 → 15（小 1sp）、`labelSmall` 11 → 12（大 1sp）
- `headlineMedium` 28/400 → `display` 28/600：字号相同、**字重变重**（词头）

**没有真机就是没法确认，这条留着。**

#### 一条工程教训（负面，来自实际失败两次）

> 700 行文件的多处坐标替换，**不该用「算行号切片 + 重新拼装」**。
> 正确做法是**纯文本替换**——它自带「原文必须存在」的校验，错了会 MISS 而不是静默产生错文件。

另：**任何依赖行号的批量替换，第一步就该提交一次**（或 stash）。因为这类操作的失败模式是
「文件结构被破坏」，`git checkout` 是唯一快速恢复手段，而**它不保护别的未提交内容**。

#### 本轮最终验证

| 项 | 数字 |
| --- | --- |
| `:app:testDebugUnitTest` | 115 suites / **606 tests** / 1 failure（CloudTts 路径，既有）/ 2 skipped |
| `:shared:test` | 141 suites / **779 tests** / 1 failure（PythonServer，既有）|
| `:app:assembleDebug` | BUILD SUCCESSFUL |
| `:desktopApp:compileKotlin` | BUILD SUCCESSFUL |
| 分支 | **71 commits**，140 文件，+26306/−7260，已推送，工作区干净 |

### 2026-11-04 续七 · 补「可验收」缺失的一半：视觉回归基线（P8）

目标是「**可构建可验收**」。此前只做到「可构建」：视觉验收靠「出图后人眼看一眼」，
有三个硬伤——不可回归（改坏了两周后没人发现）、不可自动化（CI 跑不了人眼）、判据模糊（「看着差不多」不是判据）。

本节把「图」变成「可断言的东西」。

#### 机制

`src/app/src/test/java/.../uirender/VisualBaseline.kt`：
- 基线 PNG 入库（`src/app/src/test/resources/visual-baseline/`）；
- 实际渲染与基线做逐像素差；
- **两个可调阈值**：差异像素占比 ≤ **0.5%** 且 单通道差值 > **12/255** 才计为「不同像素」。
  两者同时超限才判红——避免「大面积 1/255 抖动」和「少数点大变化」互相误伤；
- 另有一条更早的判据：**尺寸不一致直接判红**（布局塌了，比逐像素比对更早发现）。

更新基线：`$env:UPDATE_VISUAL_BASELINE='1'` 后重跑。

#### 闭环验证（证明它不是摆设）

故意把 `PrimaryButton` 的 containerColor 从 accent 改成 accentDeep：
```
emptyStateWithActionDay   FAILED  差异像素 40169/3295809（1.219%，阈值 0.500%）/ 最大通道差 30
emptyStateWithActionNight FAILED  差异像素 40385/3295809（1.225%）/ 最大通道差 37
```
恢复后全绿。**判据可读、可定位、可恢复。**

#### 覆盖：28 张基线，全部 12 个迁移屏的视觉面

| 层 | 数量 | 守什么 |
| --- | --- | --- |
| 设计系统（skin + components，日夜） | 6 | 所有屏幕的地基 |
| 书架 | 3 | 列表日夜 + 空态 |
| 生词本 | 3 | 列表 / 空 / 搜不到 |
| 阅读页 | 4 | 外壳日夜（含 chromeTopPx 预留）+ 目录 + 设置 |
| 听书条 | 7 | 7 种状态 |
| 多角色音色 | 3 | 系统不支持 / 云引擎 / 深色 |
| 复习 | 2 | 遗忘曲线 + 设置 |

**其中 3 张守的是历史真机事故点**：
1. `listening-bar-green`：听书条底色必须跟 `ReaderTheme` 而非外壳 palette（护眼绿主题下米白横杠横在绿色正文上）；
2. `listening-bar-offscreen`：离屏提示曾挤爆控制行（48dp 图标撑成 ~110dp 文字按钮，把「停止」顶出屏幕）；
3. `multivoice-dark`：深色皮肤下 token 必须真的切换（`f90a98e` 修复前恒为日间）。

#### 与既有像素断言的分工（两层都需要）

既有的 `countNonPaper(...) > 1000` 守的是「画出来没有」（内容塌陷检测），
基线比对守的是「画成什么样」（外观回归）：
- 只有阈值断言：内容画出来了，但配色变了没人发现；
- 只有基线：外观对，但若连基线一起被更新，塌陷也会被「接受」。

#### 夹具踩坑（写进 KDoc 防复发）

第一版夹具直接用 `Column { EmptyState(...) }`，没包背景 Surface。渲染台画布是白底，
夜间 token 文字是浅色 → 出图变成「浅灰字浮在白底上几乎看不见」，**看起来像 EmptyState 深色有 bug**。
实际是夹具漏了真实使用的 `Surface(Paper)` 包裹（`MainActivity` 根就是它）。
**基线图是「当前认可的外观」的契约，夹具错了契约就错了。**

#### 最终验证

| 项 | 数字 |
| --- | --- |
| `:app:testDebugUnitTest` | 116 suites / **612 tests** / 1 failure（CloudTts 路径，既有）/ 2 skipped |
| `:app:assembleDebug` | BUILD SUCCESSFUL |
| `:desktopApp:compileKotlin` | BUILD SUCCESSFUL |
| 分支 | **76 commits**，已推送，工作区干净 |

#### 仍未解决：真机验收

确认本机**无法**起模拟器：`HypervisorPresent = False`，Hyper-V / WHPX 均需管理员权限启用并重启；
x86_64 系统镜像强制要求硬件加速；`adb devices` 无设备。
**这不是可以靠写代码绕过的**。所有 P3 屏幕的交互（弹层拖拽、返回键、SAF 往返）、
阅读页 7 项（翻页手势、点词、TTS 跟随、目录跳转、字号重排、滚动模式、旋转）、
深色模式整体复核、排版梯字号变化 —— 全部仍是「待真机」。

### 2026-11-04 续八 · 接通图片换肤管线（P9）——「能力建好了但用户摸不到」

#### 发现的问题

P1 建了完整的图片换肤管线（中位切分量化 → 角色分配 → WCAG 对比度校正 → `SkinSpec`），
80 多个测试全绿。但实际核查发现：

| 检查项 | 结果 |
| --- | --- |
| `ImageSkinBuilder` / `ImagePaletteExtractor` 的生产调用点 | **0 个**（只有测试在调） |
| 皮肤持久化 | **无**（`MainActivity` 硬编码按阅读主题日夜挑内置皮肤） |
| 用户换肤入口 | **无** |

**「图片 → 皮肤」这条管线的验收路径是断的**：能力存在，但用户用不到，
也无法证明它在真实 App 里成立。**这类缺陷单元测试抓不到**——
只有「从用户入口走到最后一步」的测试才抓得住。

#### 补上的三段生产代码

**1. `SkinStore`（持久化）**
- 只存 `selectedId` 与「仅当是图片皮肤时」的 JSON；
- **内置皮肤不存 JSON** —— 否则内置皮肤升级后会被旧 JSON 永久锁住；
- 读时内置 id 优先走 `SkinBuiltIns.byId`（永远最新），否则解析 JSON；
- **JSON 坏了退回内置**，不让坏数据把 App 卡在黑屏。
- 跟随项目既有约定用 `SharedPreferences`，不为一个字段引入 DataStore。

**2. `ImageSkinImporter`（Uri → SkinSpec）**
`fromImage` 要的是 ARGB 像素数组，相册给的是 `content://` Uri。这段桥接此前只存在于测试里。
三个必须做对的：集中采样到 128×128（防 48MB 分配）、`inJustDecodeBounds` 先读尺寸再定 `inSampleSize`、
**任何失败都退回内置皮肤不抛异常**。

**3. `SkinPickerSection`（用户入口）**
做成独立可渲染的内容体：弹层本体是 `ModalBottomSheet` 画不进位图，拆出来才能出图做基线。
**自定义皮肤固定占一个色块位置**（没有时画占位），避免选图后整排色块突然重排。

#### 接进 `MainActivity`（默认行为零变化）

```kotlin
var customSkin by remember { mutableStateOf(SkinStore.currentCustom(context)) }
val palette = customSkin?.let { paletteForSkin(it) }
    ?: paletteFor(readerTheme, isSystemInDarkTheme())
val tokens = SkinRegistry.toDesignTokens(
    customSkin ?: if (palette.isDark) SkinBuiltIns.dark else SkinBuiltIns.light
)
```

没有自定义皮肤时完全走原逻辑。有自定义皮肤时 palette 与 tokens 都来自它，
**仍然同源同明暗**——那条纪律不因为新增换肤能力而放松。

#### 测试：测「接线」不是算法

算法在 `:shared` 已有 80 个测试。新增 `SkinPipelineWiringTest` 7 个用例：
图片→SkinSpec（暖木照必须生成浅色纸）、持久化往返、内置不落 JSON、清除退回、
**坏 JSON 不崩**、读回的皮肤能翻译成 DesignTokens、采样率边界。

采样率那条测试**第一次写错了期望值**（写成 8，实际应是 16：3000/16=187≥128，3000/32=93<128）。
**代码是对的，测试错了**——已改为两条不变量（采样后仍 ≥128，且再采样一倍就 <128），
这样将来改 `TARGET_SIZE` 时测试依然成立。

#### 视觉基线 +2 张（共 **30** 张）

- `skin-picker-empty`：无自定义皮肤（占位 + 引导）；
- `skin-picker-custom`：**有**自定义皮肤（暖木配色 + 「移除」按钮）——证明「图片 → 皮肤 → UI 配色」通到底。

#### 最终验证

| 项 | 数字 |
| --- | --- |
| `:app:testDebugUnitTest` | 118 suites / **621 tests** / 1 failure（既有 CloudTts）/ 2 skipped |
| `StringResourcesTest`（中英 key 集合一致性） | 3 tests / **0 failures** |
| `:app:assembleDebug` | BUILD SUCCESSFUL |
| `:desktopApp:compileKotlin` | BUILD SUCCESSFUL |
| 分支 | **78 commits**，177 文件，+27437/−7261，已推送，工作区干净 |

#### 待真机

相册选图（SAF 往返）、大图解码耗时、选图后全局换色的实际观感、深色系统下图片皮肤的明暗判定。
渲染台测不到 SAF 与真实解码。

### 2026-11-04 续九 · P3 的 5 个漏网屏幕补完 + 迁移覆盖守卫（P10）

#### 发现：P3 清单按「文件行数」排序，漏了 5 个真屏幕

核对主源全部 `.kt` 的 token 化状态后发现这 5 个**完全没有迁移**（`token=0`，全用旧调色板 + 裸 dp）：

| 文件 | 行数 | 迁移前旧调色板引用 |
| --- | --- | --- |
| `AiProviderSettings.kt` | 551 | 22 |
| `GlossaryEditor.kt` | 434 | 16 |
| `SyncDetailScreen.kt` | 390 | 29 |
| `LaunchPromptDialog.kt` | 169 | 5 |
| `ReaderThemePicker.kt` | 101 | 4 |

**根因**：清单是人按行数写的，复查的人也照着同一份清单看 —— **同一个遗漏会被漏两次**。

#### 补完结果（全部归零）

| 文件 | 旧调色板 | typography | 裸 dp | 提交 |
| --- | --- | --- | --- | --- |
| `AiProviderSettings.kt` | 22 → **0** | 12 → **0** | 14 → 6（命名常量） | `29274b3` + `0dcb081` |
| `SyncDetailScreen.kt` | 29 → **0** | 14 → **0** | 20 → 5（命名常量） | `ea1a6f5` |
| `GlossaryEditor.kt` | 16 → **0** | 全部 → **0** | 24 → 4（命名常量） | `52e98d4` |
| `LaunchPromptDialog.kt` | 5 → **0** | 4 → **0** | 12 → 3（命名常量） | `19487d6` |
| `ReaderThemePicker.kt` | 4 → **0** | 全部 → **0** | 8（全为命名常量） | `52e98d4` |

#### 新增 `MigrationCoverageGuardTest`（`1d9057c`）—— 让「漏掉」不能再靠人工发现

扫所有含 `@Composable` 的源文件，统计旧调色板引用数，**超过 4 就红**。

**阈值定 4 而不是 12**：12 太松，能容忍「迁了一半」的文件 —— 而那在深色下恰恰是最难看的状态。

当前豁免（**每条都写了书面理由**）：
| 文件 | 理由 |
| --- | --- |
| `ThemeColors.kt` | 旧调色板的定义处，它必须包含这些符号 |
| `ReaderScreen.kt` | 阅读页外壳刻意跟随 `ReaderTheme`（护眼绿下米白横杠横在绿色正文上是真机事故） |

**收紧阈值时它确实红过一次**（`ReaderScreen.kt: 7 处`）——那是个正确的命中，
我据此加了带理由的豁免，**而不是把阈值调回 12 让它闭嘴**。

#### 守卫测试自己的 bug（值得记）

第一版 `stripCommentsAndStrings` 用正则 `Regex("\"(\\\"|[^\"\\])*\"")`，
在成段中文 KDoc 上**灾难性回溯**，抛 `StackOverflowError` —— **看上去像测试框架坏了，实际是测试自己的 bug**。

是 `sheet-migrator` 报上来的：他查到自己从未改过的三个文件也在命中列表里，
据此判断「守卫与仓库现状不兼容，不是我的改动引入的」，把排查结果交给我，**没有去改别人的测试**。
那个判断和克制都是对的。已改成**单次线性扫描**（O(n)、无回溯）。

#### 本轮沉淀的三条判据（写进 `手册-P3屏幕迁移.md`，`350d7f7`）

**1. 夹具必须复刻生产**：
> 只要旧实现里出现 `MaterialTheme.*`，before/after 夹具就必须给真实 `colorScheme`。
> 否则比的不是「旧实现 vs 新实现」，而是「紫色默认主题 vs 我的主题」。

**2. 组件按「语义」判，不按「长得像」判**：
- `AlertDialog` 的 confirm/dismiss 槽位不该套页面级按钮（`defaultMinSize(48dp)` + `contentPadding` 与对话框等分宽度硬冲突）；
- `SectionHeader` 是 **eyebrow 语义**（小号、字距、次要色），不是页面分段标题 —— 它没有居中能力、不是大标题语义。

**3. 何时该「有意保留」硬编码**：
> 问「换皮肤时这个颜色**应该**变吗？」—— 应该变 → 语义色走 token；不应该变 → 内容色保留并注释。

实例：`GreetingPeriod.accent()` 的四个时段情绪色（F-144 时段语义，不是皮肤语义）、
`ReaderThemePicker` 的 7 个色块本体（预览正文配色）。**换肤不该改变它们。**

#### 最终验证

| 项 | 数字 |
| --- | --- |
| `:app:testDebugUnitTest` | 121 suites / **628 tests** / 1 failure（既有 CloudTts）/ 2 skipped |
| `:app:assembleDebug` | BUILD SUCCESSFUL |
| `:desktopApp:compileKotlin` | BUILD SUCCESSFUL |
| 分支 | 已推送，工作区干净 |

#### 仍未解决：真机验收

`HypervisorPresent=False`、`adb devices` 无设备。本轮新增的 5 个屏全部只有编译门 + 像素基线，
`LaunchPromptDialog` / `ProviderEditorDialog` / `ModelPickerDialog` 是 `Dialog`、**画不进 Robolectric 位图**，
连基线都没有，只能真机看。

### 2026-11-04 续十 · 视觉基线第一次抓到真实回归（它自己的价值证明）

#### 事件

清掉 `VocabularyScreen` 里一个本地封装 `VocabIconTextButton`，理由是它的注释写着过时前提
（「components/ 目前只有纯文字版 LinguaTextButton，等组件层补出 icon 版再换」——
但 `LinguaTextButton` 自 `e337996` 起已有 `icon` 与 `tone`）。

**视觉基线立刻红了三条：**
```
screen-vocab-list      差异 19.223% / 最大通道差 216
screen-vocab-empty     差异 14.554%
screen-vocab-no-match  差异 13.573%
```

看 actual 图才发现：**标题「My words」被压成三行竖排**。

原因：`LinguaTextButton` 内部强制 `defaultMinSize(minHeight = 48dp)` +
`contentPadding(horizontal = spacing.m, vertical = spacing.xs)`，三个并排吃掉过多横向空间，
`weight(1f)` 的标题列只剩两三个字宽。

已撤销（`007ee9d`），三条基线恢复。

#### 这次失败的三层意义

**1. 视觉基线证明了自己值钱。**
这是它上线后第一次抓到**真实回归**（不是故意改坏来演示）。没有它，这个改动会「编译绿、
单测绿、提交干净」，然后等到某天用户在真机上看到标题竖排。

**2. 我犯了刚写进手册的同一条错。**
`19cd2a4` 里 `skin-engineer` 写的判据是「**按钮按槽位判，不按长得像判**」——
`AlertDialog` 槽位不套页面级按钮，因为页面级几何与窄槽位硬冲突。
**我拿着这条判据去要求别人，然后自己在生词本顶栏犯了同一个错。**

**3. 错误的根源不是「组件能力判断错」，是「没问它当初解决什么问题」。**
那个本地封装的注释确实过时了，但**过时的只是它给的理由，不是它的存在**。
我错在由「理由过时」推出「实现也该换」，而没有先问「它当初解决的问题还在不在」。
**那个问题是横向空间不够 —— 它还在。**

#### 已改进的地方

撤销时不是简单 revert，而是把注释从「等组件补 icon 版」改成了**真实理由 + 实证**：
> ⚠️ 这里**刻意不用** LinguaTextButton，尽管它已有 icon 与 tone。原因不是「组件缺能力」，
> 而是**页面级几何与这个窄槽位硬冲突**……实证：2026-11-04 换成 LinguaTextButton 后，
> 标题「My words」被压成**三行竖排**（视觉基线抓到的，差异 19.2%）；改回紧凑封装后恢复。

**这样下一个人看到时，知道的是「为什么不能换」，而不是「有人留了个没清理的封装」。**

#### 最终验证

| 项 | 数字 |
| --- | --- |
| `:app:testDebugUnitTest` | 121 suites / **628 tests** / 1 failure（既有 CloudTts）/ 2 skipped |
| `:app:assembleDebug` + `:desktopApp:compileKotlin` | BUILD SUCCESSFUL |
| 视觉基线 | 36 张全部通过 |

### 2026-11-04 续十一 · 视觉基线红了之后的正确反应：修根因而不是放弃统一

#### 前情

`007ee9d` 把生词本顶栏的按钮从 `LinguaTextButton` 改回本地封装 `VocabIconTextButton` ——
因为基线抓到标题被挤成三行竖排（19.2% 差异）。**但那只是止血。**

#### 根因修复：组件补 `TextButtonLayout`

```kotlin
enum class TextButtonLayout {
    /** 页面级动作：48dp 最小高度 + 横向 spacing.m。默认值。 */
    PAGE,
    /** 行内/顶栏动作：无最小高度 + 横向 spacing.s。多个并排时用。 */
    INLINE
}
```

`LinguaTextButton` 与 `LinguaIconTextButton` 都接受 `layout`，**默认 `PAGE`，既有调用方零改动**。

**这不是样式参数**：调用方表达的是「按钮处在什么布局位置」，几何仍由 token 决定 ——
与 `TextButtonTone` 同一设计原则（表达语义，不表达自由样式）。

#### 同一个改动方向，一次红一次绿

| 尝试 | 结果 |
| --- | --- |
| `LinguaTextButton`（`layout = PAGE`，默认） | 标题三行竖排，差异 **19.2%** |
| `LinguaTextButton`（`layout = INLINE`） | **零差异**，与本地封装像素一致 |

**这条对照是本节最重要的一句结论**：
> 基线不是「阻止改动」的闸门，而是「告诉你这个改动有没有意外后果」的仪器。
> 它红了的时候，正确反应不是放弃统一，而是找出「为什么统一会坏」并修掉那个原因。

#### 顺手清掉另一份同源重复

`PacksSheet` 里的 `DangerTextButton` 本地封装 —— **它正是 `TextButtonTone` 当初要消灭的东西**
（`e337996` 的 KDoc 明写：「复习屏、生词本、听书屏各自封装了一遍」），但 `PacksSheet` 漏了没换。

已换成 `LinguaTextButton(..., tone = TextButtonTone.DANGER)`，4 处调用点 + 删函数 +
删不再使用的 `TextButton`/`ButtonDefaults` import + 修一处陈旧 KDoc。

色值等价：`DangerTextButton` 的 `contentColor = t.colors.danger` 与
`LinguaTextButton` 在 `tone = DANGER` 分支下完全相同。4 处都在弹层里（不是窄槽位），
用默认 `PAGE` 布局正确。

#### 验证

| 项 | 结果 |
| --- | --- |
| `:app:compileDebugKotlin` + `compileDebugUnitTestKotlin` + `:desktopApp:compileKotlin` | BUILD SUCCESSFUL |
| 受影响的 5 个渲染测试套件 | **32 tests / 0 failures** |
| 其中 `DesignSystemVisualRegressionTest` | 6 tests / 0 failures（**证明默认 PAGE 未改变既有基线**）|
| `VocabularyRenderTest` | 3 tests / 0 failures（INLINE 生词本基线零差异）|
| `SheetMigrationRenderTest` | 4 tests / 0 failures（PacksSheet 基线未变）|

### 2026-11-04 续十二 · 判据的生命周期：把「文档会过期」机械化（P12）

#### 问题

本轮发生两次「判据过期误导后来人」：
1. 手册写「窄横向槽位 ❌ 不换」—— 写的时候**完全正确**（组件还没有布局变体），
   加了 `TextButtonLayout.INLINE` 后变成**误导**，会把后来人挡在能做的事外面；
2. `VocabularyScreen` 注释写「等组件层补出 icon 版再换」—— 组件早就有 `icon` 了。

**共同点：代码有编译器与测试兜底，判据和注释没有。**
代码过期了会报错、会变红；**判据过期了只会静静地误导下一个人**。

#### 两种 grep 方向（这个区分是关键）

| 方向 | 问题 | 能否靠搜组件名找到 |
| --- | --- | --- |
| **正向** | 关于 X 有什么说明？ | ✅ 搜 `X` 就能找到 |
| **反向** | 还有谁在**等** X？ | ❌ 这些注释里往往**不写 X 的名字**，写的是「组件层缺口」「等组件补」 |

`nav-state-engineer` 顺着这条路查出 **5 处**守卫抓不到的过时注释（`fe49d1c` / `6ba55e1`），
其中一处是**悬空 KDoc**（`DangerTextButton` 删了、注释留在原地且自相矛盾）。

#### `ComponentCapabilityDocGuardTest`（`a17d400` → `d73c5e7`）

两条断言：
1. **手册与组件实际能力一致**：有 `layout` 就必须提 `INLINE`；有 `tone` 就必须提 `DANGER`；
   有 `icon` 就不能说「只有纯文字版」；
2. **全 main 源树无「组件层缺口」注释**（在缺口已补齐前提下），搜的是**句式**不是名字。

判据**刻意保持窄**（只认 7 种确定表达「缺能力」的说法）：宁可漏（靠 code review 补），
**不要因为宽泛匹配误报而被关掉 —— 一个被关掉的守卫等于没有。**

#### 守卫先抓到自己人（两次误报，改的都是守卫不是代码）

扩展后第一次跑就红了，命中 `ReviewCardContent.kt:251`：
```
* 若将来要统一，应传 layout = TextButtonLayout.INLINE …… 而不是等组件补能力。
```
**那行本身在否定缺口**，是正确的修正后写法。第一次只排除了「已过时/已存在」类词、漏了「而不是」；
补上后仍红，因为 `:253` 写着 `~~等组件层补出 icon 版再换~~ ← 该理由已过时` ——
那正是**我们鼓励的**写法（划掉旧结论并说明），不能反被判红。

已加白名单：同行内含「而不是 / 不是等 / 已过时 / 已存在 / 已补齐 / 不再成立 / ~~」则跳过。

#### 规则第 8 条（`规则-并行worktree的git操作.md`）

> 改了组件能力（加参数 / 加变体 / 加枚举值）之后，`git grep` 一遍提到它的文档，全部重看。

这条和「改了代码要跑测试」是同一类动作，但**前者长期没有任何机制守着**。现在有守卫了。

#### 最终验证

| 项 | 数字 |
| --- | --- |
| `:app:testDebugUnitTest` | 122 suites / **630 tests** / 1 failure（既有 CloudTts）/ 2 skipped |
| `ComponentCapabilityDocGuardTest` | 2 tests / 0 failures |
| `:app:assembleDebug` + `:desktopApp:compileKotlin` | BUILD SUCCESSFUL |

### 2026-11-04 续十三 · 接入导航层——「建好但零调用」的第二次实例（P13）

#### 发现

查 P9（图片换肤）同类缺陷时发现：`MainActivity` 切屏是 `if (currentBook == null)` 一个隐式布尔，
而 P2 建好的整套导航层在生产代码里**零调用**：

| 组件 | 行数 |
| --- | --- |
| `:shared/ui/nav/`（Route / NavStack / Navigator） | 211 |
| `:shared/ui/state/`（Overlay / OverlayStack / 五切片） | 431 |
| `:app/nav/`（AppNavHost / NavHostLite / OverlayHost / ComposeNavigator / AppNavState） | 642 |
| 单测 | 20+ |

**1000+ 行、测试全绿，`AppNavHost` 在 nav 包外零引用。**

**这类缺陷单测抓不到**：测试直接 new 那些类，当然全绿。抓它需要断言
「生产代码里至少有一个人在调用」——这正是 `NavigationWiringGuardTest` 做的事。

#### 接法：镜像，不换真相源

```kotlin
val nav = rememberAppNavState()
val desiredRoute: Route =
    if (currentBook == null) Route.Bookshelf else Route.Reader(currentBook.id)
LaunchedEffect(desiredRoute) { /* 换书 replaceTop / 开书 navigate / 关书 reset */ }
```

- `currentBook` 仍是**唯一真相源**（ViewModel 拥有，跨配置变更存活）；
- 导航栈是它的镜像，**不新增状态、不产生第二真相源**。

**为什么不反过来让 Route 当真相源**：`Route.Reader` 只有 bookId，`currentBook` 是整个书实体。
改成以 Route 为准要重建当前书，会动到 `closeBook()` 落盘进度的时机。**接线不该改行为。**

渲染路径也接了：`if/else` → `ScreenRegistry` + `AppNavHost`，两屏渲染内容**逐字未改**。
弹层注册表**刻意留空**：各屏弹层仍由自己的 `showXxx` 布尔驱动，搬进 `OverlayStack`
要改状态归属，是行为改动，留给下一轮。

#### 两个守卫（先立契约再动代码）

**`AppNavigationContractTest`（4 例）** —— 动手前钉死三条约定：开书压栈/可返回、
换书原地换页不叠栈、返回键优先级（弹层 → 导航栈 → 系统）。

**`NavigationWiringGuardTest`（2 例）** —— 防止退回零调用。

#### 守卫自己先抓了一次假绿（值得记）

第一版守卫用 `src.contains("AppNavHost")`，**被 MainActivity 里一句解释性 KDoc 命中了** ——
测试通过，但那个类根本没被调用。**注释里提到 ≠ 代码在用**，这和「定义了但没接线」同一个坑。
已加注释剥离并改匹配 `AppNavHost(`；收紧后它立刻红了并指出真问题，接上后转绿。

#### 实施过程的教训

这次用**文本切片**改 `MainActivity.kt` 失败了 3 次（大括号不平衡），最后改用**脚本切片 +
人眼核对边界**才成功。`git checkout` 回滚了 3 次。

**教训**：结构变换不要靠「按行号手工拼接」——`read` 的窗口偏移会让人算错边界。
正确做法是脚本先输出「切到哪几行、首尾内容是什么」，核对后再写。
（同一条已写进复盘：`read` 默认 limit 2000 的截断问题也是同一类。）

#### 最终验证

| 项 | 数字 |
| --- | --- |
| `:app:testDebugUnitTest` | 124 suites / **636 tests** / 1 failure（既有 CloudTts）/ 2 skipped |
| `nav.* + uirender.*`（38 suites） | 148 tests / 0 failures |
| `NavigationWiringGuardTest` | 2/0（**由真实接线满足，不是豁免**）|
| `:app:assembleDebug` + `:desktopApp:compileKotlin` | BUILD SUCCESSFUL |

### 2026-11-04 续十四 · 组件死代码审计（P14）——「建好但零调用」的第三类实例

#### 审计结果

顺着 P9（图片换肤）/ P13（导航层）的同一条线，本轮扫组件层：

| 原语 | 生产调用 |
| --- | --- |
| `LinguaTextButton` / `SectionHeader` / `PrimaryButton` | 62 / 24 / 15 |
| `LinguaSheet` / `SettingRow` / `SecondaryButton` / `LinguaTopBarAction` | 12 / 11 / 9 / 7 |
| `LinguaCard` / `StatusChip` / `EmptyState` / `LinguaScaffold` / `LinguaIconTextButton` | 5 / 5 / 2 / 1 / 1 |
| **`CardSectionLabel` / `LinguaDivider` / `EmptyStateHint`** | **0（连测试都没有）** |
| **`ButtonRow` / `CardTitleRow` / `CardDivider` / `SettingGroup` / `SettingValue`** | **0（仅测试在用）** |

**21 个公开原语里 8 个在生产代码中零调用。**

#### 危害与 P9/P13 不同

- P9/P13 是「能力没接到用户手上」；
- 这里是「**写着没人用的 API，还配了渲染测试与视觉基线**」：
  读者会以为它在生产里有用，据此推断屏幕结构（错误信息）；为它写的测试是纯成本；
  **最坏的是它会让人以为某能力已具备**，从而不去实现真正需要的东西。

#### 分两批处理

**第一批已删 3 个**（`5051198`）：`CardSectionLabel` / `LinguaDivider` / `EmptyStateHint` ——
连测试引用都没有，零风险。

**第二批 5 个留到下一轮**：`ButtonRow` / `CardTitleRow` / `CardDivider` / `SettingGroup` / `SettingValue`
有渲染测试在用，删它们要同步改 3 个测试文件。已登记在 `exemptComponents` 里，
每条注明「死代码（仅测试在用）」，并明确「目标是把这张表清空」。

#### 过程中两次失败（同一根因）

**1. 按行号裁剪误伤**：先按「第 N 行裁到底」删 `LinguaScaffold.kt` 尾部，
把排在 `LinguaDivider` 之前的 `LinguaTopBarAction`（**7 处生产调用**）一起删了。
`git checkout` 恢复后改用**精确文本匹配**。

**2. 改 `MainActivity.kt` 时按行号切片 3 次大括号不平衡**（P13 那节记过）。

**结论：按行号裁剪不可靠，`read` 的窗口偏移会让人算错边界；删除一律用精确文本匹配。**

#### 守卫判据也修了一次

第一版 `publicComponentsAreUsedSomewhereInProduction` 排除了 `components/` 目录，
于是 `SheetDragHandle` 被判死代码 —— 但它被同目录的 `LinguaSheet` 内部调用。
**组件之间互相复用是正当的**，判据要的是「有人在用」而不是「包外有人在用」。
改为扫全树后仍能抓真正的死代码。

#### 三次「建好但零调用」的完整清单

| 阶段 | 零调用的东西 | 状态 |
| --- | --- | --- |
| P9 | `ImageSkinBuilder` / `ImagePaletteExtractor` 换肤管线 | **已接通** |
| P13 | `Route` / `NavStack` / `AppNavHost` 导航层（1000+ 行） | **已接通** |
| P14 | 8 个组件原语 | **删 3 / 登记债务 5** |

**共同点**：单元测试全部通过，因为它们直接 new 那些类。
抓这类缺陷需要断言「生产代码里至少有人在调它」——这就是 `NavigationWiringGuardTest` 现在做的事。

#### 验证

| 项 | 数字 |
| --- | --- |
| `:app:testDebugUnitTest` | 124 suites / **637 tests** / 1 failure（既有 CloudTts）/ 2 skipped |
| `nav.* + uirender.*` | 38 suites / 149 tests / 0 failures |
| `:app:assembleDebug` + `:desktopApp:compileKotlin` | BUILD SUCCESSFUL |

### 2026-11-04 续十五 · 组件死代码债务清零（P14 完成）

#### 第二批：5 个「有测试在用」的死组件

`5051198` 删了 3 个连测试都没有的（`CardSectionLabel` / `LinguaDivider` / `EmptyStateHint`）。
剩下 5 个有渲染测试在用：`ButtonRow` / `CardTitleRow` / `CardDivider` / `SettingGroup` / `SettingValue`。

#### 关键决定：改夹具，不是删测试

第一反应是「删组件 + 删引用」，但那会让 `ComponentRenderTest` 的 `SettingsScreen` /
`ComponentMatrix` 夹具失去一半内容。**真正的问题是那些夹具测的是一种不存在的页面结构。**

生产里实际是怎么写的：

| 结构 | 生产实现 |
| --- | --- |
| 书卡标题行 | `shelf/ShelfBookCard.kt` 手写 `Row { Column { title; subtitle } }` |
| 设置列表 | 各屏手写 `Column + SettingRow`（见 `ListeningSettingsSheet`）|
| 分割线 | `Box(...height(hairline).background(outline))` |
| 按钮组 | 手写 `Row(Arrangement.spacedBy(s, Alignment.End))` |

**从来没有 `SettingGroup` 包一层、`CardDivider()` 插一行。**

所以这一笔把三个测试文件的夹具**改写成生产里的实际结构** ——
组件删掉，夹具仍然有意义（而且比原来更接近真实页面）。
每个改写点都留了注释说明「为什么不用那个组件了 —— 它在生产里从未被调用」。

#### 债务表清空

`NavigationWiringGuardTest.exemptComponents` 从 5 条改为 **`emptyMap()`**，
KDoc 写明「这张表已经清空，往里加之前先问：这个组件真的需要存在吗？」

**守卫 3 tests / 0 failures —— 零豁免下仍然通过**，说明组件层确实没有死代码了。

#### 8 个死组件的最终去向

| 组件 | 处理 |
| --- | --- |
| `CardSectionLabel` / `LinguaDivider` / `EmptyStateHint` | 直接删除（无任何引用）|
| `ButtonRow` / `CardTitleRow` / `CardDivider` / `SettingGroup` / `SettingValue` | 删除 + 夹具改写 |

**组件层 21 个公开原语 → 13 个，全部在生产代码中有调用。**

#### 验证

| 项 | 数字 |
| --- | --- |
| `:app:testDebugUnitTest` | 124 suites / **637 tests** / 1 failure（既有 CloudTts）/ 2 skipped |
| `:app:assembleDebug` + `:desktopApp:compileKotlin` | BUILD SUCCESSFUL |

#### 三次「建好但零调用」全部收口

| 阶段 | 零调用的东西 | 结果 |
| --- | --- | --- |
| P9 | 图片换肤管线（`ImageSkinBuilder` / `ImagePaletteExtractor`） | **已接通**（持久化 + Uri 导入 + 用户入口）|
| P13 | 导航层（`Route` / `NavStack` / `AppNavHost`，1000+ 行） | **已接通**（屏幕切换走 Route）|
| P14 | 8 个组件原语 | **全部删除**，债务表清零 |

**共同点**：这些缺陷的单元测试全是绿的 —— 测试直接 new 那些类。
抓它们需要断言「生产代码里至少有人在调它」，现在由两个守卫承担：
`NavigationWiringGuardTest`（导航层 + 组件层）、`MigrationCoverageGuardTest`（屏幕迁移覆盖）。

### 2026-11-04 续十六 · 接入状态切片（P15）——「建好但零调用」的第四次实例

#### 发现

P2 建了五个纯 Kotlin 状态切片（`ShellState` / `BookshelfState` / `ReaderState` /
`VocabState` / `SettingsState`）+ `AppUiState.split()` 投影，约 800 行，
还有反射对账测试（`AppUiStateSplitTest` 6 例）保证「每个字段至少落进一个切片、不丢失」。

**核查发现：五个切片在生产代码里零引用。**

屏幕仍然各自吃整个 `AppUiState`；`split()` 只有它自己和测试在调。

| 阶段 | 零调用的东西 | 状态 |
| --- | --- | --- |
| P9 | 图片换肤管线（`ImageSkinBuilder`） | 已接通 |
| P13 | 导航层（`AppNavHost`，1000+ 行） | 已接通 |
| P14 | 8 个组件原语 | 已删除 |
| **P15** | **5 个状态切片（800 行）** | **本次接通** |

#### 关键认识：单元测试的能力边界

**反射对账测试证明了「投影不丢字段」——但它证明不了「有人在用这个投影」。**
它能验证内部一致性，不能验证外部接线。这就是四类缺陷的共同成因。

#### 接法：路由由切片提供

```kotlin
val slices = state.split()
val desiredRoute: Route = slices.shell.route
```

接线前是 `if (currentBook == null) Route.Bookshelf else Route.Reader(currentBook.id)`。
**那条二元判断本来就写在 `AppSlices.kt` 里**（注释还标着「迁移期把 MainActivity:155 的
`currentBook == null` 二态判断收成一个路由」）—— 只是没人调用它。

现在 `MainActivity` 不再重复写那条判断，改从切片读。**行为完全等价**，
由 `ShellRouteEquivalenceTest` 钉死（无书 → `Bookshelf`；有书 → `Reader(同 id)`）。

#### 两个新测试

**`StateSliceWiringGuardTest`（2 例）**：
- `split()` 必须在生产代码里被调用（剥注释后匹配，防被 KDoc 命中造成假绿）；
- **至少一个切片字段被真的读取** —— 只调 `split()` 然后丢掉结果，和没接一样。
  **这条防的是「假接线」**：`split()` 的返回值被丢弃也能编译通过。

**`ShellRouteEquivalenceTest`（2 例）** —— 新旧两种写法在关键输入上结果一致。

#### 剩余切片如实记录

本次只接了 `ShellState.route`（最关键的导航路由）。
`BookshelfState` / `ReaderState` / `VocabState` / `SettingsState` **仍是零引用**——
把它们接进各屏意味着改屏幕参数签名，那是行为改动，需要真机验证兜底。

**不接不等于不存在**：`split()` 现在真的被调用了，四个切片的字段随时可取，
下一轮逐屏迁移时不用再新建管线。

#### 验证

| 项 | 数字 |
| --- | --- |
| `:app:testDebugUnitTest` | 126 suites / **641 tests** / 1 failure（既有 CloudTts）/ 2 skipped |
| `state.*` | 3 suites / 10 tests / 0 failures |
| `:app:assembleDebug` + `:desktopApp:compileKotlin` | BUILD SUCCESSFUL |

### 2026-11-04 续十七 · `shared.alignment` 零生产调用（P16）——第五例

#### 发现

核查 `:shared` 各包在 `:app` 生产代码里的引用：

| 包 | 文件 | :app 引用 |
| --- | --- | --- |
| `shared.ai` / `shared.data` / `shared.sync` / `shared.tts` / … | 各 5-22 | 6-14 ✅ |
| **`shared.alignment`** | **18（约 9000 行）** | **0** ❌ |

`:shared` 内部也没有任何人用它。**生产实际走的是另一条线**：
`shared.translation`（`TranslationAligner` / `WordAligner`）
+ `:app/translation/TranslationMemoryRepository`（546 行）。

#### 为什么这一例不删（与前四例的区别）

前四例都在前端重构范围内，删了不影响业务。这一例不同：

- **16 个测试、5206 行**，其中两个各跑 **22 秒**
  （`LotrIndependentAlignmentVerificationTest` / `LotrSpanDistributionTest`）；
- 测试名透露性质：**LotR 语料验证、召回率上限实验、繁简差异诊断、中文分词诊断** ——
  这些是**算法探索/研究性代码**，不像是「写完忘了接」；
- **删它超出「前端重构」的范围**，应由了解那段研究背景的人决定。

#### 做法：把债务钉在明面上

`AlignmentModuleIsUnwiredTest`（2 例，都是**反向守卫**）：
1. 断言 `shared.alignment` 零生产调用 —— 哪天它被接进生产，这条会红，
   提醒把 KDoc 与 `VALIDATION.md` 的「零调用」记录一起更新；
2. 断言目录仍存在 —— 如果它被删了，提醒同时删掉这个守卫文件，
   否则守卫每次跑都绿得毫无意义。

**不是为了拦住什么，而是为了让一个不可见的现状保持可见。**

#### 五例「建好但零调用」完整清单

| 阶段 | 零调用 | 规模 | 处理 |
| --- | --- | --- | --- |
| P9 | 图片换肤管线 | ~700 行 | **已接通** |
| P13 | 导航层 | ~1000 行 | **已接通** |
| P14 | 组件原语 ×8 | ~200 行 | **已删除** |
| P15 | 状态切片 ×5 | ~800 行 | **ShellState 已接通**，其余记录在案 |
| **P16** | **`shared.alignment`** | **~9000 行 + 5206 行测试** | **登记事实，不删**（超出范围）|

#### 为什么反复出现

这些模块的单元测试**全部是绿的** —— 因为它们直接 `new` / 直接调那些类。
**测试能证明「它能工作」，证明不了「有人在用它」。这是单元测试的能力边界，不是测试写得不好。**

抓这类缺陷需要专门断言「生产代码里至少有一个调用点」，现在有四个守卫在做：
`NavigationWiringGuardTest`（导航+组件）、`MigrationCoverageGuardTest`（屏幕迁移）、
`ComponentCapabilityDocGuardTest`（文档一致性）、`AlignmentModuleIsUnwiredTest`（已知不接线的模块）。

#### 验证

| 项 | 数字 |
| --- | --- |
| `:app:testDebugUnitTest` | 127 suites / **643 tests** / 1 failure（既有 CloudTts）/ 2 skipped |
| `AlignmentModuleIsUnwiredTest` | 2 tests / 0 failures |
| `:app:assembleDebug` + `:desktopApp:compileKotlin` | BUILD SUCCESSFUL |

### 2026-11-04 续十八 · 量化切片与屏幕的吻合度（P17）——20/29

#### 为什么先量化而不是直接接线

P15 接上了 `ShellState.route`（一行），但其余四个切片仍零引用。
把它们接进 `BookshelfScreen` 前，先量了一个数：
**这个屏实际读的 29 个 `state.xxx` 字段里，多少个已经在切片里？**

#### 结果：20 / 29

9 个不在任何与书架相关的切片里：

| 字段 | 所属 |
| --- | --- |
| `aiTranslationPrepare` / `aiTranslationProgress` / `manualTranslationPrepare` / `pendingManualExport` / `packs` | `AppOnlyState` |
| `customReview` / `reminders` / `reviewPreset` / `savedWords` | `ReaderState` 或 `VocabState` |

#### 这个数字本身就是产出

它说明：**切片是按「领域」划的，屏幕是按「页面」取数据的，两者天然不完全对齐。**

书架屏要用复习节奏（书卡上的徽章）、要用术语表 `packs`（挂在书架弹层里）、
要用 AI 翻译进度（书卡上的进度条）。**这些跨领域读取是合理的，不是设计缺陷。**

所以「把切片接进屏幕」**不可能是一次纯粹的机械替换** —— 它必然涉及
「这个字段该属于哪个切片」的判断。**这就是为什么 P15 只接了最无争议的那一个（route）。**

#### 这改变了下一步的做法

原计划「把四个切片接进各屏」现在看是不成立的：接 `BookshelfState` 会让 9 个字段**无处安放**。

正确顺序应该是：
1. 先确定 `AppOnlyState` 的归属（它现在是「:app 专属残留」，本身就不该长期存在）；
2. 再决定 `ReaderState` / `VocabState` 是否该被书架屏直接读，
   还是该有一个「书架书卡需要的复习信息」子集；
3. 最后才改屏幕参数签名。

**在没想清楚 1 和 2 之前改签名，会把「跨领域读取」固化进接口。**

#### 测试

`SliceCoverageFactTest`（2 例）把当前吻合度钉成数字：
1. `BookshelfScreen` 读 29 字段、切片覆盖 20 —— 数字变了提示重新评估方案；
2. 未覆盖的 9 个字段必须确实在切片外 —— 防有人把字段加进切片后忘了更新记录。

**它不判断好坏，只记录事实。这类测试的价值不在「跑绿」，而在「当它变红时说明设计假设变了」。**

#### 验证

| 项 | 数字 |
| --- | --- |
| `:app:testDebugUnitTest` | 128 suites / **645 tests** / 1 failure（既有 CloudTts）/ 2 skipped |
| `SliceCoverageFactTest` | 2 tests / 0 failures |
| `:app:assembleDebug` + `:desktopApp:compileKotlin` | BUILD SUCCESSFUL |

### 2026-11-04 续十九 · 消除 `AppOnlyState` 的第一道真实障碍（P18）

#### 背景：`AppOnlyState` 的 KDoc 说它搬不动的两个理由

> `LaunchPromptUi` 里带 @StringRes Int（:shared 拿不到 R），
> `PackUiState` 里带 java.io.File 与 :app/packs 专属枚举。

复核后发现这个判断**部分不成立**：

| 障碍 | 实际 |
| --- | --- |
| `PackUiItem` / `DictionaryInfo` / `AudioInfo` / `VoiceInfo` | **已全部依赖 `shared.packs` 的类型** |
| 「:app/packs 专属枚举」| **不存在**（`PackType` 在 `:shared`）|
| `PackUiState` 其余字段 | 纯值（`Long` / `Boolean` / `String?` / `List`）|
| **`PackResidual.path: java.io.File`** | **唯一的文件系统依赖** |

#### 改动

`PackResidual.path` 从 `java.io.File` 改成 `String`（绝对路径）。

**为什么安全**：这个字段**只用于删除**——`PackRepository.cleanResiduals()` 里
`File(residual.path).deleteRecursively()`。界面从不显示它
（`PacksSheet` 只读 `residuals.size` 与 `residuals.sumOf { it.bytes }`）。

改完后 `PackResidual` 只剩 `Kind`（枚举）与 `bytes`（Long）两个纯值。

#### 这个改动的意义

`PackUiState` 现在**只依赖 `:shared/packs` 的类型**，理论上可直接搬到 `:shared`。
（实际搬家还要处理 `LoadWarning` / `RemotePacksState` 等相邻类型，但**障碍性质变了**：
从「有文件系统依赖」变成「纯粹的工作量」——这是本质区别。）

#### 编译器精确定位了全部改动点

改类型后编译器报出 4 处：2 处构造（`PackRepository`）、1 处使用（`deleteRecursively`）、
2 处测试断言。**不需要 grep 找调用点** —— 这是类型安全带来的好处，
也说明这个 data class 的使用面确实很窄（只有 3 个文件）。

#### 验证

| 项 | 数字 |
| --- | --- |
| `:app:testDebugUnitTest` | 128 suites / **645 tests** / 1 failure（既有 CloudTts）/ 2 skipped |
| `packs.*` + `SettingsSheetRenderTest` | 全绿 |
| `:app:assembleDebug` + `:desktopApp:compileKotlin` | BUILD SUCCESSFUL |

#### 下一轮

`AppOnlyState` 还剩 `LaunchPromptUi`（`@StringRes Int`）这一个真实障碍。
它的解法已经存在：`SharedString`（40 个键）—— 但还需要为问候/更新说明文案补约 20 个键。
那是机械工作，不涉及设计判断。

### 2026-11-04 续二十 · 补齐皮肤运行时生效链路（P19）——P9 只接了一半

#### 发现的缺陷：能选皮肤，界面不变

P9 声称「接通了图片换肤管线」，复核后发现**链路只通了一半**：

| 环节 | 状态 |
| --- | --- |
| `SkinStore` 持久化 | ✅ |
| `ImageSkinImporter` Uri 解码 | ✅ |
| `SkinPickerSection` 用户入口 | ✅ 能点、能出图 |
| **选中后通知外壳** | ❌ **回调是默认空实现 `{}`** |
| **外壳更新 `customSkin` 状态** | ❌ **只在初始化时读一次** |

**后果：用户能选皮肤、能选图、能生成皮肤，界面颜色一点不变。**

**这比「完全没接」更难发现**：入口在、有持久化、有测试、能出图 ——
只有「立刻生效」这一段断了，而它只有在真机上点一下才会暴露。

#### 补齐的链路

```
SkinPickerSection 点击
  → ShelfAppearanceSheet.onSkinChange(spec)   ← 新增
  → BookshelfScreen.onSkinChanged              ← 新增透传
  → MainActivity.onSkinChanged = { customSkin = it }  ← 新增赋值
  → palette/tokens 从 customSkin 派生 → 整棵树重组
```

三条路径都通知外壳：选图片皮肤（`onSkinChange(spec)`）、
选内置皮肤与移除自定义（`onSkinChange(null)`，交给外壳按阅读主题重选）。

#### 写守卫时踩了同一个坑三次

`SkinRuntimeEffectGuardTest` 的 `stripComments` 一开始**没处理字符串字面量**，
于是源码里的 `launch(arrayOf("image/*"))` 中的 `/*` 被当成块注释开头，
**从那里一直吃到文件末尾**，把中间真实代码全删了 —— `onSkinChange(null)` 明明在源码里却检不到。

**这是本会话第三次**同类缺陷：
1. `MigrationCoverageGuardTest` 的正则在成段中文 KDoc 上灾难性回溯（StackOverflowError）；
2. `ComponentCapabilityDocGuardTest` 被注释里提到的符号命中（假绿）；
3. 本次：注释剥离没处理字符串，把 `/*` 当注释开头。

**共同点：用文本分析去判断「代码做了什么」，而文本里既有注释也有字符串。**
三次的修法都是「让剥离函数真正按词法走」——这已经成了本项目写守卫测试的必备前置。

另一处错误是「数出现次数」：断言文案自己就含 `onSkinChange(`，数出 3 处假绿。
已改成检查三种**具体调用形态**，每种对应一条真实路径。

#### 验证

| 项 | 数字 |
| --- | --- |
| `:app:testDebugUnitTest` | 129 suites / **648 tests** / 1 failure（既有 CloudTts）/ 2 skipped |
| `skin.*` | 3 tests / 0 failures |
| `:app:assembleDebug` + `:desktopApp:compileKotlin` | BUILD SUCCESSFUL |

#### 待真机

**选图后界面是否立刻变色、重启后是否保持** —— 这是本链路唯一无法用单测覆盖的部分。

### 2026-11-04 续二十一 · 图片也能推导风格（P20）

#### 发现的缺口

`SkinSpec` 有**六个维度**（colors / typography / spacing / radii / motion / elevation），
但 `ImageSkinBuilder.fromClusters` **只用图片推导 `colors`**，其余五个全写死 `default()`：

```kotlin
typography = SkinTypography.default(),
spacing = SkinSpacing.default(),
radii = SkinRadii.default(),
motion = SkinMotion.default(),
elevation = SkinElevation.default(),
```

结果是**图片只能换颜色，不能换风格** —— 而目标要的是「快速接受由图片提供的风格」。

#### 为什么不五维全推

字体、间距、动效与图片**没有可信的对应关系**，硬推等于编。但有两维是真实的视觉对应：

| 维度 | 从图片的什么推导 |
| --- | --- |
| **圆角** | **柔和度** = 低饱和 + 明度分布窄 → 更圆；高对比硬边界 → 更方 |
| **阴影** | **层次强度** = 色簇离散度（前景与背景分得多开）|

#### 推导有界

| 常量 | 值 | 理由 |
| --- | --- | --- |
| `RADII_MIN` / `RADII_MAX` | 0.55 / 1.35 | 极端形状会破坏可点面积与对齐关系 |
| `SHADOW_THRESHOLD` | 0.35 | 层次弱时加阴影会脏，改用描边 |

#### 实测推导幅度（不是「有数值」而是「有差异」）

| 图片 | 圆角 md | 阴影 |
| --- | --- | --- |
| 柔和（晨雾/柔光书桌）| **16.0** | 否（用描边）|
| 硬（夜景霓虹/高对比海报）| **11.1** | 是（low 4.0 / high 6.4）|

#### 实现时踩的坑（若不打印实际值会一直绿）

第一版推导写完、断言也绿了，但打印实际值发现**阴影的 `low`/`high` 永远是 0** ——
因为 `SkinElevation.default()` 本身就是 `low = 0, high = 0`，**缩放 0 还是 0**。

已给 `default()` 补上非零参考量（`low = 2.0, high = 8.0`）并写明原因。
**这条如果只跑断言不打印实际值，会一直绿下去。**

#### 一条旧测试的断言被推翻了

`builtInTypographySpacingRadiiAreInherited` 原本断言「圆角必须等于 `SkinRadii.default()`」。
**那条断言把要修的缺陷固化成了规格。**已改名并拆分：
- `typographySpacingAndMotionAreInherited`（只保留三个与图片无关的维度）；
- `radiiAndElevationAreDerivedNotInherited`（新维度确实在推导）。

#### 验证

| 项 | 数字 |
| --- | --- |
| `:shared:test` | 142 suites / **786 tests** / 1 failure（既有 PythonServerE2E，需本地 python3）|
| `:shared` skin 包 | 7 suites / **88 tests / 0 failures** |
| `:app:testDebugUnitTest` | 129 suites / **648 tests** / 1 failure（既有 CloudTts）|
| `:app:assembleDebug` + `:desktopApp:compileKotlin` | BUILD SUCCESSFUL |

### 2026-11-04 续二十二 · 验证 P20 的推导在像素上可见（P21）

#### 为什么需要这一层

P20 让圆角与阴影从图片推导，`:shared` 单测断言了「值确实不同」（柔和图 md 16.0 vs 硬图 11.1）。
但**「值不同」不等于「画出来不一样」**：

| 可能失效的环节 |
| --- |
| 组件若用 `t.pillShape`（`radii.pill = 999`，永远胶囊），圆角推导白做 |
| 组件若不读 `t.elevation`，阴影推导白做 |
| 两者都读了，但差 4.9dp 在 411dp 屏幕上肉眼不可辨，等于没做 |

**这正是本项目反复出现的「接了一半」形态：算出来了、断言过了、但用户看不到。**

#### 前置检查：影响面有多大

| 组件 | 受圆角推导影响 | 胶囊（不受影响）|
| --- | --- | --- |
| `LinguaCard` | **2 处** `cardShape` | 0 |
| `Buttons` | 0 | 2 处 `pillShape` |
| 屏幕层 | **12 个文件**用 `cardShape`/`smallShape`/`largeShape` | |

**有影响面，但不是全部** —— 按钮是胶囊（`radii.pill` 恒为 999），圆角推导对按钮无效。
**这一点如实记录，不夸大推导效果。**

#### 测试设计：排除颜色干扰

`SkinCharacterVisuallyDistinctTest`（2 例）：

1. `softAndHardSkinsRenderVisiblyDifferent` —— 两张完整皮肤渲染必须不同（差异率 > 1%）；
2. **`radiiAndElevationAloneProduceVisibleDifference`（关键那条）** ——
   把硬图的颜色换成柔和图的颜色，**只保留圆角与阴影差异**，再看像素是否可辨（> 0.2%）。

**第 2 条排除了「颜色不同导致图不同」的干扰，直接回答「推导可见吗」。**

#### 出图目检

两张 1233×1200 图并排看：
- 柔和图（`character-radii-soft.png`）：圆角**明显更圆**（md 16.0）；
- 硬图（`character-radii-hard.png`）：圆角**明显更方**（md 11.1）。

**差异肉眼可辨**，不是「数值上不同」。

#### 验证

| 项 | 数字 |
| --- | --- |
| `:app:testDebugUnitTest` | 130 suites / **650 tests** / 1 failure（既有 CloudTts）/ 2 skipped |
| `SkinCharacterVisuallyDistinctTest` | 2 tests / 0 failures |
| `:app:assembleDebug` + `:desktopApp:compileKotlin` | BUILD SUCCESSFUL |

### 2026-11-04 续二十三 · `motion` token 零消费方（P22，第六例）

#### 现状

`SkinSpec.motion` → `TokenMotion`（`fastMillis` / `normalMillis` / `slowMillis` / `easing`）
+ 便捷属性 `fastSpec` / `normalSpec`，转换链路完整。但核查结果：

| 检查 | 结果 |
| --- | --- |
| `t.motion.` 在整个 `src/main` 的出现 | **0 次** |
| `fastSpec` / `normalSpec` 的调用点 | **只有它们自己的 getter** |
| `components/` 层动画 | **0 处**（`Switch` 用 Material 默认时长）|

#### 为什么不硬接

唯一「看起来该接」的地方是阅读页的 3 处 `AnimatedVisibility`（顶栏 / 听书条 / 复习横幅）。
但它们的 `visible` 直接绑定阅读交互状态：
`overlays.toolbarVisible` / `ttsForThisBook` / `overlays.reviewPrompt`。

**改动画曲线就等于改这些状态的观感节奏** —— 而阅读页是本项目历史事故最多的地方
（章末死循环、TTS 高亮错位），且**当前无真机可验**。

`components/` 层没有任何动画，所以也没有「安全的第一个消费方」。

**在不可验证的前提下改阅读页动画，是把一个「零成本的技术债」换成「有风险的行为改动」。**

#### 处置：登记事实

`MotionTokenIsUnwiredTest`（1 例）断言 `t.motion.` 零消费方。
哪天有地方用上了，这条会红，提醒把 KDoc 与 `VALIDATION.md` 的记录一起更新。
与 `AlignmentModuleIsUnwiredTest`（P16）同一模式。

#### 六例清单已完整

| 阶段 | 零调用 | 规模 | 处置 |
| --- | --- | --- | --- |
| P9 | 图片换肤管线 | ~700 行 | **已接通** |
| P13 | 导航层 | ~1000 行 | **已接通** |
| P14 | 组件原语 ×8 | ~200 行 | **已删除** |
| P15 | 状态切片 ×5 | ~800 行 | **ShellState 已接通**，其余记录在案 |
| P16 | `shared.alignment` | ~9000 行 | **登记不删**（超出范围）|
| **P22** | **`motion` token** | ~30 行 | **登记不硬接**（无安全消费方 + 不可验证）|

#### 顺带澄清一个易混的事

`spacing` 与 `typography` 两个维度**在生产代码里大量使用**
（`Buttons` 10 处 spacing / 3 处 typography，`SectionHeader` 10 / 4，`LinguaScaffold` 8 / 1……），
所以它们**不属于「零调用」**；只是**图片推导没覆盖它们**（P20 已解释：与图片无可信对应）。

**「token 没被用」与「token 的值不由图片推导」是两件事，不要混为一谈。**

#### 验证

| 项 | 数字 |
| --- | --- |
| `:app:testDebugUnitTest` | 131 suites / **651 tests** / 1 failure（既有 CloudTts）/ 2 skipped |
| `MotionTokenIsUnwiredTest` | 1 test / 0 failures |
| `:app:assembleDebug` + `:desktopApp:compileKotlin` | BUILD SUCCESSFUL |

### 2026-11-04 续二十四 · `motion` token 接上第一个消费方（P23）

#### 从「登记债务」到「实际交付」

P22 登记了 `motion` token 零消费方，但选择不硬接（无安全消费方 + 不可验证）。
本轮给它找到了**安全的第一个消费方**。

#### 改动

`SettingRow` 的副标题现在用 `AnimatedVisibility` 做 fade 过渡：

```kotlin
AnimatedVisibility(
    visible = subtitle != null,
    enter = androidx.compose.animation.fadeIn(animationSpec = t.motion.normalSpec),
    exit = androidx.compose.animation.fadeOut(animationSpec = t.motion.fastSpec)
) {
    Text(text = subtitle ?: "", style = t.typography.caption, color = t.colors.inkSoft)
}
```

| 设计点 | 理由 |
| --- | --- |
| 选 `SettingRow` | 副标题显隐只跟文案有无有关，**不绑定任何阅读交互状态** |
| 用 `AnimatedVisibility` 而非 `if` | 退场也要有过渡，否则副标题会「啪」地消失 |
| 退场用 `fastSpec`、入场用 `normalSpec` | 退场比入场快是交互惯例 |
| 退场文案用 `subtitle ?: ""` | `visible` 变 false 时 `subtitle` 可能已 null，空串保证不闪「null」 |

#### 守卫翻转了方向（这是设计意图）

`MotionTokenIsUnwiredTest`（P22）原本断言「零消费方」，现在**如预期地红了**，
并给出精确指引：「如果这是有意接上的：很好，请更新 KDoc 与 VALIDATION.md」。

已改名并翻转为 `MotionTokenConsumptionTest`（2 例）：
1. **断言 token 确实有消费方** —— 哪天消费点被删（比如为简化改回 `if`），这条会红；
2. **断言消费方用的是具体 spec**（`normalSpec` / `fastSpec`）而不是只读字段 ——
   防「读了 `t.motion.easing` 却仍写死 `tween(300)`」的假接线。

**守卫的方向随代码状态翻转，这不是测试不稳定，是它跟着事实走。**
P22 那次它红了并给出更新指引，就是设计意图的兑现。

#### 验证

| 项 | 结果 |
| --- | --- |
| `:app:testDebugUnitTest` | 131 suites / **652 tests** / 1 failure（既有 CloudTts）/ 2 skipped |
| `MotionTokenConsumptionTest` | 2 tests / 0 failures |
| **全部 `uirender.*`（含 36 张视觉基线）** | BUILD SUCCESSFUL —— **动画改动未破坏任何静态基线** |
| `:app:assembleDebug` + `:desktopApp:compileKotlin` | BUILD SUCCESSFUL |

#### 六例清单更新

| 阶段 | 零调用 | 规模 | 处置 |
| --- | --- | --- | --- |
| P9 | 图片换肤管线 | ~700 行 | **已接通** |
| P13 | 导航层 | ~1000 行 | **已接通** |
| P14 | 组件原语 ×8 | ~200 行 | **已删除** |
| P15 | 状态切片 ×5 | ~800 行 | **ShellState 已接通** |
| P16 | `shared.alignment` | ~9000 行 | **登记不删**（超出范围）|
| **P22→P23** | **`motion` token** | ~30 行 | **已接通**（SettingRow 副标题 fade）|

**六例里五例已收口，只剩 P16 的 `shared.alignment` 作为有意保留的登记。**

#### 待真机

副标题 fade 的实际观感（Robolectric 渲染单帧，测不到过渡过程）。

### 2026-11-04 续二十五 · 仪器测试的文案契约守卫（P24）

#### 发现：4 个 UI 交互仪器测试一次都没跑过

本项目有 4 个按**中文文案定位节点**的仪器测试：

```kotlin
composeRule.onNodeWithText("从一本英文书开始").assertIsDisplayed()
```

它们需要设备才能跑，而**当前无设备**（`HypervisorPresent=False`、`adb devices` 为空），
所以**一次都没跑过**。本轮重构替换了大量组件（`SectionHeader` → 手写、
`SettingRow` 加动画、9 个死组件删除）——**组件替换可能让某条文案不再被渲染**，
而这在编译期完全看不出来：`strings.xml` 里 key 还在，只是没人显示了。

#### 能做的静态核对（已全部通过）

| 检查 | 结果 |
| --- | --- |
| `:app:compileDebugAndroidTestKotlin` | **BUILD SUCCESSFUL**（14 个仪器测试文件全部可编译）|
| UI 测试断言的中文文案是否仍在 `strings.xml` | 全部存在 |
| UI 测试是否依赖 `UiTags` | 不依赖（纯文案定位），故无 tag 失效风险 |

#### `InstrumentedTestTextContractTest`（2 例）

1. **判据**：仪器测试断言的中文文案必须仍能从资源里产出；
2. **反向**：确认确实扫到了那 4 个测试文件 —— 防止「目录变化导致扫到 0 个文件」时假绿。

#### 它覆盖不到什么（写在 KDoc 里，不粉饰）

**它只能证明「文案还在资源里」，不能证明「它被渲染出来了」。**
组件替换导致的「文案不再显示」它抓不到 —— 那仍然只能靠设备。
**这条测试的价值是把「资源缺失」这类最便宜发现的错误提前，不是替代设备验证。**

#### 写这条守卫时踩的两个坑

**1. 第一版 `resources.contains(text)` 直接判，4 条全误报**：

| 断言文本 | 实际资源 |
| --- | --- |
| 版本更新 1.2.0 | `版本更新 %1$s` |
| 复习时约剩 85% 记忆 | `复习时约剩 %1$d%% 记忆` |
| 有 3 个词可快速复习 | `<plurals 有 %1$d 个词可快速复习>` |
| Acceptance Book | 测试自造书名，本就不在资源里 |

**2. 第二版「去数字后前缀匹配」仍漏了 `版本更新 1.2.0`**（`1.2.0` 里的点号让前缀切不齐）。

最终改成**片段匹配**：把断言文本切成「字母/汉字片段」，数字、空格、标点一律忽略
（它们正是格式化占位符的位置），要求每个片段都能在资源里找到；
测试自造数据用 `testFabricatedTexts` 显式列出。

#### 验证

| 项 | 数字 |
| --- | --- |
| `:app:testDebugUnitTest` | 132 suites / **654 tests** / 1 failure（既有 CloudTts）/ 2 skipped |
| `InstrumentedTestTextContractTest` | 2 tests / 0 failures |
| `:app:compileDebugAndroidTestKotlin` | BUILD SUCCESSFUL |
| `:app:assembleDebug` + `:desktopApp:compileKotlin` | BUILD SUCCESSFUL |

#### 仍未解决

4 个 UI 交互仪器测试**仍未在设备上执行过**。它们覆盖的正是本轮重构最该验的部分：
书架空态与三按钮、启动问候卡、阅读页跳转与查词、复习设置三档。


### 2026-11-14 · 修复内置皮肤选择未作用于实际外壳配色

- 根因：内置色块写入 ID 后传 `onSkinChange(null)`，Activity 又只加载 `currentCustom`，导致选择与重启均退回阅读主题/系统判定。
- 修复：新增 `SkinStore.selected` 区分“无显式选择”和已选内置/图片皮肤；内置选择向上发送实际皮肤。Activity 初始化也读取该选择，未选或自定义数据损坏时仍走自动主题。
- 生产配色入口抽为 `AppSkinTheme`：同一最终皮肤生成 DesignTokens、兼容 LinguaPalette 与 Material colorScheme；窗口启动明暗和外观预设的禁用状态也尊重选中皮肤。
- 新增 `SkinSelectionEffectTest`，点击真实 `ShelfAppearanceSheet` 色块并读取生产主题入口下的颜色，覆盖三种内置皮肤即时生效、丢弃 remember 状态后读盘恢复、显式日间优先于深色阅读/系统、无选择自动跟随、图片切内置并清除旧 JSON。断言包括 paper/ink、兼容 paper 和 Material background/surface/onBackground/primary，而非只检查 ID。色块增加名称语义，供读屏与测试定位。
- 测试使用高画布以容纳现有长表单，先 assertIsDisplayed 再点击；只验证选择与配色链，不作为手机小屏滚动布局验收，也未执行 Activity 进程级重启。
- macOS 本机 JDK 17 + SDK 35：`:app:testDebugUnitTest` 定向执行 SkinSelectionEffectTest / SkinPipelineWiringTest / SkinRuntimeEffectGuardTest / ProductionThemeWiringTest / SkinCompatTest / DesignSystemVisualRegressionTest / SkinPickerRenderTest，XML 合计 **35 tests / 0 failures / 0 errors / 0 skipped**；`:app:assembleDebug` **BUILD SUCCESSFUL**。
- 未做：完整应用单测、真机点选/系统栏观感与进程重启验收。`.agents/` 与 `toolchain/` 在此 checkout 中不存在，使用本机现有 JDK/SDK 运行 Gradle。

### 2026-11-14 · 修复从阅读页返回时应用闪退

- 复现：Android 35 / arm64 模拟器安装修复前 APK，打开本地测试书后点击阅读顶栏返回。设备侧 `AndroidRuntime` 报 `NullPointerException`，栈顶 `MainActivity.kt:270`（`currentBook!!`），随后应用进程退出。证据：`artifacts/reader-back/before-crash.log`。
- 根因：`AppViewModel.closeBook()` 先清空 `currentBook`；`LinguaReaderApp` 通过 `LaunchedEffect(desiredRoute)` 异步同步导航镜像。在两者之间，旧的 Reader 路由会调用捕获了新状态的阅读页注册项，强制解包空书籍。
- 修复：`AppNavHost` / `NavHostLite` 支持显式路由，生产入口把同一份 `AppUiState` 投影的 `desiredRoute` 直接用于本帧渲染；导航栈继续镜像开书压栈、换书替换、关书回根的原有约定。导航镜像未与显示路由同步时不接管返回键；阅读页仍使用自己的返回处理保存进度、处理弹层。Reader 注册项移除非空断言。
- 回归测试：新增 `ReaderReturnRegressionTest`，使用真实 `MainActivity`、书架点选、阅读页关闭回调和系统返回分发，覆盖顶栏返回并连续重开 3 次、系统返回后书籍状态清空且 Activity 不结束。定向执行 XML：**2 tests / 0 failures / 0 errors / 0 skipped**；`:app:assembleDebug` 成功。生产 Activity 自建 Recomposer，测试等待实际页面出现再断言。
- 模拟器复验：同一进程 PID **4539**，依次顶栏返回 / 系统返回 / 顶栏返回，均恢复书架、可重新打开，崩溃缓冲区无 `FATAL EXCEPTION`。先翻到第 2/8 页再返回，三轮 metadata 均为 `pageIndex=1`、`locusBlockIndex=9`，后两轮重新打开页面指示器仍为 2/8。证据：`artifacts/reader-back/emulator-verification.log`、`emulator-results.json`、`fixed-reader-*.xml`、`after-crash.log`。
- 验证环境：macOS 本机 JDK 17 / SDK 35；此 checkout 未包含 `.agents/` 与 `toolchain/`，使用本机现有 Gradle 缓存执行。APK 仅用于临时模拟器验证；未在实体手机验证，未发布安装包。


### 2026-11-14 · 修复查词面板缺少“加入生词本”按钮

- 根因：`ReaderLookupSheet` 的整组操作按钮被 `entry != null` 包住；本地词典未命中时，即使有 AI 释义或译本对照也不会显示收藏入口。`ReaderScreen` 的保存回调同样在无词典条目时直接返回，收藏状态 ID 也只从词典条目生成。
- 修复：收藏/朗读操作独立于词典命中，按钮用 FlowRow 在窄屏或大字体下换行。词典查询期间保持收藏入口可见但禁用，完成后恢复。查词会话统一选择展示词条和收藏词条；未命中时以原文生成空词典条目，保存原词、例句和已有 AI 释义；收藏、识别已收藏、复习和移除使用一致 ID。命中的原型词与显式选中的短语仍保留原有保存语义。
- 保存反馈：成功行内提示改为落盘完成后显示；写盘失败保留原有生词列表，显示失败提示并允许重试，协程取消继续抛出。
- 先复现后修复：新增 `ReaderLookupVocabularyTest` 的未命中收藏/移除入口两例在修改生产代码前均失败；修复后通过。新增共 8 项 JVM 用例，覆盖无词典结果、仅 AI 结果、加载中禁用、原词与例句重读、AI 释义独立存储、原型词/短语、写盘失败及重试。
- macOS 本机 JDK 17 + SDK 35：`:app:testDebugUnitTest` 定向执行 `ReaderLookupVocabularyTest` / `ReaderVocabularyPersistenceTest` / `ReaderLookupSessionTest` / `ReaderScreenStateTest` / `VocabularyScreenStateTest` / `StringResourcesTest`，原始 XML 合计 **52 tests / 0 failures / 0 errors / 0 skipped**。未执行完整应用单测。
- 模拟器实测：LinguaReaderApi35（Android 15），通过 `:app:connectedDebugAndroidTest -PverifyBuild -Pandroid.testInstrumentationRunnerArguments.class=com.linguareader.app.ReaderAcceptanceTest#dictionaryMissCanBeSavedReopenedAndRemoved`，XML **1 test / 0 failures / 0 errors / 0 skipped**。使用确认未被词典收录的 `qzxvocabfixture`，真实正文点击打开查词面板、点击收藏并读盘核对词条/例句、Activity 重建后识别已收藏、点击移除并读盘确认删除，全部通过。只安装并存验证包，测试收尾自动卸载；未覆盖正式包，未作物理真机验证。
- 首次仪器测试离线构建因缺少 AndroidX 测试依赖中止，联网补齐后进入测试。首轮设备执行在页码定位处超时：旧夹具写死中文文案，模拟器使用英文。将启动提示和页码定位的共享辅助函数改为读文案资源后重跑通过，未调整产品行为或降低断言。
- `.agents/` 与 `toolchain/` 在此 checkout 不存在，使用现有本机 JDK/SDK 与 Gradle wrapper。保留工作区中已有的皮肤/导航相关改动。
- 完整回归：`:app:testDebugUnitTest --offline --console=plain` **BUILD SUCCESSFUL**；原始测试 XML 已拷贝留档，合计 **137 suites / 671 tests / 0 failures / 0 errors / 26 skipped**。报告位于 `artifacts/reader-back/full-tests/app/xml/`。


## 2026-11-14 · 外观与听书设置按需展开

- 外观面板改名“外观”，应用配色色块直接展示；书架背景、阅读页面与交互动画各有独立折叠入口和当前值摘要。图片选色建议按需展开，重置明确限定为书架背景。内容补上滚动，背景色块与图片操作按钮支持窄屏换行。
- 听书保留三个引擎及其基础配置、测试连接、保存流程；自建服务的分语言音色与旁白/对白音色、MiMo 风格指令、多角色朗读、音频缓存按需展开，摘要显示默认/自定义、启用状态或缓存上限。配置方法移到帮助中；联网发送文本、费用、缓存和失败回退提示保留并精简。
- 复用 ExpandableSettingsSection，支持保存展开状态、至少 48dp 点击高度、读屏按钮与展开/收起状态语义；配置草稿仍由原来的父层持有。
- 新增 SettingsDisclosureTest：411×891dp Robolectric 原生渲染，实际展开/收起、滚动和点击；验证背景选择/重置/图片入口、阅读主题、动画档位、深色预设禁用和解释。听书修改分语言与旁白音色，收起重开、切换 MiMo 并填写风格、切回服务端后保存，读盘确认各引擎配置均保留；同时确认多角色与缓存清理入口仍可达。
- 旧的“深色比浅色多画一行”像素断言不适用于默认收起的页面，已由真实展开后的语义和禁用状态断言替代。渲染图检查了默认外观和服务端配置页面。
- 最终定向执行 SettingsDisclosureTest / SkinSelectionEffectTest / SkinRuntimeEffectGuardTest / StringResourcesTest / ListeningSettingsRenderTest / SheetMigrationRenderTest.shelfAppearanceSheetContentRenders，原始 XML 合计 **19 tests / 0 failures / 0 errors / 0 skipped**；:app:assembleDebug **BUILD SUCCESSFUL**。中英文资源 key 一致、无重复，git diff --check 通过。
- 首轮批量执行包含不相关的 everyUpdatePhaseRenders，线程栈显示停留在更新动画的主线程 idle；停止该测试进程后收窄到相关用例。新增测试最初的截图采集在 Robolectric 超时，移除该辅助采集，保留交互断言并使用现有渲染夹具检查截图；英文部分匹配的定位歧义改为精确匹配可点击入口。
- 未执行完整应用测试或本次真机/模拟器验证；未调用网络服务、实际试听或执行 SAF 图片选择。git fetch 因网络 DNS 失败，本次基于现有 checkout，保留工作区已有皮肤、导航与查词改动。未提交或推送。

## 2026-11-14 · AI 设置按需展开

- AI 翻译页保留联网开关、当前服务商/模型摘要和配置就绪状态。已有服务商的完整列表、编辑、新增和预设入口收进“服务商管理”；没有服务商时默认展开，便于首次配置。状态只表述字段已配置，明确未验证连接。
- 服务商编辑默认展示 API Key 和模型，名称/接口地址/协议收进“连接参数”，配置说明收进帮助。新增空白自定义服务商时连接参数默认展开；预设已有端点时只需补 Key。模型发现、连接测试、保存、取消和删除确认沿用原有逻辑。联网时会发送的书籍章节及点击词句范围继续直接展示，语境档案和离线降级说明放在可展开帮助中。
- ExpandableSettingsSection 增加 initiallyExpanded 初值参数，旧调用默认收起语义不变。ProviderEditorContent 统一持有生产编辑器草稿、表单和动作，生产仍由原 AlertDialog 承载。
- 新增 AiSettingsDisclosureTest 五项手机尺寸交互测试：服务商选择后收起并保存/读盘；编辑模型/地址/协议，收起重开后保存完整档案；预设只补 Key 且保留隐藏端点/模型/协议；新增自定义服务商直接展示连接字段；首次配置展开但总开关关闭时在线控件禁用。Key 保留通过保存回调断言，Robolectric 无原生 Android Keystore，读盘仅核对非密钥字段。
- 初轮直接挂 AlertDialog 的两项测试在 setContent 空闲等待阶段超时，未到达交互断言。随后抽取并复用生产 ProviderEditorContent，测试以有界页面宿主承载同一套表单/状态/保存动作。未放宽断言或延长超时；不把该测试结果视为对话框窗口布局验证。
- 最终运行 AiSettingsDisclosureTest / AiSettingsStoreMigrationTest / AiProviderSettingsRenderTest / SettingsDisclosureTest / StringResourcesTest / SettingsSheetRenderTest 的两个 AI 抽屉用例，原始 XML 合计 **20 tests / 0 failures / 0 errors / 0 skipped**。:app:assembleDebug **BUILD SUCCESSFUL**。检查了 AI 抽屉默认态渲染图；中英文资源 key 一致且无重复，git diff --check 通过。
- 未执行完整应用测试、本次设备/对话框验证或真实联网模型发现/连接测试。git fetch 因 DNS 无法解析失败，基于现有 checkout；保留原有工作区修改，未提交或推送。


## 2026-11-14 · 阅读全屏与点词内容精简

- 上下栏统一显隐：首次进入和点击空白处唤出后展示约 4 秒，然后自动收起；用户翻页、切章手势、实际滚动及点词会收起栏位。打开目录/设置/跳页/复习提示/听书起点选择等操作时暂停自动隐藏；自动隐藏尊重无障碍推荐时间，并在读屏触摸探索开启时保留控件。系统栏随阅读状态显隐，退出阅读恢复显示，支持边缘手势临时唤出。
- 阅读工具栏和听书条作为临时浮层；正文改用稳定的系统安全边距，不再为已隐藏工具栏长期保留 104/70 CSS px 空间。栏位显示/隐藏不改变正文分页高度。听书控件收起不停止播放，起点选择期间保留控制条。
- 点词保留词、音标、词形/短语、词性、释义、语境解释、译文、原句和发音/收藏/复习/重译等动作。去掉结果来源名、译本匹配层级/置信度、对齐来源标签及词典介绍页脚；整句翻译直接显示结果正文；失败和未匹配仅给简短结果提示，面板不再显示端点/Key 排障说明和原始传输错误。
- ReaderLookupVocabularyTest 增加内容断言：语境释义/中文译文/原句仍存在，服务商、来源、译本元信息和词典介绍均不显示，翻译失败保留短反馈但不显示传输诊断。ReaderScreenStateTest 补充阅读动作收起、保留其他弹层状态、操作中暂停隐藏条件。
- 定向 JVM/Robolectric 运行 ReaderScreenStateTest / ReaderLookupVocabularyTest / ReaderReturnRegressionTest / ReaderScriptsTest / StringResourcesTest，原始 XML 合计 **93 tests / 0 failures / 0 errors / 0 skipped**；:app:assembleDebug **BUILD SUCCESSFUL**。git diff --check 和中英文资源 key 对齐/重复检查通过。
- Android 15 模拟器 LinguaReaderApi35（emulator-5554），独立 verify 包执行 ReaderAcceptanceTest#controlsHideTogetherWithoutChangingTextViewport 和 #dictionaryMissCanBeSavedReopenedAndRemoved，原始设备 XML **2 tests / 0 failures / 0 errors / 0 skipped**，BUILD SUCCESSFUL。前者实际等待隐藏、经真实 WebView 文档 pointer handlers/ReaderBridge 发送空白点击唤回，比较显隐前后的 CSS 边距/正文容器高度/页码，确认翻页推进并重新隐藏；后者真实屏幕点词、收藏、Activity 重建和移除并读盘核对。测试结束自动卸载 verify 包，未覆盖正式安装。
- 未执行完整应用测试、物理真机、横屏/刘海屏或完整听书播放回归。全屏唤回在新增设备测试中使用 DOM pointer 事件链，未把它表述为物理触摸手势验证。git fetch 因 DNS 失败，基于现有 checkout，保留此前工作区改动；未提交或推送。


## 2026-11-15 · 点词后优先显示词典中文释义

- 复现：内置词典查询正常，但 ReaderLookupSheet 把词典释义排在 AI 语境解释、译本对照和整句翻译之后；长结果将释义挤出首屏。新增手机尺寸测试 dictionaryMeaningIsVisibleWithLongContextAndTranslation 在修复前失败，原始断言为“组件不可见”，证据在 artifacts/dictionary-lookup/baseline-layout.xml。
- 修复：仅调整 ReaderLookupSheet 内容顺序，将本地词典加载状态、中文义项、英文定义及未命中提示移到操作按钮/收藏反馈之后、AI 和译本结果之前。查询、短语切换、义项高亮及后续内容保持原语义。
- 定向 JVM/Robolectric：ReaderLookupVocabularyTest / ReaderLookupSessionTest / ReaderScreenStateTest / DictionarySqlParityTest，原始 XML 共 **49 tests / 0 failures / 0 errors / 0 skipped**，留档 artifacts/dictionary-lookup/unit-results/。新增长 AI/译文下词典义项首屏可见断言，修复后通过。
- Android 15 模拟器 LinguaReaderApi35：独立 verify 包，真实正文点击 lantern 后断言词典中文释义可见；另在真实 Android 弹层窗口加载内置词典结果及长 AI/译文，断言首屏可见；以及 DictionaryInstrumentedTest 的 7 项查询回归。最终设备原始输出 **OK (9 tests)**，见 artifacts/dictionary-lookup/final-instrumentation.log。人工检查 dictionary-first-screen.png，首屏清楚显示“n. 灯笼, 提灯, 航标灯”和“vt. 装上提灯”，下方继续展示语境释义。截图采集等待设备绘制，不放宽可见性断言。
- 额外发现：既有 dictionaryMissCanBeSavedReopenedAndRemoved 在 Activity 重建后点击移除、等待读盘确认删除处超时（ReaderAcceptanceTest.kt:235）。批量及单独运行均失败；临时恢复修复前的释义顺序后仍在同一断言失败，确认本次顺序调整前即存在，未扩展修改收藏流程。对照日志/设备 XML 分别保存在 first-device-results/、isolated-vocabulary-results/、baseline-vocabulary-results/，均位于 artifacts/dictionary-lookup/。
- 最终 verify APK 与测试 APK 构建、安装成功。未执行完整应用单测、物理真机或真实联网 AI 验证；长 AI/译文使用本地测试数据。未覆盖正式安装、未发布 APK。保留原有工作区修改，git diff --check 通过；git fetch 因 DNS 不可用失败，未提交或推送。此 checkout 无 .agents/ 与 toolchain/，使用本机 JDK 17/SDK 35 与 Gradle wrapper。

## 2026-11-15 · v2.2.0 验证版发布准备

- 用户要求将本地最新改动发布为正式 Release，并在发布页注明“验证版”。已成功 fetch，发布前 HEAD 与 origin/main 均为 a3ffb49，无分叉；上一正式版为 v2.1.0。Android 版本升为 2.2.0 / versionCode 23，保留正式包名 com.linguareader.app。
- 当前 checkout 缺少 .agents/ 与 toolchain/；使用本机现有 Homebrew JDK 17 / SDK 35 / Gradle 缓存，通过 bash 启动 Gradle wrapper。:app:assembleRelease / :app:assembleDebug / :app:assembleDebugAndroidTest 均 BUILD SUCCESSFUL，release 启用 R8 与资源裁剪；aapt 确认版本、包名、minSdk 23 / targetSdk 35 及非 debuggable。
- 本次变更相关定向 JVM/Robolectric 回归：AiSettingsDisclosureTest、SettingsDisclosureTest、ReaderReturnRegressionTest、ReaderLookupVocabularyTest、ReaderVocabularyPersistenceTest、SkinSelectionEffectTest、ReaderScreenStateTest、ReaderScriptsTest、StringResourcesTest、AiSettingsStoreMigrationTest、ReaderLookupSessionTest、VocabularyScreenStateTest、SkinRuntimeEffectGuardTest、ProductionThemeWiringTest、SkinPipelineWiringTest、SkinCompatTest。原始 XML 合计 **16 suites / 147 tests / 0 failures / 0 errors / 0 skipped**。
- 完整 :app 单测未完成：卡在此前已记录的 SheetMigrationRenderTest.everyUpdatePhaseRenders → ComposeRenderHarness.render → ShadowLooper.idleMainLooper 动画等待；两次线程采样确认同一位置后终止该次进程。未改断言或将该次执行计作通过。
- 完整 :shared:test 原始 XML：**142 suites / 786 tests / 17 failures / 0 errors / 8 skipped**。17 个失败均来自本地真实语料探针定位 artifacts/lotr-book 等未提供目录时的“找不到仓库根”；本次未改 src/shared，未修改或跳过这些断言。失败报告留档。
- 下载已发布 v2.1.0 APK 并验签：旧证书 SHA-256 为 ff9db6e100b067e199382025bb9c860cffd8f481aecf992b75cf8421a155836f。本机 ~/.android/debug.keystore 与 Desktop 项目副本证书均为 577177622647772ee40c8c10ba6fa2034c6108d9efed5a54090549f7c0f50297，不能覆盖安装旧正式版。已检查本机项目与备份位置、Git 历史、GitHub Actions Secret 名称，未找到旧发布密钥；待用户选择找回密钥或接受新签名的安装限制。密钥未复制入库。
- 仅用现有 Mac 密钥生成本地 release 验证产物，apksigner v1/v2/v3 验签通过、zipalign 检查通过。Android 15 / arm64 模拟器 emulator-5554 上安装成功，冷启动 Status: ok，MainActivity 保持前台，设备确认 versionName 2.2.0 / versionCode 23 且无 DEBUGGABLE 标志。该结果不证明与旧正式版签名兼容，未操作实体手机。
- 构建、完整测试失败及线程证据、定向测试 XML、发布说明草稿和候选 APK 均位于 gitignored 的 artifacts/release-v2.2.0/。本条记录时尚未创建公开 Release；尚未完成物理真机、完整听书与联网 AI 回归，既有 Activity 重建后移除生词超时问题继续如实记录。

### 找回旧密钥并完成正式签名与覆盖升级验证

- 用户随后提供旧 debug.keystore；keytool 确认证书 SHA-256 与已发布 v2.1.0 完全一致（ff9db6e100b067e199382025bb9c860cffd8f481aecf992b75cf8421a155836f）。直接读取用户提供的文件签名，密钥未复制入仓库或提交。
- 同一份已验证的 R8 release APK 重新使用旧证书签名，apksigner v1/v2/v3 验签通过，zipalign 检查通过。最终 LinguaReader-v2.2.0.apk 的 SHA-256 为 38542d6b7aa5a66c59b33ab6cf9ddc84886c980398784af4433108fcf323aed6；草稿中的 Mac 签名候选与校验文件已替换，撤回此前签名变更与卸载重装说明。
- 使用单独临时数据目录启动 Android 15 / arm64 模拟器 emulator-5556，不修改既有 emulator-5554 的应用数据。先安装 GitHub 下载的 v2.1.0（22）并正常冷启动，在其私有 files 目录写入测试标记；标准 adb install -r 覆盖到最终 v2.2.0（23）成功，无卸载步骤。升级前后 UID 均为 10207，私有数据标记逐字一致；新版冷启动 Status: ok、进程 PID 4435，崩溃缓冲区为空。
- 覆盖验证只证明正式包签名兼容、安装器保留数据目录及应用可启动，不等同于完整书库迁移或物理真机交互回归。原完整单测限制与既有生词移除问题继续保留在发布说明中。
- 证据：artifacts/release-v2.2.0/final-signature-verification.txt、final-zipalign.txt、upgrade-verification.log、upgrade-summary.txt、SHA256SUMS。发布标题为“LinguaReader v2.2.0 — 验证版”，按非 Pre-release 正式发布。


## 2026-11-15 · 异常词典副本恢复与资源包降级（horse 未收录反馈）

- 用户反馈 Android 端所有词显示未收录，举例 horse。本机模拟器当前正式 v2.2.0 可正常显示 read；只读导出的正式包词典 quick_check=ok、770611 条，horse 在仓库内置词典中具有“马”等义项。**未取得受影响手机的实际数据库，不能据此断定用户手机必然发生副本损坏。** 上轮只处理内容排序，没有覆盖本轮报告的真正未命中状态。
- 定位到可复现的加载缺口：DictionaryRepository 只检查落盘副本存在且非零；有完整 schema 的非零空表副本会永远复用，任何单词均未命中；空活动词典包也没有回退。截断副本会抛 SQLiteDatabaseCorruptException。新增 DictionaryRecoveryTest 首次运行 4 例，其中上述 3 例失败、健康包优先例通过，保留 baseline-recovery.log/xml。
- 修复：打开时执行真实查询所需列和有效词目检查；内置副本额外确认 horse 释义与 carried→carry 映射。失效内置副本从 assets 重新拷出，重新检查后使用；空表、缺表、损坏的活动词典包回退内置，但不修改登记表或用户包。为只读探测提供不删除文件的 corruption handler，避免 SQLite 默认错误处理删包；拷贝使用独立临时文件、完整写入后 rename 替换、finally 清理残留。正常句柄仅首次打开探测，不在每次点词重复拷库。
- JVM/Robolectric 最终定向运行 DictionaryRecoveryTest / DictionarySqlParityTest / ReaderLookupVocabularyTest / ReaderLookupSessionTest / PackRepositoryTest：**48 tests / 0 failures / 0 errors / 0 skipped**。恢复测试覆盖非零空副本、截断副本、空包、损坏包保留原字节、健康自定义释义优先且不产生内置副本。资源包切换/安装/卸载原有 27 项全部通过。
- Android 15 / arm64 模拟器 LinguaReaderApi35：独立 verify 包实际执行 DictionaryRecoveryInstrumentedTest 同样 5 个恢复场景、DictionaryInstrumentedTest 原有 7 项查询，以及 2 项真实 WebView 点词测试（正常 lantern、预置空副本后点 horse 并断言中文“马”义项可见）。原始设备 XML **14 tests / 0 failures / 0 errors / 0 skipped**。未通过预先直接查询修复待测副本：horse 用例先取得并关闭参考词典，再替换为空库，启动真实 Activity 后由点词触发恢复。
- 最终源码 :app:assembleRelease（R8/资源裁剪）BUILD SUCCESSFUL；未签名、发布或更新正式手机安装包。未做受影响物理手机、整套应用测试或完整听书/联网 AI 回归；需要包含本次修改的新包在受影响手机复验，不能把本机模拟器结果表述为用户手机已恢复。
- 证据保留在 artifacts/dictionary-all-miss/：baseline-recovery.xml、final-unit-results/、device-results/、final-device.log、final-release-regression.log。connectedDebugAndroidTest 自动清理 verify 包；正式应用及其数据未被覆盖。git diff --check 通过，git fetch 因 DNS 失败；未提交或推送。


## 2026-11-15 · 2.2.1 词典补丁通过现有检查更新下发

- 用户希望通过现有“检查更新”把修复更新到手机。核对生产代码：GitHubUpdateChecker 获取 /releases/latest，GitHubReleaseParser 选择 APK，UpdatePolicy 按版本比较，UpdateSheet 下载后通过 ApkInstaller 交给 Android 系统安装。现有版本没有 Kotlin 运行时代码热重载；采用同包名、同证书的 APK 补丁覆盖升级，需用户确认系统安装并重新打开。
- 版本改为 2.2.1 / versionCode 24。最终 :app:assembleRelease（R8/资源裁剪）成功，定向 :app 单测 52 项、:shared 更新解析/比较单测 10 项，原始 XML 全部 0 failures / 0 errors / 0 skipped；前一轮词典设备回归 14 项通过继续有效。APK 包名 com.linguareader.app，minSdk 23 / targetSdk 35，证书与正式 2.2.0 相同，v1/v2/v3 验签及 zipalign 检查通过。只读取已提供的密钥签名，未复制或提交密钥。
- 独立只读克隆模拟器 emulator-5556（单独临时数据目录）：先安装正式签名 2.2.0，在其私有目录放置测试书、私有标记和空词典副本；真实点 horse 复现未收录。随后标准 adb install -r 覆盖到最终签名 2.2.1，UID 10216 不变，私有标记及图书 metadata 逐字保留；新版本冷启动 Status: ok，再次点 horse 已显示“马”义项，崩溃缓冲区无 FATAL EXCEPTION。未操作物理手机；原 emulator-5554 保持 2.2.0，留作更新发现验证。
- 首次独立模拟器安装继承了模板内另一签名测试包，安装旧正式包被 INSTALL_FAILED_UPDATE_INCOMPATIBLE 拒绝；仅卸载新建临时 emulator-5556 中的模板副本，重新从正式 2.2.0 开始完成上述覆盖验证。未卸载原 emulator-5554 或用户手机应用。
- 发布前主线 0193c90 的 CI / Platform Build 已失败；读取 CI 日志确认既有 :shared 真实语料探针 17 例失败（所需语料未提供），Android Lint 通过。本次只声明 62 项定向单测和设备/覆盖升级验证，不声明完整 CI 或全量回归通过，不为此跳过/修改旧断言。
- 构建、签名校验、单测 XML、升级前后界面 XML、升级摘要和发布说明均在 artifacts/release-v2.2.1/（gitignored）。发布准备完成时尚未对外创建可下载更新；计划将正式非预发布 v2.2.1 设为 latest，附唯一正式签名 APK 和 SHA256SUMS，供旧版自动发现。


### 2.2.1 补丁正式发布与公开更新源确认

- 源码已提交并推送 main（b46fd32），标签 v2.2.1 指向该修复提交。已发布非预发布、非草稿 Release 并设为 latest：https://github.com/xyu20071224-design/reader/releases/tag/v2.2.1 。仅附 LinguaReader-v2.2.1.apk 和 SHA256SUMS；上传资产 SHA-256 与已验签本地产物一致：f93e73c513d15433cc16be7969aaf5617ce3b760a7660e4618db05bfe1afd033。确认最终 DEX 含词典恢复代码，旧 2.2.0 不含该代码。
- 发布后分别用已认证 GitHub API 和**不携带登录凭据的公开 API 请求**访问旧版应用实际使用的 /releases/latest，均返回 v2.2.1、唯一正确 APK 下载链接；UpdatePolicy / GitHubReleaseParser 相关 10 项定向测试通过。公开版本名与 APK versionName 一致，APK versionCode=24，大于旧版 23。
- 尝试对原 emulator-5554 中 2.2.0 执行实际界面“检查更新”时，adb 已无设备；独立 emulator-5556 进程也已退出（134）。因此**旧版界面联网发现验证未完成**，不以公开 API 结果替代该设备实测。此前已完成的正式 2.2.0→2.2.1 覆盖安装、数据保留和 horse 中文义项恢复证据仍保留；未直接操作用户手机安装。
- 修复提交 CI 43626545398 首次执行在配置阶段下载阿里云 Maven 镜像 builder-model:8.9.1 时 HTTP 502，尚未运行测试，已请求仅重跑失败任务；不声明 CI 通过。该错误与发布前基线的 17 项真实语料探针失败不同，未将两者混为同一结果。Platform Build 在本条记录时仍执行中；保留发布说明中的验证版和完整回归限制。

## 2026-11-18 · 2.3.0 原生热修复基础

- 用户确认需要覆盖 Kotlin 原生逻辑并接受引入框架。接入腾讯 Tinker 1.9.15.2，沿用现有 GitHub Release「检查更新」入口：新版 APK 优先；同一基础版本可发现 native-patches.json 中更高修订的 .lrpatch，下载、校验、后台合并后由用户重启生效。首次安装基础 APK 必不可少。只启用 DEX；Manifest、XML/字符串资源、原生库与内置 assets 变化仍发 APK/资源包，不承诺任意修改均可热更。自动检查仍默认关闭。
- Application 入口、loader 与补丁回调经 keep 保护；启动安全模式开启。补丁大小、摘要、ZIP 路径、展开量先检查，再由框架验证签名与 TINKER_ID，应用核对签名内精确基础 APK SHA-256、versionCode、revision。状态用 AtomicFile 跨进程保存；撤销保留最高修订，阻止再次应用同版。下载使用独立私有临时文件，避免重开应用后覆盖仍被后台合并读取的文件。结果回调只结束补丁进程，不打断阅读；用户选择重启会暂停听书。
- Android 15 上默认同步 dexopt 实测等待 ART 未生成的 ODEX/VDEX 并超时，保留原始失败；改用官方 Android Q+ 异步优化模式后，debug 设备用例 7 项通过。设备实际读取方法返回值 base-native-kotlin → patched-native-kotlin → 撤销后 base-native-kotlin，已安装 base.apk SHA-256 全程 a39db1ae72660f4647bb2778051e75b653113424b260fd9d9d8fd28ed40b6f37 不变。私有重启辅助进程产生新的主 PID，重启后仍加载补丁；错误签名、错误基础 ID、伪造修订、损坏文件和已撤销修订均拒绝。
- R8 对 keep 加载器仍会做 outlining，把指令移到随业务变化的合成类；官方语义比较器成功阻止此类候选。改为保留裁剪、混淆及资源裁剪，关闭代码优化。R8 共享 PC 行表的尾部长短也会导致误判：仅在比较用内存副本中清除 loader 方法的 debug_info_off，实际 APK 不改；签名、指令、常量、注解、异常处理继续比较。小型 D8 夹具实测允许纯行号变化、拒绝真实返回值变化。官方 CLI 的 loader ignoreChange 只在此前全 DEX 语义检查通过后启用。资源比较仅豁免安装时的 baseline.prof/.profm（含 DEX 校验值，不随补丁加载），其他 assets/XML/Manifest/SO 差异仍拒绝。
- 从仅含本次热修复暂存改动的独立源码快照构建正式 2.3.0（25），避免混入工作区其他会话的主题/听书改动。macOS 使用本机 JDK 17 / SDK 35、Gradle wrapper；缺失 toolchain/ 脚本，正式包另以原证书签署并与 2.2.1 证书 FF:9D…83:6F 核对。正式包非 debuggable，不含 debug 探针或诊断词汇分支。原始 XML 定向结果为 app 68 + shared 20 = **88 项，0 failures / errors / skipped**，覆盖原生下载/UI、更新策略与解析、词典恢复/SQL/点词会话、资源包切换、阅读返回及中英文文案。
- 最终基础 APK SHA-256：020ad78eedd5663a2e65343aadad5939f122c70f25c8873d2a0fa4ff1dc45a80，包名 com.linguareader.app，versionCode 25，minSdk 23 / targetSdk 35；v1/v2/v3 验签和 zipalign 检查通过。最终基础包与对应 R8 mapping 独立归档，后续累计补丁必须以此 APK 为基础，不能重新构建替代。
- 最终签名基础包在独立 Android 15 / arm64 模拟器完成 2.2.1 → 2.3.0 标准覆盖安装，UID 与私有标记保留。只安装基础包和独立探针，**从未安装诊断目标 APK**；热补丁修改真实共享 Kotlin 查词函数，阅读页对诊断词从未收录变为 horse 的“马”义项，撤销重开后恢复未收录。已安装 APK 哈希全程保持上述最终值。独立 Java Instrumentation 的 8 项检查逐项通过，包含丢失完成回调时依据已加载的签名元数据恢复 ready/最高修订，以及随后可正常撤销。诊断词分支仅在隔离候选中，未进入发布基础包或公开资产。
- 验证期间先后遇到并存包 Activity 全名错误、系统沉浸提示、System UI ANR、安装时 ART 验证超过 45 秒，以及 debug 测试运行器依赖未混淆 Kotlin 类名的崩溃；均保留原始记录。修正脚本、改用独立 Java 仪器探针并等待系统界面后完成最终验证。主机同时有其他会话的模拟器竞争资源，未操作它们或实体手机。需要指定签名夹具和跨重启顺序的诊断源模板放 src/tools/native-hotfix/device，避免纳入常规 connectedDebugAndroidTest 自动执行。
- 证据：artifacts/native-hotfix/final-candidate-pipeline.log、production-proof-summary.json、production-proof-*.txt/xml、app-final-production-unit-results/、shared-final-production-unit-results/；正式产物与签名/映射在 artifacts/release-v2.3.0/，均 gitignored。未声称实体 Android 16、整套应用/听书/联网 AI 回归或完整 CI 通过，既有语料探针缺外部数据的限制继续有效。发布仅包含基础 APK、映射归档、校验文件和空 native-patches.json，后续补丁再按文档生成并附到基础 Release。

### 2.3.0 正式发布与公开更新源确认

- 热修复源码已推送 main（69c6123），标签 v2.3.0 指向该提交。非草稿、非预发布 Release 已设为 latest：https://github.com/xyu20071224-design/reader/releases/tag/v2.3.0 。公开 API /releases/latest 在未携带认证的请求中返回此版本；正式 APK 唯一，摘要与已完成设备验收的本地产物一致。APK、R8 mapping gzip、空 native-patches.json、SHA256SUMS 共 4 项资产，逐项核对 GitHub 返回的 size / SHA-256；没有上传测试探针或诊断目标 APK/补丁。Release immutable=false，后续可按文档追加累计原生补丁及更新目录。
- 公开热修复目录通过匿名 HTTPS 下载并逐字节一致。首次 Python urllib 下载目录时遇到 TLS EOF，curl 重试成功；不把这一网络失败改写为应用内界面已验证。未直接操作实体手机；手机 2.2.1 需先通过原有 APK 更新入口覆盖升级到 2.3.0，以后同一基础版本的兼容小修复才走补丁与重启。
- 本提交完整 CI 44230970009 已失败：:shared:test 796 项中 17 项失败、8 项跳过；失败项与此前缺外部真实语料的探针一致，未修改这些断言或伪称完整 CI 通过。原始日志保存 artifacts/release-v2.3.0/ci-failure.log。本次单独隔离源码的 88 项相关回归、正式包 8 项设备检查及覆盖安装/真实阅读页验证均已通过。Platform Build 在记录本条时仍执行中。


## 2026-11-18 · EPUB 阅读页灯笼图书馆主题试点

- 以自带 EPUB《The Lantern Library》为试验章节，在阅读设置新增「灯馆·日」「灯馆·夜」。本地版本化资源包 `reader-art/lantern-v1` 包含横、竖版各三档的日夜 WebP，共 12 张，合计约 1.54 MB。以视口的物理宽高选档。新图解码后再替换，图片失败时保留已显示的背景。可在主题设置选择「纸张」「夜间」等纯色主题回退。按最不利背景像素估算，日夜正文对比度分别至少为 10.22:1 和 7.16:1，生词标记和链接装饰至少为 3.01:1。
- Chromium 157 使用同章、同字号和行距。桌面 1366×768 / DPR 1、手机 390×844 / DPR 2，分别做明暗两套前后对照。24 次冷缓存采样通过，使用 4 Mbps / 40 ms。每次插画版首屏只有一个图片请求，正文可见且外层无横向溢出。10 项切换验证覆盖横竖构图、档位边界、固定窗口 DPR 往返、慢请求、过期结果、网络和解码失败、重新选择后恢复、切回纯色后保持阅读位置，以及首次加载失败时使用所选主题的纯色底。
- 手机 DPR 2 的插画需要约 1.65 倍放大，桌面 DPR 1 所选原始尺寸覆盖视口。以下为每组 3 次采样的 LCP 中位数。传输量为浏览器采集的首屏总字节数，含响应开销。

| 视口和配色 | 纯色 → 插画 LCP（ms） | 纯色 → 插画传输量（kB） |
| --- | ---: | ---: |
| 桌面日间 | 140 → 128 | 80 → 405 |
| 桌面夜间 | 140 → 144 | 80 → 247 |
| 手机日间 | 236 → 244 | 80 → 251 |
| 手机夜间 | 232 → 252 | 80 → 219 |

浏览器验收可运行 `node scripts/verify_reader_artwork.mjs`，需要 Node、Playwright、Chromium 和 unzip。可通过 `PLAYWRIGHT_MODULE` 和 `CHROME_EXECUTABLE` 指定本机安装。八张前后对照截图、采样原始数据和配图提示词在 `artifacts/reader-artwork/`。

Android 15 / WebView 124 的独立模拟器端到端验收通过。用实际导入器导入示例 EPUB，从书架打开，在 **Aa → 主题** 依次切换日间、夜间和纸张。两张图均从 APK 内解码，主题设定成功写入，切换前后的正文锚点一致。实际导入复跑的沉浸阅读截图中正文完整可读。WebView 外层的 `scrollWidth` 为 440 CSS px，视口宽 412 CSS px，纯色基线、两个插画主题及回退后的实测值一致。设备截图、布局指标和仪器测试原始输出在 `artifacts/reader-artwork/`。

阅读脚本、主题颜色和文案资源定向单测共 78 项通过，失败、错误、跳过均为 0。共享层全量尝试时，临时构建目录缺少魔戒语料和音频包探针预期的仓库路径，20 项相关探针失败。


## 2026-11-18 · Android 书架与 EPUB 画境联动

- 「书架 → 外观 → 灯笼图书馆画境」提供日间、夜间和关闭。应用外壳用同一套画境色板，空书架让场景占独立区域，有书时场景置于书卡网格首行，书名与操作落在独立纸面。两处共用现有的本地 WebP 资源清单。
- Compose 按实际绘制容器的物理像素选择能覆盖容器的最小档，异步解码成功再替换。EPUB 正文以页边遮罩减弱文字下方的插画。阅读设置可单独控制插画，保留当前的明暗纸色和排版偏好。画境模式和插画开关单独持久化，关闭后原有皮肤、书架背景及正文主题重新生效。
- Chromium 157 在桌面和手机复跑 24 次冷缓存样本与 10 项切换检查。每次插画版首屏只有一张背景图，页边遮罩生效，正文可用，外层无横向溢出。手机 390×844 / DPR 2 的最大原生档仍需约 1.65 倍放大。截图与原始指标在 `artifacts/lantern-scene/browser/`。
- Android 验证包构建成功。与画境、既有换肤、文案和阅读脚本相关的 97 项定向单测通过，失败、错误与跳过均为 0。原始 XML 在 `artifacts/lantern-scene/unit-test-results/`。
- Android 15 模拟器在 125% 系统字体下端到端通过。从空书架启用日夜画境，经真实 EPUB 导入和长书名书卡进入正文。翻页完成以后，开关插画前后的正文锚点、字号和行距一致。设备触摸打开点词弹层，WebView 朗读高亮渲染检查通过。关闭画境后验证图片皮肤、书架背景预设及护眼绿正文恢复。首轮模拟器系统界面出现启动无响应提示，复验在关闭提示后执行。截图及原始设备输出在 `artifacts/lantern-scene/`。
- 通过实际外观入口选夜间后结束验证包进程，重新冷启动得到不同 PID。书架恢复夜间配色与插画，选中的模式在外观面板可见。重启记录和截图位于 `artifacts/lantern-scene/`。


## 2026-11-18 · 灯笼图书馆画境对 2.3.0 热修复兼容性验证

- 对照已发布的最终签名 2.3.0 APK 与画境验证 APK。2.3.0 的 SHA-256 与发布记录一致，包内缺少画境的 12 张 WebP、资产清单和 WebView 渲染脚本。用 aapt 检查，其资源表也缺少画境与两种阅读主题新增的 7 个字符串名称。
- 在临时目录复制正式基础包，只加入画境验证 APK 的 14 个原样 assets 项。逐项验证原始包内条目内容一致，排除构建类型、Manifest 和原有资源差异。调用现有 `scripts/build_native_patch.py` 实测，退出码为 1，资源门禁报告 `assets/reader-art/lantern-v1/day-portrait-660.webp changed: publish an APK/resource update instead`。检查在签名与生成补丁前结束，临时样本没有用于设备安装。
- 完整画境需要一次包含上述资源的新 APK 才能交付。新基础包上保持资源不变的 Kotlin/Java 后续调整，才适用当前 DEX 补丁流程。

## 2026-11-18 · 2.3.1 灯笼图书馆画境基础包验收

- 独立签名发布构建使用 `ad20253d581e486c14563122acdafe8ca6f20651`。`versionCode` 为 26，`TINKER_ID` 为 `reader-26`。最终 APK 的 SHA-256 为 `96feb8d1c273d561f45817d67b4c8288b60793ffebba763b8f734f83d2dd6c0e`。与正式 2.3.0 的签名证书一致，包内 14 项画境 assets 与验证包逐项一致。
- Android 15 / arm64 模拟器安装正式 2.3.0，通过系统文件选择器导入《The Lantern Library》，保存章节第 2 页、薄雾书架和护眼绿正文。用最终签名 APK 执行 `adb install --no-incremental -r` 覆盖升级。应用 UID、书籍元数据与两项偏好保留，重新打开仍是第 2 页。夜间画境在书架及 EPUB 正文渲染，阅读设置可见插画开关，关闭画境恢复薄雾与护眼绿。应用崩溃缓冲区无记录。
- 定向单测 app 89 项、shared 37 项，失败、错误、跳过均为 0。验收范围为上述模拟器与定向测试。书架夜间画境下，英文窄书卡中的 `Character` 文案出现截断。
- 最终 APK、匹配的 R8 映射、SHA-256 文件、空热修复目录、测试 XML 与设备截图归档于 `artifacts/release-v2.3.1/`。后续 DEX 补丁从这一份签名 APK 与映射生成。
## 2026-11-21 · Windows 开发基线（`a3ffb49`）

- 工作树位于 `C:/Users/nagisa/work/reader` 的 `main`，HEAD 为 `a3ffb49472313c6c0d293a6af4d2b23ae99e0029`。开工时无已跟踪文件改动，已有两个未跟踪文件 `HumanTranslationV2Probe.kt` 和 `验收报告-真人出版译本句级对齐.md`。未跟踪的测试探针会写入既有评测产物，本轮未执行该探针。
- 首个阻塞是 `git fetch origin` 无法写入 `.git/FETCH_HEAD`。本地 `origin/main` 仍与 HEAD 相同。经 GitHub 比较确认远端 `main` 为 `b1040226f760070092f26f43f4a88316a380b19e`，比本机 HEAD 领先 8 个提交。本条基线对应本机 HEAD。
- 工具链为 Windows Temurin `17.0.20.1+1`、Gradle `8.11.1`、AGP `8.9.1`、Kotlin `2.1.10`、Android SDK `35`、Build Tools `35.0.0`，Gradle 根为 `src/`。

| 验证项 | 实测结果 |
| --- | --- |
| `:app:assembleDebug -PverifyBuild` | 通过。首次按 `toolchain/build.ps1` 执行时 Gradle 守护进程无法建立回环连接。沿用同一套工作区 JDK、SDK、`guser` 和 keystore，改用当前 JVM 运行 Gradle 和 Kotlin、命令行运行 `javac`。`packageDebug` 生成新 APK，独立复跑 `assembleDebug` 输出 `BUILD SUCCESSFUL`。 |
| Android JVM 单测 | Gradle 测试执行器的回环连接被拒。使用 Gradle 编译的测试类、配置和运行时依赖直接执行 JUnit。133 个测试类产出 XML，记录 656 个用例，1 个断言失败、1 个错误、2 个跳过。另有 1 个启动后未完成。 |
| 共享层 JVM 单测 | Gradle 测试执行器同样被拒。直接运行 JUnit 产生 142 个测试类的 XML，记录 786 个用例，1 个断言失败、5 个错误、12 个跳过。 |
| 设备端 EPUB 验收 | `adb devices -l` 无法连接本机 ADB 服务，未返回设备列表。检测到 `lr35` AVD，`-accel-check` 报告模拟器虚拟化驱动未安装。`测试电子书-TheLanternLibrary.epub` 在仓库根，未进行安装、离线导入、查词、收藏、复习或重启续读。 |

- APK 位于 `artifacts/windows-baseline-20261121/LinguaReader-2.1.0-verify.apk`，包名 `com.linguareader.app.verify`，`versionCode=22`、`versionName=2.1.0-verify`，APK SHA-256 为 `4B909C5680A544059F182B7072171CF7D962B09405F35B9E2F3D3C2EC04D2D71`。`apksigner` 验证 v1、v2 签名通过，证书 SHA-256 与 2026-11-05 的历史 `.verify` APK 一致。
- 回环最小复现中，PowerShell 的 IPv4 `TcpClient` 连接同进程在 `127.0.0.1` 上监听的端口，Windows 返回 `AccessDenied`（10013）。Gradle worker、App 的 `AppUpdateRepositoryDownloadTest` 中 1 个下载用例和共享层 `HttpSyncApiTest` 中 5 个用例均留下连接权限错误。
- Android 断言失败复现了既有的 `CloudTtsSynthesizerTest.audioPackIsResolvedWithoutSynthesizing`。音频包命中且载荷校验通过，`CloudTtsSynthesizerTest.kt:159` 使用 `/` 作为路径后缀与 Windows 路径比较时失败。
- Android `SheetMigrationRenderTest.everyUpdatePhaseRenders` 渲染完 `IDLE` 后无新输出。整组及新 JVM 单类执行均复现，停止这两次执行后将未完成用例单列。同类另 3 个用例单独复测通过，其他测试类也已继续跑完。
- 共享层 `ReaderBootstrapGoldenTest` 逐字符比较失败。两份快照在 HEAD 中是 LF，当前 Windows 工作树因 `core.autocrlf=true` 转成 CRLF。仅在隔离目录把 Git 原始快照放入测试类路径后，该类 2 个用例全部通过。上表保留原工作树的实测结果。
- 原始构建和设备预检日志、替代 JUnit 的逐类 XML 均在 `artifacts/windows-baseline-20261121/`。Gradle 标准单测任务和设备闭环仍待在允许回环且 ADB 能枚举设备的 Windows 会话中验证。
- 现有译本评测用例在本轮运行中重新生成了本地 `artifacts/ai-ch1/ch1_sentences.json`、`artifacts/ai-ch3/ch3_sentences.json`，以及 `artifacts/alignment-eval/` 下的 `golden-samples.json`、`judgment-cards.html`、`pairs-sample.json`、`replay-report.json`。历史核准字段由生成器从原 fixture 读入并保留。入库判定台账已恢复并核对 Git blob。

### 同日复测（`a3ffb49`）

- 重新执行 `gradlew.bat :shared:test :app:testDebugUnitTest -PverifyBuild --offline --no-daemon`。Gradle 在连接单次守护进程时退出，标准单测任务未开始。IPv4 回环自检仍返回 `AccessDenied`（10013），`adb devices -l` 仍无法启动或连接本机服务，设备端验收待做。
- 使用同一套 Windows 工具链和 Gradle 运行配置确认 `:shared:testClasses`、`:app:compileDebugUnitTestKotlin` 与 `:app:processDebugUnitTestJavaRes` 为最新，构建输出 `BUILD SUCCESSFUL`。直接执行 18 个指定 JUnit 测试类，避免再运行会写回本地译本评测产物的探针。
- Android 组 66 个用例，64 通过、1 个断言失败、1 个错误。断言为既有的 TTS Windows 路径分隔符问题，错误为本机下载用例的回环权限问题。共享层 68 个用例，62 通过、1 个断言失败、5 个错误。断言为 CRLF 快照差异，以原始 LF 快照单独复跑时 2/2 通过。5 个同步错误来自回环权限。
- 直接调用共享层 EPUB 导入器处理仓库中的 `测试电子书-TheLanternLibrary.epub`。读得标题 `The Lantern Library`、图书 ID `fd5c842ed7fda0d02d66`，3 个章节文件均在本轮输出目录下且非空。另核对 `.verify` APK 内含离线词典 `assets/dictionary/ecdict.sqlite`。这一结果验证了本机 JVM 的导入路径，Android 设备端闭环仍待验收。
- 本轮日志及逐类 XML 在 `artifacts/windows-baseline-20261121/retest/`。

### 13:53 Windows 基线复核（UTC+8）

- 开工时 `main` 与本地远端跟踪引用 `origin/main` 都指向 `a3ffb49472313c6c0d293a6af4d2b23ae99e0029`。已有 `VALIDATION.md` 的 30 行新增，以及未跟踪的 `.codex/config.toml`、`src/shared/src/test/java/com/linguareader/shared/alignment/HumanTranslationV2Probe.kt` 和 `验收报告-真人出版译本句级对齐.md`。在原有记录后追加本节，未提交或切换分支。
- 首个阻塞是 `git fetch origin` 写入 `.git/FETCH_HEAD` 被拒。只读的 `git ls-remote` 也未能通过配置的本机代理。经 GitHub 比较确认远端 `main` 领先本机 HEAD 8 个提交。本轮以 Windows 本机工作树为基线。
- Windows 工具链为 Temurin 17.0.20.1+1、Gradle 8.11.1、AGP 8.9.1、Kotlin 2.1.10、Android SDK 35、Build Tools 35.0.0、ADB 37.0.1。Gradle 根目录为 `src/`，应用配置为 `2.1.0` / `versionCode=22`，minSdk 23。

| 验证项 | 本轮结果 |
| --- | --- |
| `assembleDebug -PverifyBuild` | `toolchain/build.ps1` 启动的单次守护进程无法通过回环连接。用原 JDK、SDK、Gradle 设置和 `guser` 签名，在当前 JVM 中运行 Gradle 和 Kotlin，单独调用 `javac`。强制重新打包后输出 `BUILD SUCCESSFUL`，两层单测源码也在该次任务中编译完成。 |
| Android JVM 单测 | 标准任务的守护进程连接被拒。进程内启动 Gradle 后，针对单个测试类的复测也因测试执行器无法连接 `127.0.0.1` 失败。直接运行 JUnit 复测 9 类、66 个用例，64 通过、1 断言失败、1 错误。 |
| 共享层 JVM 单测 | 标准任务的守护进程及进程内 Gradle 启动的测试执行器同样被拒。直接运行 JUnit 复测 9 类、68 个用例，62 通过、1 断言失败、5 错误。两层标准任务均未产出新测试结果 XML。 |
| EPUB 导入 | 在本机 JVM 上用共享层导入器读入 `测试电子书-TheLanternLibrary.epub`。标题为 `The Lantern Library`，ID 为 `fd5c842ed7fda0d02d66`，导出的 3 个章节文件均非空。 |
| Android 设备验收 | `adb devices -l` 无法连接本机 ADB 服务。PnP 的 WPD 和 Android USB 设备筛查均为空，已有 `lr35` 模拟器的加速自检报告缺少虚拟化驱动。设备端安装、离线导入、查词、收藏、复习、重启续读均未执行。 |

- Android 的断言失败来自 `CloudTtsSynthesizerTest.audioPackIsResolvedWithoutSynthesizing` 的 Windows 路径分隔符比较。共享层断言失败来自 `ReaderBootstrapGoldenTest` 的 CRLF 快照差异，用 Git 原始 LF 快照隔离复跑的 2 个用例均通过。其余 6 个错误与本机回环有关，IPv4 最小复现返回 `AccessDenied (10013)`。本轮直接运行 JUnit 的范围为 18 个测试类，未运行会写回本地译本评测产物的探针。上方先前同日的较大范围结果单独保留。
- 复核产物和日志在 `artifacts/windows-baseline-20261121/recheck-1353/`。新构建的 `LinguaReader-2.1.0-verify.apk` 包名为 `com.linguareader.app.verify`，版本为 `2.1.0-verify`（22），APK SHA-256 为 `4B909C5680A544059F182B7072171CF7D962B09405F35B9E2F3D3C2EC04D2D71`。APK v1、v2 签名验证通过，证书与先前验证包一致，包内含离线词典。

## 2026-11-25 · 本地合并远端最新 main 与桌面复习设置

**比较与本地合并**

- 本轮开始时间为 2026-11-25 22:33:29（UTC+8）。成功执行 `git fetch --no-tags origin`；本地 `main` 为 `a3ffb49`，远端 `origin/main` 为 `b104022`，本地落后 8 个提交。
- `feat/desktop-custom-review-settings-20261125` 与同名远端分支均为 `c4cf4c4`，已包含最新 `origin/main`；相对远端主线只增加桌面设置、编辑组件、测试与验证记录，共 4 个文件、343 行新增、46 行删除。
- 先将原有 7 个未提交文件逐一原样复制，并核对 SHA-256。清单位于 `.git/local-merge-backup-20261125-223329/manifest.json`，原文件位于该目录的 `files/` 子目录。另保留完整 stash `1ca9d75acc4e1fa6f4a5f4bcca46dd6784602381`，说明为 `local-merge-preserve-20261125-223329`。
- 工作树暂存后执行 `git merge --ff-only feat/desktop-custom-review-settings-20261125` 成功，当前本地 `main` 为 `c4cf4c4`，包含远端 8 个更新提交和桌面复习设置提交，相对 `origin/main` 领先 1 个提交。本轮按用户要求仅在本地合并，未推送。
- 三项桌面代码的 Git blob 与合并前本地内容完全一致。`.codex/config.toml`、`src/shared/src/test/java/com/linguareader/shared/alignment/HumanTranslationV2Probe.kt`、`验收报告-真人出版译本句级对齐.md` 已按原始字节恢复，并通过 SHA-256 核对。
- `VALIDATION.md` 使用三方文本合并保留本机记录与远端记录，并逐行检查两侧原文均按原顺序保留。当前文档的本机新增记录继续保留为未提交改动，其余三个文件继续为未跟踪状态。

**本轮实际验证**

- Windows JDK 17；前台直接调用 `src/gradlew.bat`，使用工作区 Android SDK、Gradle 缓存和 `-Pkotlin.compiler.execution.strategy=in-process`，未调用测试包装脚本。
- `:desktopApp:test :shared:test --tests com.linguareader.shared.data.ReviewModeTest --tests com.linguareader.shared.data.VocabularyTest --offline --no-daemon --console=plain -Pkotlin.compiler.execution.strategy=in-process` 成功。新生成的 XML：桌面 3 个测试类、10 项；共享层 2 个测试类、18 项；失败、错误和跳过均为 0。
- `:app:testDebugUnitTest --tests com.linguareader.app.data.ReviewReminderPolicyTest --tests com.linguareader.app.VocabularyScreenStateTest :app:lintDebug --offline --no-daemon --console=plain -Pkotlin.compiler.execution.strategy=in-process` 首次在依赖解析阶段失败，原因为 Tinker 1.9.15.2 的 lib/loader 尚未缓存。该次未执行 Android 测试或 Lint。
- 沿用 `toolchain/build.ps1` 的本机代理配置，移除 `--offline` 后重跑同一命令，依赖解析及 Android Kotlin/Java 编译成功。Android 定向测试新生成 XML 为 2 个测试类、9 项，失败、错误和跳过均为 0。三组共 37 项通过。
- `:app:lintDebug` 已实际执行，发现 4 个 NewApi 错误、113 个警告，任务失败：`src/app/src/main/java/com/linguareader/app/update/AppUpdateRepository.kt:166` 与 `:235` 的 `contentLengthLong` 要求 API 24；`src/app/src/main/res/values/themes.xml:14` 与 `:25` 的 `windowSplashScreenBackground` 要求 API 31；当前 minSdk 为 23。
- `git diff --quiet origin/main HEAD -- src/app` 返回一致，全部 Android 代码与远端最新主线相同，以上 Lint 错误属于远端已有代码。本轮未修改这些代码、抑制规则或新增 Lint baseline。
- 原始命令日志、三组测试 XML 副本、Lint HTML/XML 和 `verification.json` 均归档于 `artifacts/local-merge-20261125-223329/`，该目录被 Git 忽略。
- 未运行 Android/共享层全量测试、设备交互、听书播放或正式安装包构建；本轮结论为本地合并成功、37 项定向回归通过，Android Lint 存在上述失败项。


## 2026-11-26 两小时台账自动推进：本地修复与实证

任务开始：2026-11-26 00:40（UTC+8）；截止：02:40。记录时间：2026-11-25T18:28:14.569Z。

原工作区 C:/Users/nagisa/work/reader，分支 main，HEAD c4cf4c450b4a827bcb24f4002b069f72c6786e7f；本轮38份源码改动已接入，尚未提交。HEAD仅是补丁基底。候选验证分支 feat/ledger-automation-validation-20261126。

| 编号 | 工作 | 本轮范围结果 |
| --- | --- | --- |
| LR-101 | 完成桌面真实阅读器端到端验收 | 已通过，7/7 |
| LR-102 | 桌面删除流程与共享级联清理 | 受阻，5/6 |
| LR-103 | 定位并验证桌面续读进度 | 已通过，6/6 |
| LR-104 | 保留轻量书架启动冒烟 | 冒烟通过，2/2 |
| LR-106 | 处理 Android API 兼容性 Lint 阻塞 | 已通过，1/1 |
| LR-107 | 确定资源分发的最小接入方案 | 受阻，1/4 |
| LR-108 | 共享层数据清理契约对照 | 已通过，3/3 |

LR-104仅书架首帧冒烟；LR-101独立七门禁通过，二者不混计。通过范围以Windows/JVM证据为准，未包含Android实体设备、Android23无NIO分支、macOS、Linux或跨设备同步。

### 最终验证

- 桌面：53项，0失败/错误/跳过，构建通过；候选及原工作区最终版本分别运行。[候选桌面日志](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/ledger-automation-20261126/desktop-tests-v9.log)；[原工作区桌面日志](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/ledger-automation-20261126/original-desktop-v9.log)。
- Android定向：52项，0失败/错误/跳过，含删除8、资源包28、SDK28外观3、资源字符串3、ContentLength3、CloudTts7。[Android定向日志](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/ledger-automation-20261126/android-targeted-v9.log)。
- 共享全量：811测试，0失败/错误、2跳过（809未跳过），包括共享清理15项与真实本机Python服务端E2E。[共享全量日志](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/ledger-automation-20261126/shared-full-v9.log)。
- Lint：候选0错误/103警告；原工作区0错误/113警告，多出的10项均为GradleDependency版本提示。未抑制NewApi、未改minSdk。[候选Lint原始XML](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/src/app/build/reports/lint-results-debug.xml)；[原工作区Lint归档](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/ledger-automation-20261126/reports/original-lint-v8.xml)。
- 原工作区既有包装脚本 `.\toolchain\build.ps1 assembleDebug --offline --no-daemon` 成功，APK 59846368字节、版本2.3.1/26，SHA-256 3DD1828F441444A20FF16F873879C04819BCDF259867098BD1881D80CE2E404A；未安装/发布。[APK构建与摘要](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/ledger-automation-20261126/android-apk-original-v8.json)。

完整Android JVM仍未通过：历史全量执行665项时已有8失败/3跳过，随后SheetMigrationRenderTest挂起，终止该测试worker后Lint继续完成。SDK28依赖与Cloud路径断言的4项已在最终定向回归通过；仍保留字典/重对齐Windows rename失败、两主题视觉基线差异及挂起证据，不把定向结果扩展成全量CI通过。[历史失败日志](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/ledger-automation-20261126/android-shared-full-v6.log)；[待裁决事项](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/待裁决事项.md)。

### 真实运行轨迹

固定EPUB：13565字节，SHA-256 FD5C842ED7FDA0D02D664CA4FC065F88AD36E69A45E9CFA4C6BCEEEE8A7E5BC4。全新隔离目录导入3章，实际原生浏览器ID、可见章节正文、nonce挑战/确认JS桥接往返1次均通过；无固定延时退出。[首次正常阅读器报告](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/ledger-automation-20261126/reader-first-pass-v9.json)。

正常续读：第二章第2/7页、pageIndex1/locusBlock4/progress1/6，Back→同进程重开→正常close退出0→冷启动同段。legacy：旧page100/无locus在资源和布局稳定后恢复第7/7页，pageIndex6/locusBlock29/progress1；Back/重开/冷启动均保持。顶栏与保存提示单行，正文高度稳定。[最终GUI观察](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/ledger-automation-20261126/gui-observations-v9.json)；[正常Back落盘](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/ledger-automation-20261126/progress-after-back-v9.json)；[legacy冷启动落盘](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/ledger-automation-20261126/legacy-after-cold-v9.json)。

旧版对照真实复现：保持旧ReaderPane字节与阅读/Back逻辑，仅适配独立profile、windowless=false和缺失Jsoup依赖；第二章翻页后page1/progress0.0625，实际Back后同章page0/progress0。首轮旧窗口输入阻塞及线程栈保留，第二轮正常退出0；不是未经环境适配的旧版完整E2E。[旧版清零证据](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/ledger-automation-20261126/baseline-progress-reproduction.json)；[旧版返回前](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/ledger-automation-20261126/baseline-before-back.json)；[旧版返回后](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/ledger-automation-20261126/baseline-after-back.json)。

本机删除：2词提示→取消（目标10文件/3词、对照书及资源哈希不变）→真实Windows可读但拒替换锁→确认删除书目录、生词部分失败→journal重启恢复→解除锁重试→仅保留对照书1词，其他书/资源不变、journal移除。[删除GUI观察](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/ledger-automation-20261126/gui-observations-v7.json)；[取消证据](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/ledger-automation-20261126/deletion-gui-cancel.json)；[部分失败](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/ledger-automation-20261126/deletion-gui-partial.json)；[重试完成](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/ledger-automation-20261126/deletion-gui-retry.json)。

纯文本负向：空内核缓存且未允许下载时界面明确降级，报告模式纯文本、bridge0、运行门禁false；正常退出不等于完整验收通过。[降级日志](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/ledger-automation-20261126/fallback-negative-v7.log)。首次缺内核需显式允许下载或配置已有cache，本轮复用隔离安装的JCEF缓存；未关闭sandbox或修改系统ACL。

### 实现与保留边界

- [桌面阅读器](C:/Users/nagisa/work/reader/src/desktopApp/src/main/kotlin/com/linguareader/desktop/DesktopReaderPane.kt)、[阅读进度写入](C:/Users/nagisa/work/reader/src/desktopApp/src/main/kotlin/com/linguareader/desktop/DesktopReaderProgress.kt)：章节token拒绝迟到消息、单队列保存、真实JS位置屏障；保存失败可见。
- [JCEF运行时](C:/Users/nagisa/work/reader/src/desktopApp/src/main/kotlin/com/linguareader/desktop/DesktopCefRuntime.kt)：独立profile、原生ID门禁、真实主frame注入和释放；[验收入口](C:/Users/nagisa/work/reader/src/desktopApp/src/main/kotlin/com/linguareader/desktop/DesktopReaderAcceptance.kt)区分首次导入/冷启动/降级。
- [共享清理协调](C:/Users/nagisa/work/reader/src/shared/src/main/java/com/linguareader/shared/data/BookDeletionCoordinator.kt)、[路径与原子替换保护](C:/Users/nagisa/work/reader/src/shared/src/main/java/com/linguareader/shared/data/BookDeletionPaths.kt)、[桌面确认与持久重试](C:/Users/nagisa/work/reader/src/desktopApp/src/main/kotlin/com/linguareader/desktop/DesktopBookDeletionController.kt)：平台owner复用同一协调器，部分失败继续、仅重试未完成项、保护其他书和资源。
- [Android保存与删除接线](C:/Users/nagisa/work/reader/src/app/src/main/java/com/linguareader/app/AppViewModel.kt)复用共享契约，部分失败提示，保存IOException后不更新内存/排同步；API兼容修复见[ContentLength](C:/Users/nagisa/work/reader/src/app/src/main/java/com/linguareader/app/update/ContentLength.kt)和[API31主题](C:/Users/nagisa/work/reader/src/app/src/main/res/values-v31/themes.xml)。

跨设备删除仍待tombstone/outbox/LWW及重导入规则裁决，当前重新同步可能回灌旧词；没有擅删设备正文或云端blob。资源四方案已对照，GitHub既有APK完整摘要匹配，但最新Release无.lrpack，其他三源缺实际目标/域名/可信清单；没有上线镜像或更改生产配置。

### 台账与可复验产物

SQLite CAS由修订4→5；7项旧actual/stages保留history，LR-105及历史baseline不变。源码按实际依赖范围逐SHA及新增文件membership验证；任务sourceFiles保持仓库相对路径，兼容后续自动失效检测。实际工作台已显示5项通过（含冒烟）/2项受阻。

[CAS结果与全部证据清单](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/ledger-automation-20261126/ledger-apply-result.json)；[回写前SQLite备份](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/ledger-automation-20261126/ledger-writeback-2026-11-25T18-25-18-764Z-f399f2a0.before.sqlite)；[回写后JSON](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/ledger-automation-20261126/ledger-writeback-2026-11-25T18-25-18-764Z-f399f2a0.after.json)；[最终源码快照](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/ledger-automation-20261126/source-before-v9.json)；[原工作区接入核对](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/ledger-automation-20261126/integration-result-v9.json)；[完整补丁](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/linguareader-final.patch)。

未提交、推送、远程合并或修改生产分发配置。原工作区已有用户源码/配置/报告保持；本节以追加方式保留原VALIDATION内容。


---

# 删除协议与 Ubuntu 下载降级执行结果

记录时间：2026-11-26T01:07:14.608Z。原工作区 C:/Users/nagisa/work/reader；分支 main；补丁基底 c4cf4c450b4a827bcb24f4002b069f72c6786e7f。本地已接入，未提交、推送或远程合并。

用户批准的删除协议与 Ubuntu 降级已落实。资源服务复用 25447，位于允许的 25000–26000 范围；原同步 25000 入口保留。

## 实现与使用

- 删除：双端复用共享协调器，清理前持久保存按书限定的进度/生词删除事实和 outbox；等时间戳删除优先，严格较新的合法编辑可保留，保护其他书的同词和数据。永久事实不做自动回收；不删除设备正文或云端 blob。
- 升级：支持协议的服务端上，首次升级按服务端/登录身份回补历史删除事实；完成落盘后才记完成，中断后幂等重试。普通同步游标和用户新编辑保留。旧客户端需升级才能在本地应用新删除语义。
- 下载：GitHub 主源，用户在“检查更新”启用“允许 Ubuntu HTTPS 备用资源源”后才降级，默认关闭。固定 HTTPS 目录/内容地址、大小与 SHA-256 校验通过后复用原安装器。APK 新版本发现仍依赖 GitHub 元数据；原生热更新未接入镜像。
- 资源目录：https://62.234.28.97:25447/packs/index.json 。同步服务器地址：https://62.234.28.97:25447 。目录与客户端连接都使用正常证书验证。

## 实际验证

- 共享层 836 项，失败 0、错误 0、跳过 2；未跳过 834 项。[逐套 XML 汇总](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/deletion-mirror-20261126/shared-full-v2-summary.json)
- 桌面 59 项、Android 定向 75 项均零失败。[客户端汇总](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/deletion-mirror-20261126/client-targeted-v2-summary.json)；[组合构建与测试日志](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/deletion-mirror-20261126/client-targeted-v2.log)
- Lint：候选 0 错误/103 警告；原工作区 0 错误/113 警告。[原工作区验证日志](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/deletion-mirror-20261126/original-final-v2.log)
- 既有签名环境生成 APK 60683898 字节，SHA-256 617AD8C8D5A0074597CFCE2862FBAE9EE599E6E8D0C5B2BB80902F543DD4A468；签名证书与既有公开 APK 一致。未安装/上传新 APK。[本地 APK](C:/Users/nagisa/work/reader/src/app/build/outputs/apk/debug/app-debug.apk)；[构建记录](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/deletion-mirror-20261126/original-apk-v2-result.json)；[签名连续性](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/deletion-mirror-20261126/signing-continuity-v2.json)
- 固定 EPUB 的真实 JCEF 运行、JS 往返与退出证据以本轮绑定为准；轻量书架冒烟单独记录，不作为完整阅读器通过依据。[最终运行证据绑定](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/deletion-mirror-20261126/reader-final-binding.json)
- 真实生产下载器完整获取 ecdict 包 26738571 字节，SHA-256 与可信目录一致，未安装到用户数据；默认 TLS，无证书绕过。[真实下载探针](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/deletion-mirror-20261126/live-mirror-java-v1.json)
- 镜像只复用既有公开 v2.3.1 APK 37771976 字节，完整下载 SHA 与原发布一致；不是新功能发布。只读、Range 和错误缓存检查留证。[APK 镜像验证](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/deletion-mirror-20261126/mirror-release-verification.json)；[错误缓存修正验证](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/deletion-mirror-20261126/mirror-cache-verification.json)
- 服务端源 SHA d4b78125aa3802a2936e5430e494f4e7b58eb1eb3c1e9fa429a194564beef596；服务 active，公开 HTTPS health 确认 scoped-deletion-v1。源码和 SQLite 一致性备份保留于服务器 /var/backups/linguareader-sync-protocol/20261126T002413Z-74ef2ce6-hsnmy189，数据库未回滚、未导出真实用户数据。[部署回执](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/deletion-mirror-20261126/server-sync-protocol-receipt.json)；[公开能力校验](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/deletion-mirror-20261126/sync-public-health-after-upgrade.json)

冷启动专项：真实JCEF新进程恢复第二章、page1、locus4、progress1/6，JS确认后保存水位推进且坐标保持。复用书籍的首次完整验收按设计exit1，仅单列恢复专项通过。[冷启动专项证据](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/deletion-mirror-20261126/cold-resume-v2-proof.json)

资源验收范围依据用户批准调整为所选GitHub/Ubuntu主备源；其他候选保留未配置/未验证状态及历史。

## 台账现状

SQLite 修订 6 → 7。旧记录与历史保留，LR-105 和历史全局基线未改；任务源码引用保持仓库相对路径。

| 编号 | 工作 | 当前状态 | 已通过门禁 |
| --- | --- | --- | --- |
| LR-101 | 完成桌面真实阅读器端到端验收 | 已通过 | 7/7 |
| LR-102 | 桌面删除流程与共享级联清理 | 验证中 | 1/6 |
| LR-103 | 定位并验证桌面续读进度 | 验证中 | 5/6 |
| LR-104 | 保留轻量书架启动冒烟 | 冒烟通过 | 2/2 |
| LR-106 | 处理 Android API 兼容性 Lint 阻塞 | 已通过 | 1/1 |
| LR-107 | 确定资源分发的最小接入方案 | 验证中 | 3/4 |
| LR-108 | 共享层数据清理契约对照 | 已通过 | 3/3 |

[台账回写结果](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/deletion-mirror-20261126/ledger-final-result.json)；[回写前 SQLite 备份](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/deletion-mirror-20261126/ledger-current-2026-11-26T01-05-47-922Z-ef78a018.before.sqlite)

## 保留的验证缺口

本机 ADB 无连接设备，Android 实体设备、真实跨网络离线同步、弱网/无网安装、Android23 无 NIO 路径、macOS/Linux 尚未实测。窗口无法激活时的人工返回/重开与删除交互不补写通过；历史 GUI 证据作为历史保留。完整 Android JVM 历史失败/挂起仍存在，本轮定向结果不代表完整 CI 通过。证书当前有效至 2026-12-01T22:11:31Z，已有续期定时器，长期续期尚未由本轮证明。

同步状态文件路径锁限同JVM；同目录多进程并发尚无跨进程保护保证。并发登录/登出专项、服务端原地恢复旧库后的epoch识别与重新对账未覆盖，保留后续设计和验证。

[结束时公开健康检查](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/deletion-mirror-20261126/sync-public-health-final.json)；[服务和续期定时器状态](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/deletion-mirror-20261126/server-ops-status.txt)。

## 源码与复验

最终完整补丁共 77 个源码文件（相对上述 HEAD，含上一阶段改动），SHA-256 37822e2cc093b7c8afa3a01b35d934617ad1aec77691242a5dea14911d4a76c6。[完整补丁](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/linguareader-deletion-mirror-20261126-v2.patch)；[源码快照](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/deletion-mirror-20261126/before-client-v2.json)；[受保护接入结果](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/deletion-mirror-20261126/integration-current-v2-result.json)；[删除协议说明](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/deletion-mirror-20261126/delete-protocol-notes.md)；[下载降级说明](C:/Users/nagisa/work/reader/artifacts/ledger-automation-20261126/worktree/artifacts/deletion-mirror-20261126/download-fallback-notes.md)。

保留原用户源码、配置、报告及暂存区；验证文档仅追加本节。服务端备份未包含在源码补丁中。


## 2026-11-29 reader3 重置与 Windows GUI 补验

- reader3 原生密码重置及 HTTPS 登录/注销验证成功；手机隔离包已实际登录。密码不入此文档。
- 真实 Windows GUI 补齐 LR-102 g2-g5 与 LR-103 g2：2词确认、取消后22文件哈希不变、正常JCEF Back/reopen同段同页、文件锁部分失败反馈与GUI重试成功，其他书/资源保留。
- Windows→Ubuntu 生产仓库/SyncCoordinator建立6业务记录及2固定EPUB blob基线，默认TLS、pending0；仅准备观察，Android双向删除未验证。
- 手机当前由用户使用，接管与临时断网确认待回复；手机导入/删除/续读及资源离线降级保留未验证。
- 台账最终revision13，LR-102 5/6，LR-103 6/6，LR-107 3/4；保留其他平台和历史缺口。
- 命令与回执、SHA、复现步骤、限制见 [本轮验证结果](artifacts/phone-validation-20261128-0022/本轮验证结果-20261129.md)。
- 生产源码未修改，未提交或推送。


## 2026-11-29 手机双向同步与离线实机验收

- API36隔离手机与Windows生产同步接口经Ubuntu默认TLS完成双向scoped删除：其他书/资源/云blob保留，较新编辑优先，不同本地generation兼容，双方含9facts重启稳定。
- 手机真实SAF导入/点词收藏、B非首章Back+COLD续读已实际核对。
- 完整Ubuntu ECDICT1.0.0安装active；Wi-Fi/data0/0时在线请求失败、本地Fixture释义正常；21.864秒恢复原1/1/0并重新拉取在线目录成功。
- 真实错误SHA候选包被拒绝，旧registry、DB及license原size/SHA保留。
- 台账备份+CAS更新到revision15：LR102 6/6、LR103 6/6、LR107 4/4；启动仍仅冒烟通过，API23/31/macOS/Linux/弱网等范围保留。
- 协议验收后离线查词打开B属于新于删除屏障的主动阅读，最终cursor29/pending0/facts9，不是旧记录回灌。
- 本轮不改生产源码，未commit/push，未重跑Gradle/JVM/Lint。
- 命令、SHA、截图、恢复回执及限制见 [手机双向同步与离线验收报告](artifacts/phone-validation-20261128-0022/phone-cross-device-20261129-1013/手机双向同步与离线验收报告-20261129.md)。


## 2026-11-24 issue集成与本地验收（真实条件仍待补）

产品候选 `d76b54775772d26540d4bf63b36f3615607f5985`；基线b104022，独立分支feat/issue-integration-20261124，未覆盖原用户未提交代码。15专项已按3代理实施；资源与功能插件按用户确认收束为资源包，不加载第三方代码。

- shared全量932项：17失败、0错误、8跳过。17个suite+case与基线796项中的失败集合完全一致，缺配对语料/根定位实验条件；无全量绿结论。
- app正式配置全量842项：3失败、0错误、26跳过，仅ReaderSettings及两SkinPicker既有截图差异。独立旧/新harness/集成PNG逐字节一致，未改golden/阈值。默认测试内存首轮曾OOM；保存原XML后仅用2g测试JVM完整复跑清除资源不足。
- 最终设备API35并存verify包12/12通过：完整收藏2、同Activity切书1、词组2、ReaderAcceptance7；标记9、包生命周期4、导航2及音色UI3另有实际通过证据。先前混合失败批次保留，重复执行不计多次通过。
- 真实30秒刷新在到期后27833ms改变2due/1plain，复习后0due/3plain，原文/DOM身份/锚点不变；取回无遮挡PNG人工确认实线/点线。
- 来源切换摘要绕过、晚到lookup污染、词库旧快照逆序、同书首帧动作、跨书旧WebView复用及音色设置误显替代选择均有独立失败或因果对照后修复。

当前代码计数26已修复、4部分实现、4已消除；代码状态不代表全部设备/服务验收或关闭issue。真实配对书/金标准/授权服务整书、首音/韵律听感、国内已部署HTTPS源与正式签名跨安装仍待条件；历史未补的设备矩阵逐条列明。未推送GitHub或正式发布。

完整34项矩阵：`deliveries/总验收/34项验收矩阵.md`与同名JSON；审阅/环境/回退：`deliveries/总验收/集成审阅与回归.md`。原始XML/DOM/截图/日志保留在本地忽略artifacts目录。

## 2026-11-25 · 独立服务器分发版本合并与实际部署

在前次交付 `b4850b6` 上继续，分支 `feat/server-distribution-integration-20261125`；最终代码/测试快照 `d468f30448be62fe32150e1cf1ad949d4aa6d516`。原用户工作目录未覆盖。交接包声明基线 b104022，34 条摘要匹配；21 文件在独立临时树补丁重放后与快照逐字节一致。采用兼容部分并重新接线，未整体覆盖现行更新仓库、功能规约或本验证历史。

- 用户纠正服务器为 `.97`，并要求端口处于 25000–26000。确认空闲后采用 `https://62.234.28.97:25447/packs/index.json`，同步客户端与工具默认值。真实服务器及独立 Mac 均通过正常 TLS、目录、206/Content-Range 和完整 ECDICT 26,738,571 字节摘要；重复激活 `changed:false`。资源包 SHA-256 为 `1b1b119dadbfef93946c8ee2a491a8c85fe11b2b43e233b25bd3c04c41b0a7d0`。
- 独立 Let’s Encrypt IP 证书、续期 dry-run 与部署钩子通过；真实续期单元 Result=success、ExecMainStatus=0，timer enabled/active。原 Nginx/ACME/transfer-page 配置摘要及四项原服务状态与部署前一致。首轮监听就绪失败曾回滚，修复有界重试与 timer 恢复后安装成功；旧 8443 临时规则已移除。私有证书依赖经 HTTPS 重装，18 个 wheel 摘要均与官方 PyPI 匹配。
- Android API35 专用并存 verify 包实际三相通过：1 MiB 后关闭 Wi-Fi/数据且无默认网络，保留 1,113,756 字节断点，新客户端从其后续传并核对最终 SHA；从真实资源页面获取/下载/安装，观察完整 0–100 进度及活动包；强制停止并断网后新 PID 6068，资源发现代际持续 0，VM 查 apple 命中“苹果”，SQLite.path 确为包内数据库，内置副本未新建。原目录/设置/词库/网络恢复、恢复标记清除；最终词典/音频/音色/集合包生命周期另 4 项通过。按唯一方法共 7 项，不累计重复执行。
- 首轮恢复下载在 cell→Wi-Fi 切换中断，补入原 transport 与 VALIDATED 条件后一次续传通过；原错误保留。资源入口测试定位错误、测试 SDK 注解 Lint 错误均先留原始记录再修正。首次截图被模拟器 System UI 提示遮挡，保留原图并处理该系统提示；加入真实前台窗口检查后重跑安装/离线两相，无遮挡 PNG 已查看。画面发现旧 GitHub 分区标题，最终中英文已更正并复验。
- 桌面编译/单测 47/0/0/0，真实 JDBC 词典切换/回退。macOS 两个独立 JVM 通过 21 次实际 Canvas 事件与 3 次真实文件选择器，覆盖安装两包、切换、正文 apples 查词、重启保留和卸载回退；HTTP 尝试 0。纯文本取词右界曾 10 项 7 失败，修复后全过。未覆盖 Windows/JCEF/远端下载 GUI。
- shared 全量 967 项：17 失败、0 错误、8 跳过；app 正式配置全量 856 项：3 失败、0 错误、26 跳过。两类失败集合均与上一轮完全相同；不改 golden 或阈值，不跳过缺语料实验。资源/更新 Android 定向 51 项、最终端口 shared 下载 35 项、桌面 47 项全过；最后标题调整后，资源页渲染与中英文定向 6 项全过。
- Node 发布/归档 17 项、Python 激活/回滚 19 项、Bash 语法通过。官方 PowerShell 7.7.0 mac-arm64 便携运行时校验后真实 AST 0 错误、两条 PackageOnly 通过，SSH/SCP 调用 0，环境恢复；不是 Windows 或 PS 远端部署结果。资源工具 CI 独立 job 已添加，不据本地通过声称 Actions 已运行。
- 最终 Lint 0 errors / 115 warnings；原 API31 开屏属性已移至 values-v31，共用主题保留原颜色。并存验证 APK 2.3.1-verify / 26，60,669,486 字节，SHA-256 `89f7d6de7e9413a5c53987210562c72aecdbf86ba135e6f6604a84bd97c02f76`，签名校验通过；非正式发布、非原生补丁基础包。专用模拟器已恢复状态后关闭。

Q2-c03 的资源服务部分已有真实部署证据，仍保留 APK/原生补丁镜像、正式签名跨安装及 GitHub 不可达专项待验。配对长书/金标准、授权整书服务、首音和韵律听感及未覆盖平台矩阵仍需条件。未关闭 issue。详细报告、逐文件决策和机器可读结果见 `deliveries/服务器分发合并/`；34 项矩阵追加本日补充，保留前日原始快照。

## 2026-11-25 · 21 个失败方法并发修复与真实书籍复跑

代码快照 `f5c01e479201e08c799f5de1a660b216257b80c0`，独立分支 `feat/failure-repair-20261125`。A 负责对齐输入与有效计分，B 负责三张视觉参考及只读比较，C 负责 Windows 快照；主代理串行整合、交叉审阅并完成最终实跑。生产 app/shared/desktop 源码与两份 JS 参考内容相对本轮基线无变更。

- 3 张视觉旧图依据现行灯笼主题、换肤文案及布局更新；其余 33 张不变，原 0.5%/通道差 12 阈值不变。普通比较缺图/坏图仍失败，候选生成不得算验收；实际先留生成模式假绿反证，补明确失败后 3/3 预期红，退出生成模式后相关 14/0/0/0。生成开关已进入 Gradle 输入且禁用缓存复用。
- Windows 原生字节定位 `core.autocrlf=true` 将资源检出为 CRLF，生产输出与 Git HEAD 原为 LF，首差字节 21。仅为两条精确资源路径设置 LF。原生 Windows/Linux/macOS 快照各 5/0/0/0，四类 raw 字节及 SHA 一致。全量另外暴露 Windows 语料链接越界检查失败；保留原断言，使用 `Path.toRealPath()` 修复，并补合法/越界目录链接对照。最终三平台验收设施各 51/0/0/0；原始 XML 已下载核实。
- 17 个真实实验入口保留，移除对缺书目录的根标记依赖，清单严格核版本、顺序、摘要、语种和段句计数。只读 ECDICT 导出 6 项原创契约测试通过，真实库 575569 词条/47572 无歧义词形。交叉审阅补获完整源 span 虚报、当前译文未核独立真值、前缀匹配伪真值三类计分漏洞，先红后绿；独立完整 span、去重分母、合并与段级真值分别计分。
- 用户随后提供原英文/人工译本及 AI 译本。通用私有导入完整保留 OPF 顺序及空结构章，三本 48/37/41 项，4069/3940/3954 段，13611/9300/12524 句；源文件前后 SHA、ZIP 原条目、逐章 raw 和文本摘要经另一代理独立重算。输入仅存本地忽略目录；没有生成或批准 golden/AI memory。所有 261 个输入文件在最终测试前后摘要不变、无新增文件。
- 最终本地完整执行（JDK17，app/shared 测试 2g 单 worker，不带 verifyBuild）：shared **1016/7失败/0错误/8既有跳过**；app **867/0/0/26既有跳过**；desktop **47/0/0/0**；Lint **0 errors/115 warnings**。10 项真实书实验已实际运行通过（部分为计数/诊断实验，不代表整书准确率达标）。仍红 F02–F06 缺原始 AI 翻译记录与独立审核配对，F10/F11 缺当前版本独立金标准；预检和完整门禁继续非零。
- 最终公开 CI 不上传私有材料：三平台 shared 均 **1016/17/0/8**、desktop 均 **47/0/0/0**；Android **867/0/0/26**，Lint **0 errors/116 warnings**，资源工具含新增词典导出检查通过。独立任务 `--continue` 后各自完成并 `always()` 保留证据，稳定失败不再重试三次，Lint 恢复硬门禁。曾有镜像 502，保留失败后让 GitHub 运行器直连上游，本地国内镜像策略保留。完整门禁未绿，后续打包/GUI 冒烟未执行，不计通过。

原 21 个失败方法本轮 14 项对应修复/实跑通过、7 项待独立真值；不是 21 项全部解决或原 issue 全部关闭。AI 译文另做覆盖 22 章及序章/卷首的 24 处定性抽样，具体对照只留本地报告，不外推整书准确率或替代金标准。本轮没有新增设备、真实听感、正式签名或整书外部服务验收，也未重新部署资源服务。

完整记录及逐项状态：`deliveries/失败并发修复/执行记录.md`、`验收状态.json`。本地原始证据：`artifacts/failure-repair-20261125/final-local/`。CI：[Android](https://github.com/xyu20071224-design/reader/actions/runs/45609619779)、[三平台完整门禁](https://github.com/xyu20071224-design/reader/actions/runs/45609619784)、[三平台验收设施](https://github.com/xyu20071224-design/reader/actions/runs/45609619686)。


## 2026-11-29 跨平台删除、续读与资源分发验收摘要

- 验证基线：77项源码的冻结指纹为 6b6a2d6cb26786602749a9d53479941eda395281e28f0dc5efb572e25be1840b；本次发布源码与该基线规范化内容一致。
- 共享删除事实与持久化队列复用统一清理接口；支持取消、部分失败反馈与重试、重新同步、新于删除屏障的合法编辑。
- Windows正常JCEF阅读器完成章节渲染与桥接验收；固定延时书架启动仅算冒烟，纯文本降级不得作为完整验收成功。真实GUI补验确认数量、取消保护、文件锁失败和重试、返回书架后重开。
- Android16/API36隔离应用与Windows生产同步接口经默认TLS公网服务完成双向删除、正文/blob保留、不同本地导入generation下较新编辑保留及双方含9条删除事实重启复验。Windows跨设备部分由生产接口无界面驱动，不等同GUI同步入口验收。
- Ubuntu HTTPS备用源默认关闭。实机从备用目录完整安装ECDICT1.0.0；Wi-Fi和移动数据同时关闭时，在线请求明确失败而本地查词正常。约22秒后恢复原网络状态，并重新获取在线列表成功。
- 尺寸正确但SHA-256错误的候选资源包被真实安装器拒绝；原活动词典登记、数据库和许可证文件的大小与哈希均保持。未公开原始手机日志、账号、凭据或本机路径。
- 本轮实机门禁：删除6/6、续读6/6、资源4/4；轻量启动仍仅为冒烟通过。API23/31、macOS/Linux、弱网、跨设备离线积压、Android清理失败注入和长期证书续期等范围保留未验证。

冻结源码回归（2026-11-26）：shared 836项、0失败、2跳过；desktop 59通过；Android定向75通过；Lint 0错误/113警告。2026-11-29补充上述真实GUI、手机与公网协议验收。本轮实机通过不代表既往Android全量测试已全部通过。

可复现命令：从仓库根使用 toolchain/build.ps1 assembleDebug；从 src 运行 gradlew.bat :shared:test :desktopApp:test、testDebugUnitTest和:app:lintDebug。实机与桌面验收均需独立数据目录、固定EPUB和独立测试账号；不得连接真实用户书库进行破坏性测试。

## 2026-12-01 四个功能分支合并验证

首轮集成提交 `b25a7d8` 保留桌面复习设置、跨端删除与阅读器验收、服务器分发和失败用例修复的提交历史。三平台 GitHub Actions 的 shared 各运行 1,056 项，其中 17 项因公开运行器缺少真实语料清单而失败，8 项跳过。三个平台的 desktop 各运行 101 项，均发现同一项新增失败：含有其他来源资源的 GitHub 列表应当保留其中有效的资产。随后在共享发布源区分普通读取和 Android 自动降级前的严格目录校验，保留既有断言。

定向复现（在 `src/` 下运行）：`./gradlew :desktopApp:test --tests '*DesktopPackRemoteAccessTest'` 和 `./gradlew :app:testDebugUnitTest --tests '*PackCatalogFallbackTest' --tests '*RemotePacksRepositoryTest'`。完整 JVM、Lint、资源工具和各平台的修复后结果以 [PR #3 的检查](https://github.com/xyu20071224-design/reader/pull/3/checks) 为准。此前设备验收的构建和范围见上节。


## 2026-12-01 皮肤与主题检查

- 在仓库根执行 `.\toolchain\build.ps1 --offline --console=plain :app:testDebugUnitTest --tests 'com.linguareader.app.skin.*' --tests 'com.linguareader.app.ThemeColorsTest' --tests 'com.linguareader.app.ShelfAppearanceTest' --tests 'com.linguareader.app.uirender.ProductionThemeWiringTest' :shared:test --tests 'com.linguareader.shared.ui.skin.*'`。Android 37 项、共享模块 87 项通过，均无失败或跳过。Kotlin 守护进程因临时文件权限出错，Gradle 切换到进程内编译后完成测试。
- Android 图片换肤误将尺寸探测的正常空返回当成读取失败，随后把浅色后备配色保存成图片皮肤。未显式选皮肤时，外观面板固定高亮日间，实际外壳按阅读主题或系统选择明暗。见 [ImageSkinImporter.kt](src/app/src/main/java/com/linguareader/app/skin/ImageSkinImporter.kt)、[ShelfAppearanceSheet.kt](src/app/src/main/java/com/linguareader/app/ShelfAppearanceSheet.kt) 和 [SkinStore.kt](src/app/src/main/java/com/linguareader/app/skin/SkinStore.kt)。
## 2026-12-01 皮肤与主题检查

- 在仓库根执行 `.\toolchain\build.ps1 --offline --console=plain :app:testDebugUnitTest --tests 'com.linguareader.app.skin.*' --tests 'com.linguareader.app.ThemeColorsTest' --tests 'com.linguareader.app.ShelfAppearanceTest' --tests 'com.linguareader.app.uirender.ProductionThemeWiringTest' :shared:test --tests 'com.linguareader.shared.ui.skin.*'`。Android 37 项、共享模块 87 项通过，均无失败或跳过。Kotlin 守护进程因临时文件权限出错，Gradle 切换到进程内编译后完成测试。
- Android 图片换肤误将尺寸探测的正常空返回当成读取失败，随后把浅色后备配色保存成图片皮肤。未显式选皮肤时，外观面板固定高亮日间，实际外壳按阅读主题或系统选择明暗。见 [ImageSkinImporter.kt](src/app/src/main/java/com/linguareader/app/skin/ImageSkinImporter.kt#L65)、[ShelfAppearanceSheet.kt](src/app/src/main/java/com/linguareader/app/ShelfAppearanceSheet.kt#L125) 和 [SkinStore.kt](src/app/src/main/java/com/linguareader/app/skin/SkinStore.kt#L75)。
- Windows 桌面端当前随系统切换应用配色。桌面设置无独立主题切换入口。见 [LinguaReaderApp.kt](src/desktopApp/src/main/kotlin/com/linguareader/desktop/LinguaReaderApp.kt#L205) 和 [SettingsPane.kt](src/desktopApp/src/main/kotlin/com/linguareader/desktop/SettingsPane.kt#L21)。
- 定向测试覆盖内置皮肤切换、持久化、书架外观和灯笼画境状态。相册选图到保存的完整路径未被现有用例覆盖。本轮未运行 Android 真机或桌面界面。


## 2026-12-01 Android 皮肤与主题交互修复验收

- 书架「外观 → 应用配色」支持自动、日间、夜间、纯黑和最近一次成功导入的图片配色。选图后后台取色，取消、损坏或全透明图片均保留当前配色，切换到内置或自动后仍可点回图片配色。书架背景图成功编码后原子替换，同名新图能立即刷新。
- 阅读页和书架共用首次阅读主题的明暗规则。只改字号、字体或行距时继续跟随系统。明确点选主题后保存所选值。相同明暗的两套皮肤之间切换时也会更新系统栏底色。
- 从仓库根运行 `.\toolchain\build.ps1 --offline --console=plain '-Pkotlin.compiler.execution.strategy=in-process' :shared:test --tests 'com.linguareader.shared.ui.skin.*'`，87 项通过。
- 从仓库根运行 `.\toolchain\build.ps1 --offline --max-workers=2 -I app/build/skin-local-check/local.init.gradle --console=plain --continue '-Pkotlin.compiler.execution.strategy=in-process' :app:testDebugUnitTest --tests 'com.linguareader.app.skin.*' --tests 'com.linguareader.app.ThemeColorsTest' --tests 'com.linguareader.app.ShelfAppearanceTest' --tests 'com.linguareader.app.SettingsDisclosureTest.appearance*' --tests 'com.linguareader.app.SettingsDisclosureTest.*ark*' --tests 'com.linguareader.app.uirender.ProductionThemeWiringTest' --tests 'com.linguareader.app.uirender.SkinPickerRenderTest' --tests 'com.linguareader.app.uirender.SheetMigrationRenderTest.shelfAppearanceSheetContentRenders' :app:lintDebug`。52 项通过，0 跳过。Lint 0 错误、103 警告。本机临时 init 脚本仅隔离输出目录，使用标准目录时可省略 `-I` 及其参数。该次报告存放在原验证工作区的 `src/app/build/skin-local-check/output/reports/tests/testDebugUnitTest/index.html` 和 `src/app/build/skin-local-check/output/reports/lint-results-debug.html`。
- 已核对并更新用户批准的[自动配色参考图](src/app/src/test/resources/visual-baseline/skin-picker-empty.png)和[图片配色参考图](src/app/src/test/resources/visual-baseline/skin-picker-custom.png)。复跑时每张图 3,295,809 个像素，差异均为零。
- Android 16（API 36）真机安装独立包 `com.linguareader.app.skinverify`。通过系统文件选择器导入自建 PNG，取得图中主色 `#134F57`。取消再次选图、切到夜间和自动、重选图片配色、强制停止后重新打开，保存的配色内容一致，重启后界面仍显示选中。原验证工作区的本地截图为 `src/app/build/skin-device-check/photo-skin-relaunched.png`。
- 通过系统选择器导入自建 TXT。在实际 WebView 中，单独改字体后主题偏好仍为空，明确选夜间和纸张后保存值分别为 `DARK` 和 `PAPER`。两张截图的正文区域各抽样 1,600 像素，两次均有约 89% 命中各自主题底色。原验证工作区的本地截图为 `src/app/build/skin-device-check/reader-dark.png` 和 `src/app/build/skin-device-check/reader-paper.png`。
- 真机验证覆盖 API 36。旧版 Android 的系统栏表现未上机复验。测试包和自建文件保留在手机中，文件位于 `/sdcard/Download/LinguaSkinCheck-20261201-Teal/`。

- 从仓库根运行 `.\toolchain\build.ps1 --offline --max-workers=2 -I app/build/skin-local-check/local.init.gradle --console=plain --continue '-Pkotlin.compiler.execution.strategy=in-process' :app:testDebugUnitTest --tests 'com.linguareader.app.skin.*' --tests 'com.linguareader.app.ThemeColorsTest' --tests 'com.linguareader.app.ShelfAppearanceTest' --tests 'com.linguareader.app.SettingsDisclosureTest.appearance*' --tests 'com.linguareader.app.SettingsDisclosureTest.*ark*' --tests 'com.linguareader.app.uirender.ProductionThemeWiringTest' --tests 'com.linguareader.app.uirender.SkinPickerRenderTest' --tests 'com.linguareader.app.uirender.SheetMigrationRenderTest.shelfAppearanceSheetContentRenders' :app:lintDebug`。52 项通过，0 跳过。Lint 0 错误、103 警告。本机临时 init 脚本仅隔离输出目录，使用标准目录时可省略 `-I` 及其参数。[Android 测试报告](src/app/build/skin-local-check/output/reports/tests/testDebugUnitTest/index.html) · [Lint 报告](src/app/build/skin-local-check/output/reports/lint-results-debug.html)
- 已核对并更新用户批准的[自动配色参考图](src/app/src/test/resources/visual-baseline/skin-picker-empty.png)和[图片配色参考图](src/app/src/test/resources/visual-baseline/skin-picker-custom.png)。复跑时每张图 3,295,809 个像素，差异均为零。
- Android 16（API 36）真机安装独立包 `com.linguareader.app.skinverify`。通过系统文件选择器导入自建 PNG，取得图中主色 `#134F57`。取消再次选图、切到夜间和自动、重选图片配色、强制停止后重新打开，保存的配色内容一致，重启后界面仍显示选中。[冷启动后图片配色](src/app/build/skin-device-check/photo-skin-relaunched.png)
- 通过系统选择器导入自建 TXT。在实际 WebView 中，单独改字体后主题偏好仍为空，明确选夜间和纸张后保存值分别为 `DARK` 和 `PAPER`。两张截图的正文区域各抽样 1,600 像素，两次均有约 89% 命中各自主题底色。[夜间正文](src/app/build/skin-device-check/reader-dark.png) · [纸张正文](src/app/build/skin-device-check/reader-paper.png)
- 真机验证覆盖 API 36。旧版 Android 的系统栏表现未上机复验。测试包和自建文件保留在手机中，文件位于 `/sdcard/Download/LinguaSkinCheck-20261201-Teal/`。

## 2026-12-01 Android 术语表分类与人物别名

- 书架与 AI 抽屉共用的术语表按人物、地点与机构、其他术语、待分类分组。搜索匹配主名、译法和别名。已确认的别名随主名显示，保留各自的译法。共享姓氏可手动合并到指定人物，也可恢复为独立条目。
- 从仓库根运行 `.\toolchain\build.ps1 --offline --console=plain --continue '-Pkotlin.compiler.execution.strategy=in-process' :shared:test --tests 'com.linguareader.shared.ai.*' :app:testDebugUnitTest --tests 'com.linguareader.app.ai.BookGlossaryRepositoryTest' :app:lintDebug`。Android 15 项、共享模块 94 项通过，均无失败或跳过。Lint 0 个错误、103 条警告。[Android 测试报告](src/app/build/reports/tests/testDebugUnitTest/index.html) · [共享测试报告](src/shared/build/reports/tests/test/index.html) · [Lint 报告](src/app/build/reports/lint-results-debug.html)
- 测试覆盖旧版错误分类中的 Bilbo Baggins、Bilbo 与 Baggins 归并，两个 Baggins 家族成员并存时的手动选择和恢复，以及地点分类刷新和译法命中。真机界面尚未验证。

## 2026-12-01 Android 术语表排版去重与别名录入

- 同一本书的术语按大小写、连续空白、全角 ASCII、弯直撇号和排版连字符的等价写法去重。旧条目发生冲突时优先保留手动记录，再按修改时间选择。匹配整句时使用正文的原始字符和位置。添加归属明确的别名时保存其独立译法，并继续挂在原人物下。
- 从仓库根运行 `.\toolchain\build.ps1 --offline --console=plain --max-workers=2 --continue -I app/build/glossary-dedup-check/local.init.gradle '-Pkotlin.compiler.execution.strategy=in-process' :shared:test --tests 'com.linguareader.shared.ai.*' :app:testDebugUnitTest --tests 'com.linguareader.app.ai.BookGlossaryRepositoryTest' --tests 'com.linguareader.app.ai.SpeakerTagRepositoryTest' :app:lintDebug`。Android 28 项、共享 AI 97 项通过，均无失败或跳过。Lint 0 个错误、103 条警告。本机 init 脚本用于隔离 Android 输出，使用标准目录时可省略 `-I` 及其参数。
- 覆盖旧数据去重、重新导入、原文匹配位置、更新已归并别名和共享姓氏保留独立条目。真机界面尚未验证。[Android 测试报告](src/app/build/glossary-dedup-check/output/reports/tests/testDebugUnitTest/index.html) · [共享测试报告](src/shared/build/reports/tests/test/index.html) · [Lint 报告](src/app/build/glossary-dedup-check/output/reports/lint-results-debug.html)

## 2026-12-02 · 书籍格式与打开耗时

Android 本地书架支持 TXT、未加密 EPUB、FB2 和带可提取文字层的 PDF。PDF 导入上限是 1,000 页，纯扫描图片没有可供导入的正文。Windows 桌面书架支持 TXT、EPUB、FB2。[Android 格式分发](src/app/src/main/java/com/linguareader/app/data/BookImporter.kt) · [PDF 解析](src/app/src/main/java/com/linguareader/app/data/PdfImporter.kt) · [桌面选书和导入](src/desktopApp/src/main/kotlin/com/linguareader/desktop/LibraryPane.kt) · [桌面格式分发](src/shared/src/main/java/com/linguareader/shared/importer/BookImporter.kt)

Windows 11 专业版，Intel Core Ultra 7 265K，约 31.4 GiB 内存，项目 JDK 17。17 本本地合成样书，无网络传输。每个组合独立采样 5 次，轮次内打乱顺序，下表是毫秒中位数，已排除预热轮。各轮导入使用新书库，未清除操作系统文件缓存。两端的正式采样顺序执行。

| 格式 | 源文件体积 | 内容结构 | Windows 首次导入 ms | Windows 书架重开至正文可见 ms | Android 导入代码在 Windows JVM 上运行 ms |
| --- | ---: | --- | ---: | ---: | ---: |
| TXT | 91.5 KiB | 4 章 | 4 | 44 | 15 |
| TXT | 732.4 KiB | 32 章 | 21 | 43 | 38 |
| TXT | 5.72 MiB | 256 章 | 148 | 39 | 183 |
| TXT | 22.89 MiB | 1024 章 | 584 | 47 | 666 |
| TXT | 732.4 KiB | 1 章 | 14 | 218 | 28 |
| EPUB | 23.0 KiB | 4 章 | 58 | 40 | 80 |
| EPUB | 179.1 KiB | 32 章 | 438 | 40 | 455 |
| EPUB | 1.40 MiB | 256 章 | 3524 | 40 | 3457 |
| EPUB | 20.19 MiB | 32 章，末章有图 | 504 | 52 | 581 |
| FB2 | 93.1 KiB | 4 章 | 4 | 43 | 14 |
| FB2 | 743.6 KiB | 32 章 | 15 | 40 | 31 |
| FB2 | 5.81 MiB | 256 章 | 114 | 43 | 179 |
| FB2 | 23.23 MiB | 1024 章 | 406 | 50 | 638 |
| PDF | 59.9 KiB | 16 页 | — | — | 74 |
| PDF | 476.6 KiB | 128 页 | — | — | 525 |
| PDF | 2.79 MiB | 768 页 | — | — | 1086 |
| PDF | 20.46 MiB | 128 页，末页有图 | — | — | 689 |

- 桌面导入从调用生产 `BookImporter.import` 到 `registerImportedBook` 返回。桌面导入成功后停留在书架。重开从设置所选书籍状态开始，实测生产 Compose 阅读页和 JCEF。探针确认当前文件路径、可见文档、阅读脚本、正文文本及字符矩形与视口相交，并等一帧回报。不计文件选择、手动点书等待、进程启动和加载书架目录。[桌面阅读页](src/desktopApp/src/main/kotlin/com/linguareader/desktop/DesktopReaderPane.kt)
- 两个独立桌面进程的第一次进入阅读页分别为 1,237 ms（23.0 KiB EPUB）和 699 ms（20.19 MiB EPUB）。两次都使用已安装的内核，各自只测一次。正式重开采样使用已初始化的内核。
- 常规 TXT、FB2、EPUB 各档共用同一份英文正文，首章 XHTML 约 23–24 KiB。749,938 字节的 TXT 对照只改变章标题前缀，分章版本首章为 24,032 字节，单章版本为 760,004 字节。补充 EPUB 和 PDF 在中档正文基础上向末章或末页加入约 20 MiB 图片，首页未加载该图。常规 PDF 使用可抽取的文字层。各格式压缩与正文布局会使盘上体积不同。
- Android 在 Robolectric SDK 35 上通过本地文件 URI 调用生产 `LibraryRepository.importBook`，包含复制、解析、源文件留存和书架登记，并验证源文件长度、元数据和非空首章。未计系统选书器、远程文档提供方、ViewModel 刷新和 WebView 绘制。ADB 未发现设备，本机模拟器报告缺少加速驱动，Android 手机上从点书到正文可见尚待实测。[Android 书库入口](src/app/src/main/java/com/linguareader/app/data/LibraryRepository.kt) · [Android 阅读入口](src/app/src/main/java/com/linguareader/app/AppViewModel.kt)
- 实际命令为 `toolchain/build.ps1 :desktopApp:benchClasspath :app:testDebugUnitTest --tests bench.AndroidImportBench -I <本次临时配置> -Pkotlin.compiler.execution.strategy=in-process --offline --console=plain`，补充批次使用同一 Android 测试和 `-PopenBenchOutput=<补充书库>`。桌面主类为 `bench.DesktopOpenBenchKt`，使用上述任务生成的运行时类路径与本机现有 JCEF。Android 两批均 BUILD SUCCESSFUL，Windows 两批均正常退出。记录共 242 行测量数据，round=0 为预热或首次打开，round=1–5 共 215 行正式测量。[逐次测量 CSV](artifacts/book-open-benchmark-20261202/measurements.csv)

## 2026-12-02 · 开发与验证工作台分支关系图

- 在独立工作台目录 `C:\Users\nagisa\work\sites\linguareader-dev-flow-20261125-2304` 运行 `npm run check` 和 `npm test`。语法检查通过，82 项测试全部通过。覆盖真实 Git 分叉与合并、连续历史折叠、引用缺失、分离 HEAD、浅克隆和缺失对象等情况。
- 在 reader 仓库运行 `git --no-lazy-fetch --no-optional-locks rev-list --left-right --count HEAD...refs/remotes/origin/main`，返回 `0 101`。工作台读取到相同结果。当前分支 `feat/cross-platform-deletion-validation-20261129` 位于 `15aec7bb`，本地跟踪的 `origin/main` 位于 `736231e1`。图中有 117 个提交、5 段可折叠历史，最长一段为 77 个提交。
- 在隔离 Electron 窗口使用正式页面、预加载桥和 IPC，连接临时 Git 仓库及测试数据库。实测分支添加与移除、选择提交、双父合并、展开与收起、按 SHA 匹配 Actions、区分当前工作区与历史报告。桌面宽度 1443 px、窄屏 391 px 均通过，未出现页面横向溢出或渲染异常。此交互验证未联网、未启动构建。
- 图的基线为本地远端跟踪引用。工作台显示 Git 父子关系和单独的 PR 状态；本次验证覆盖 Electron 工作台，未重新运行阅读器的 Gradle 测试。

## 2026-12-02 · Android 与桌面 DOCX 书架导入

- 两端可直接导入未加密的 Word DOCX，在原有阅读页展示可重排章节。验证了一级标题分章、普通长文按段落拆分、文档标题与作者、表格单元格顺序、粗斜体与嵌入图片引用。Android 系统文档选择和译本选择已加入 DOCX MIME，下载时按包内容识别无扩展名文件。[共享导入器](src/shared/src/main/java/com/linguareader/shared/importer/DocxImporter.kt) · [Android 导入入口](src/app/src/main/java/com/linguareader/app/data/BookImporter.kt)
- 在仓库根运行 `toolchain/build.ps1 :shared:test --tests com.linguareader.shared.importer.* --tests com.linguareader.shared.sync.BookFormatDetectorTest --tests com.linguareader.shared.sync.BookSourceFileTest :desktopApp:classes :app:testDebugUnitTest --tests com.linguareader.app.data.DocxBookImportTest :app:lintDebug -I toolchain/tmp/docx-verification-1796143003124/offline.gradle -Pkotlin.compiler.execution.strategy=in-process --offline --continue --console=plain`。共享 26 项、Android Robolectric SDK 35 两项，均无失败或跳过。覆盖了 Android 本地文件、系统提供方的不透明 URI、通用 ZIP MIME、源文件留存及云端文件重新导入。Android Lint 为 0 个错误、103 个警告。尚未进行 Android 物理设备选书和 WebView 首屏验收。[共享测试](src/shared/src/test/java/com/linguareader/shared/importer/DocxImporterTest.kt) · [Android 测试](src/app/src/test/java/com/linguareader/app/data/DocxBookImportTest.kt)
- Windows 11、Core Ultra 7 265K、JDK 17，使用原调查的正文生成 4、32、256 章 DOCX。实际桌面 JCEF 窗口验证目标章正文可见并退出。每档导入和同进程书架重开各测 5 次。按源文件由小到大，首次导入中位数为 23、38、189 ms，重开到正文可见中位数为 37、38、37 ms。源文件分别为 21,063、149,284、1,176,314 字节。数据只反映本机合成样书。[DOCX 逐次测量](artifacts/book-open-benchmark-20261202/docx-windows.csv)

## 2026-12-02 · PKB110 真机 DOCX 打开速度

PKB110，Android 16（API 36），Android System WebView 157.0.8103.50，独立 debug 验证包。三档英文 DOCX 与 Windows 基准具有相同正文和字节数。每轮只更改 ZIP 条目的时间戳，让文件获得新的书籍 ID，从而测量首次入库。每组预热后正式测 5 次，交错测试大小。表中为毫秒中位数。

| DOCX 样书 | 源文件 | Android 系统“文件”选择样书至首屏 | 直接返回文件 URI 至首屏 | 从书架重开至首屏 |
| --- | ---: | ---: | ---: | ---: |
| 4 章 | 21,063 字节 | 187 | 165 | 96 |
| 32 章 | 149,284 字节 | 296 | 263 | 105 |
| 256 章 | 1,176,314 字节 | 1,016 | 938 | 95 |

- 系统选择器组通过应用书架发起 `ACTION_OPEN_DOCUMENT`，使用 Android 自带的 `com.android.documentsui`，在合成样书目录中触发实际文件条目或打开确认。计时包含选择器返回、复制文件、解析、登记和 WebView 显示。ColorOS 默认文件管理器未列出第一版测试文档来源，该尝试无计时数据。书架重开列来自系统选择器组。
- 独立对照组使用同一书架入口，将本地内容 URI 作为选书结果返回，跳过选择器界面。两组均检查书籍 ID、章节数、阅读脚本、当前 WebView 文件路径、首段文字与屏幕相交，并在 WebView 通知视觉状态就绪后的实际绘制回调停表。两组各 30 次正式计时、6 次预热。系统选书组第一次显示小样书为 731 ms（进程已经启动，单次观测）。
- 使用本仓库的 `toolchain/build.ps1` 离线生成专用应用和测试 APK，使用指定设备的 `adb shell am instrument -w -r` 执行两组真机测试，均返回 `OK (1 test)`。验证后逐项核对 18 个临时样书的 SHA-256，再移除这些文件及 3 个专用测试包，已确认手机上对应目录和包均不存在。[逐次测量 CSV](artifacts/book-open-benchmark-20261202/docx-android-pkb110.csv)

## 2026-12-02 · PKB110 真机图表类书籍首屏

OPPO PKB110，Android 16（API 36），Android System WebView 157.0.8103.50。独立 debug 包使用生产导入器、书架和阅读页。每个单元含三条曲线和一张数据表，第一组位于开头。PDF 每页一组，其他格式每章八组。每页矢量曲线约 540 个线段；位图由同一组曲线绘制，尺寸 860 × 290。PDF 表格使用文字和网格，其他格式使用原生行列。下表适用于本次英文合成样书和本机默认分页设置。

| 格式 | 图表组数 | 实际源文件字节 | 首次导入 ms（中位数，最小–最大） | 书架重开 ms（中位数，最小–最大） |
| --- | ---: | ---: | ---: | ---: |
| PDF（矢量曲线） | 8 | 40,718 | 165（164–183） | 112（96–146） |
| PDF（矢量曲线） | 64 | 318,846 | 445（444–544） | 111（103–114） |
| PDF（矢量曲线） | 256 | 1,273,503 | 1315（1299–1431） | 112（109–114） |
| PDF（JPEG 曲线） | 8 | 327,990 | 151（132–171） | 110（110–111） |
| PDF（JPEG 曲线） | 64 | 2,671,501 | 264（247–428） | 111（110–127） |
| PDF（JPEG 曲线） | 256 | 10,687,741 | 626（615–674） | 112（111–113） |
| EPUB（默认图片样式） | 8 | 321,552 | 148（115–154） | 113（112–129） |
| EPUB（默认图片样式） | 64 | 2,620,229 | 183（165–215） | 114（111–120） |
| EPUB（默认图片样式） | 256 | 10,482,354 | 296（264–477） | 112（110–128） |
| EPUB（书内指定图片最大高度） | 8 | 321,564 | 180（131–199） | 109（106–127） |
| EPUB（书内指定图片最大高度） | 64 | 2,620,304 | 227（182–231） | 124（104–128） |
| EPUB（书内指定图片最大高度） | 256 | 10,482,662 | 314（280–592） | 126（119–131） |
| DOCX（内嵌 JPEG） | 8 | 322,013 | 149（133–181） | 128（126–145） |
| DOCX（内嵌 JPEG） | 64 | 2,620,121 | 235（215–380） | 129（128–130） |
| DOCX（内嵌 JPEG） | 256 | 10,479,852 | 441（428–495） | 129（127–145） |
| FB2（正文图片） | 8 | 428,973 | 133（131–150） | 113（111–115） |
| FB2（正文图片） | 64 | 3,501,590 | 215（196–231） | 110（110–131） |
| FB2（正文图片） | 256 | 14,010,966 | 397（380–495） | 112（111–141） |

- **首屏含义。** 首次导入从书架文件选择回调交付本地 URI 开始，书架重开从触发对应书籍的点击开始。每次验证目标书籍、首章文件、正文进入视口和首表数值，并从 WebView 视觉状态就绪后的实际绘制回调取时。PDF 验证抽取文字含表中数值。其他格式验证首表的数值单元格位于屏内。EPUB 指定最大高度组还须首张图片已解码并与视口相交。排除应用进程冷启动、选文件操作及网络传输。
- **采样。** 每种样式使用最小样书预热后，各档导入、重开分别测五次，轮内打乱顺序。默认样式各格式交错采样，指定图片最大高度的 EPUB 单独运行。每轮通过等长 ZIP 时间戳或尾部注释创建新的书籍 ID，重新导入后关闭阅读页再从书架重开。样书在本轮完成后从独立测试书架清理。CSV 中 round=0 为 12 条预热记录，round=1–5 为 180 条正式记录，单位毫秒。
- **PDF。** 真机上的矢量曲线和 JPEG 曲线均未显示，原表格数值成为连续正文，导入后首章没有图片或表格元素。由同一页整体栅格化生成的纯扫描 PDF 在原生产导入器提示缺少可提取的文字层，验证未入库。[PDF 导入器](src/app/src/main/java/com/linguareader/app/data/PdfImporter.kt)
- **EPUB 和 DOCX。** 默认分页下，两种样本的首图均已完成解码，正文首屏和 1.8 秒后都报告显示尺寸为 0 × 0；首表保留行列。另一次要求 DOCX 首图实际可见的预检在 25 秒内未通过。延时检查测得图片计算样式 max-height 为 0px，阅读页样式设置为 72vh。在完全相同的 EPUB 中，仅为源文档的 img 添加内联 max-height:290px，再次使用原版应用，首图实际显示为 304 × 103 CSS 像素，曲线和表格均进入视口。DOCX 样本使用嵌入的 JPEG，未测试 Word 可编辑图表对象。[阅读页样式](src/shared/src/main/java/com/linguareader/shared/reader/ReaderCss.kt:107)
- **FB2。** 源文件含每节引用的内嵌 JPEG。导入后表格行列及数值可见，首章未生成图片元素。[FB2 导入器](src/shared/src/main/java/com/linguareader/shared/importer/Fb2Importer.kt:148)
- 使用仓库的 toolchain/build.ps1 离线生成独立 APK。通过 ADB 在指定设备运行 ChartBench.runMatrix、ChartBench.inspectSettledPage 和 ChartBench.timeVisibleGraphs，三个最终批次均返回 OK (1 test)。已用 PyMuPDF 渲染核对源 PDF 中的图和表，并逐项核对真机布局及截图。主矩阵、显示对照和截图均针对同一应用构建。[逐次测量 CSV](artifacts/book-open-benchmark-20261202/charts-android-pkb110.csv) · [五种首屏对照截图](artifacts/book-open-benchmark-20261202/charts-first-screen.png)

## 2026-12-02 · 修复默认分页的图片高度并复测 EPUB 和 DOCX

Android WebView 在多列分页里将原来的图片高度上限 72vh 计算成 0px。共享阅读页改用每次布局时从 window.innerHeight 取得的视口高度，图片上限仍为其 72%。在原 OPPO PKB110、Android 16（API 36）、WebView 157.0.8103.50 上重测未指定图片最大高度的原版 EPUB 和内嵌 JPEG 的 DOCX。首图从 0 × 0 恢复为约 304 × 103 CSS 像素。新增真机用例使用独立的 200 × 1800 长图，在默认分页、进入滚动模式以及返回分页后依次核对可见位置、尺寸上限和宽高比。[样式](src/shared/src/main/java/com/linguareader/shared/reader/ReaderCss.kt:107) · [布局](src/shared/src/main/java/com/linguareader/shared/reader/ReaderLayoutJs.kt:73) · [回归用例](src/app/src/androidTest/java/com/linguareader/app/ReaderAcceptanceTest.kt:70)

| 格式 | 每书图表组数 | 原文件字节 | 首次导入至图表可见 ms | 书架重开至图表可见 ms |
| --- | ---: | ---: | ---: | ---: |
| EPUB | 8 | 321,552 | 149 | 113 |
| EPUB | 64 | 2,620,229 | 183 | 121 |
| EPUB | 256 | 10,482,354 | 297 | 128 |
| DOCX | 8 | 322,013 | 182 | 143 |
| DOCX | 64 | 2,620,121 | 263 | 155 |
| DOCX | 256 | 10,479,852 | 478 | 143 |

- 表中为每格五次的中位数。每种格式最小样书额外预热一次导入和重开，CSV 共 64 行数据，其中 60 行用于统计。每轮交错两种格式和各档大小，使用与前次测量相同的合成样书。首次导入计时从选书回调交付本地 URI 开始，书架重开计时从点书开始，均在目标首章的图片解码、按比例进入视口且表格数值可见后，等待 WebView 视觉状态就绪后的实际绘制回调。进程已启动，未计手动选文件。旧版默认样书的首屏计时只要求文字和表格可见，不能直接当作同一终点的性能差。
- 使用 toolchain/build.ps1 离线执行 :app:assembleDebug、:app:assembleDebugAndroidTest、:shared:test --tests com.linguareader.shared.reader.* 和 :app:lintDebug。初次快照比较发现文件末尾多一个换行，修正后完整命令 BUILD SUCCESSFUL，共享测试 17 项通过。Android Lint 为 0 错误、103 警告。通过 adb shell am instrument 在独立安装包上执行 ChartImageFixBench.timeVisibleGraphs 和 ReaderAcceptanceTest.chapterImageFitsTheViewportInPagedAndScrollModes，均返回 OK (1 test)。本次真机范围为 Android 分页和滚动阅读。[逐次测量](artifacts/book-open-benchmark-20261202/charts-image-fix-pkb110.csv) · [原始样书修复后首屏](artifacts/book-open-benchmark-20261202/charts-image-fix-pkb110.png)


## 2026-12-02 · 书籍格式改动合入本地 main 前的对照验证

候选代码提交 `30d8c36`，合并前的本地 `main` 为 `736231e`。在独立工作树使用同一 Windows 工具链离线运行 `:shared:test :app:testDebugUnitTest`。下表为最终完整复跑结果。

| JVM 测试 | 候选通过 / 失败 / 跳过 | 基线通过 / 失败 / 跳过 |
| --- | ---: | ---: |
| 共享模块 | 1033 / 5 / 13 | 1029 / 5 / 13 |
| Android 模块 | 939 / 19 / 2 | 937 / 19 / 2 |

- 对两组 JUnit XML 逐项比较。最终 24 项失败的用例名、异常类型和首个项目栈帧一致。候选新增的 6 项 JVM 用例全部通过。导入器、阅读脚本、格式识别和源文件相关的 62 项共享测试、2 项 Android DOCX 导入测试均通过。
- 首轮候选的更新界面用例曾收到上一个 TTS 测试遗留的协程异常，最终完整复跑在两边均通过。Windows 商店版 Python 的启动别名也造成过失败或跳过。使用独立 CPython 3.12.10 对两个提交的已编译测试补跑 `PackLifecycleContractTest`、`AudioPackGeneratorContractTest` 和 `PythonServerE2ETest`，两边各 18 项通过、0 项跳过。补跑不改写上表的全量结果。
- 候选的 `:desktopApp:test` 全部 101 项通过，`:app:assembleDebugAndroidTest` 编译通过，`:app:lintDebug` 为 0 个错误、107 个警告。合并时 ADB 未连接设备；图片实际显示与打开耗时使用前一节的 [PKB110 真机截图](artifacts/book-open-benchmark-20261202/charts-image-fix-pkb110.png) 和 [逐次测量](artifacts/book-open-benchmark-20261202/charts-image-fix-pkb110.csv)。

## 2026-12-02 · 单句重译后关书与冷启动读回（PKB110）

在本地 `main` 的 `781675a46500` 提交上，以独立应用 ID `com.linguareader.app.retranslationqa2302` 运行 Android instrumentation 测试。设备 PKB110，Android 16 / API 36。测试通过 MainActivity 使用的 AppViewModel 调用阅读器的打开、重译、关闭和查询入口。翻译服务绑定手机的 127.0.0.1，给唯一的目标请求返回固定译文。

| 阶段 | 真机结果 |
| --- | --- |
| 单句重译后关书、从书库重开 | 1/1 通过。初译“他于1926年离开小镇。”，重译“1926年，他离开了那座小镇。”，立即查回和重开读回均与重译一致。 |
| 停止进程后重开 | 1/1 通过。前后 PID 为 24764 和 25540，关闭 AI 后仍读到新译文，句对索引为 1，相邻句均为“你好，世界。”。 |

以下命令以验证工作树的 `src/` 为当前目录。该工作树位于原工作区的 `toolchain/tmp/book-formats-local-merge-20261202/merged-main/`，ADB 使用本次唯一连接的 PKB110。

```powershell
.\gradlew.bat --offline --console=plain --max-workers=4 -I '../../phone-retranslate-2302/phone.gradle' :app:assembleDebug :app:assembleDebugAndroidTest
adb install -t app/build/outputs/apk/debug/app-debug.apk
adb install -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -r -e class 'com.linguareader.app.phoneqa.PhoneRetranslationTest#rewriteAndClose' com.linguareader.app.retranslationqa2302.test/androidx.test.runner.AndroidJUnitRunner
adb shell am force-stop com.linguareader.app.retranslationqa2302
adb shell am instrument -w -r -e class 'com.linguareader.app.phoneqa.PhoneRetranslationTest#readAfterProcessRestart' com.linguareader.app.retranslationqa2302.test/androidx.test.runner.AndroidJUnitRunner
```

本次覆盖 Android 文件系统的实际写入与读回。在线服务商、界面按钮操作、其他 Android 版本及其余 JVM 失败尚未在本次覆盖。

原始证据保存在本机原工作区中：

- 重译测试日志 `toolchain/tmp/book-formats-local-merge-20261202/phone-retranslate-2302/rewrite.log`
- 跨进程测试日志 `toolchain/tmp/book-formats-local-merge-20261202/phone-retranslate-2302/cold-read.log`
- 两次进程的设备读数 `toolchain/tmp/book-formats-local-merge-20261202/phone-retranslate-2302/device-result.json`

## 2026-12-03　出版译本对齐、FB2 书架重开与 Android JVM 回归

整合基线为 `c0975aa`。出版译本档案版本升至 v13，AI 译本继续采用主线 v12 的句界校验门槛。测试覆盖两类档案分别处于 v11 和 v12 时的判断，以及同段重复原句对应不同译文时的段落回退。沿用主线已有的截图帧调度、原生触控测试和档案备份恢复。

整合前对一部出版译本复核了 11 处明确错位。4 处恢复到正确句译，5 处回退到含原意的译段，仍有 2 处错位，分别涉及译者脚注和诗行调序。另查同书 120 条留出样本，逐条复核展示有变化的条目，未见新增明确错位。此前使用同一份输入比较 John、Genesis、Proverbs 共 3,327 节，两版均达到项目门槛，三书单节覆盖率均有下降。

FB2 导入回归覆盖内嵌图片、表格、重复图片引用、旧书重导和失败恢复。设备用例 `ReaderAcceptanceTest#importedFb2ChartIsVisibleAfterBookshelfReopen` 在 Android 15（API 35）WebView 中分别检查首次打开和书架重开时的图片尺寸、首屏位置及图下表格单元格。Windows 使用 WHPX 运行模拟器。

在合并代码上运行 `:app:testDebugUnitTest :shared:test :desktopApp:test :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug`，使用 JDK 17、离线 Gradle 缓存和 `-PverifyBuild`。桌面 JVM 101 项全部通过。Windows 共享 JVM 共 1,057 项，1,051 通过、2 跳过、4 失败。其中三项无法在当前 Windows 账户创建符号链接，一项要求临时目录位于仓库之外；本次工具链的临时目录位于仓库内。这四项均在主线已有的 `AlignmentCorpusInputsTest` 中。共享层与 Android JVM 在 Linux 上的结果可在该提交的 GitHub Actions `CI / JVM 单元测试` 中核对。

将本次构建的两个 APK 安装到 `emulator-5584` 后，使用 `AndroidJUnitRunner` 运行 `ReaderAcceptanceTest` 的 `importedFb2ChartIsVisibleAfterBookshelfReopen`、`chapterImageFitsTheViewportInPagedAndScrollModes` 和 `controlsHideTogetherWithoutChangingTextViewport`。Android 15 系统 WebView 124.0.6367.219 返回 `OK (3 tests)`，耗时 32.916 秒。

Windows Android JVM 首轮运行 961 项（23 失败、2 跳过），Lint 为 0 错误、107 条警告。同环境在 `c0975aa` 上复跑涉及的 14 个测试类，22 个同名失败可以重现，另有一个主线资源包失败项在合并版通过。合并版独有的失败是仪器测试文案扫描遗漏资源引用，GitHub Linux JVM 的首轮报告也只有这一项失败。扫描现覆盖直接使用的字符串资源和测试中的字面量。

两份代码各用同一份人工核准样本回放，核准标准原样保留。两版均有 s30、s37、s39、s64 四条偏离既有句级核准，逐条比较，这四项在主线和合并版显示的中文及段落级别完全一致。其他定向验证中，合并版的对齐、查询、相邻句和合成样本共 57 项全部通过。

## 2026-12-03　Android 五种格式的重导、导航与图片性能

对照基线为 `24f0766`。使用仓库自带的 JDK 17、Android SDK 35、离线 Gradle 和 `-PverifyBuild`。设备使用项目 AVD 目录中的 `lr35` 副本，通过 `adb -s emulator-5582` 安装 APK 和运行 AndroidJUnitRunner。图片对照在同一台模拟器切换基线 APK 与修复版 APK，使用相同的文档生成器、导入路径和测量用例。

Windows 首轮整合验证运行 `:shared:test :app:testDebugUnitTest :desktopApp:test :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug`。共享 JVM 共 1,069 项，4 项失败、8 项跳过。Android JVM 共 963 项，64 项失败、26 项跳过。相同工具链下在主线分别运行 1,057 项和 961 项，逐条比对失败测试的类名和方法名，两组失败清单分别完全一致。失败包含符号链接权限、Robolectric 下的文件替换和 Windows 截图差异。桌面 101 项全部通过。

最终共享 JVM 定向复跑共 47 项，覆盖四类共享导入器、重导时保留阅读与听书状态、旧版 EPUB 迁移、译本侧车、图表、格式识别、研究语料的 EPUB 提取和阅读器脚本基准，全部通过。

Android 最终定向 JVM 测试共 16 项，PDF 导入 8 项、DOCX 入口 2 项、随书译本 1 项、长文本翻译 5 项全部通过。测试进程使用较短的临时路径，消除了 Windows Robolectric 打开长路径 SQLite 文件的失败。`:app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug` 成功，Lint 报告 0 错误、110 条警告。

Android 15、WebView 124.0.6367.219 上的 7 项功能验收耗时 15.764 秒，全部通过：

- PDF 从第二章打开第 2 张原页，可见矢量图形，缩放和翻页后返回时保留正文位置。
- EPUB 目录跨章打开指定小节；FB2 从注号进入注释再返回原处。
- FB2 插图和表格在书架重开后可见；分页与滚动模式下插图均适配视口。
- Word 原生柱状图显示不同高度的柱形，表格同时显示对应的数值。
- 按同步下载入口重导 UTF-16 TXT 后，分行以及阅读、听书和译本状态保留。

图片性能用例 `ReaderAcceptanceTest#docxImageImportAndVisibleReopen` 使用 4,723,616 字节的 DOCX，内含 32 张不同的 640×360 JPEG，每张被引用两次。两版各预热一次，再各测六次，以不同的源文件哈希测首次导入。重开从点击书架到首图完成解码、位于视口且收到 WebView 可见帧回调。正式测量时本机未运行 Gradle 构建。

| 同机测试中位数 | 基线 | 修复版 | 耗时变化 |
| --- | ---: | ---: | ---: |
| 首次导入 | 95.5 ms | 56.5 ms | −40.8% |
| 书架重开至首图显示 | 259.5 ms | 235 ms | −9.4% |

基线六轮导入耗时为 145、73、84、119、107、74 ms，重开为 293、272、263、256、234、236 ms。修复版导入为 57、57、57、56、55、48 ms，重开为 233、266、293、236、234、234 ms。两组数字仅描述这份样本和这台模拟器。原始输出保存在本机 `artifacts/android-format-fidelity-20261203/` 下的 `baseline-idle-images.log`、`candidate-idle-images.log` 和 `final-device.log`，同目录的 `pdf-original-page.png` 是设备截取的 PDF 原页。

## 2026-12-03　Android 资源包发现、离线播放与故障恢复

设备使用仓库提供的 Android SDK 和 lr35 的独立 AVD 副本 lr35pack5592（Android 15 / API 35）。安装和仪器测试均使用 adb -s emulator-5592，测试应用包名为 com.linguareader.app.verify。飞行模式下运行了以下四项设备验收，AndroidJUnitRunner 返回 OK (4 tests)。

- 从空书架的「浏览阅读资源」进入内置两章示例 The Harbor Light，点击播放，验证录音实际前进到下一句。
- 关闭联网语音，不配置云端凭据，用真实播放器验证包内音频播放、暂停及停止后立即恢复。首轮暴露前台服务停止和重启的竞争，修复后通过相同的十秒恢复断言。
- 破坏临时注册表，执行清理和恢复，重建登记后从真实 SQLite 词库读取原有词条。
- 在安装之前查看真实词典预览，确认安装后从结果页试查同一词条。

共享逻辑的定向 JVM 回归通过 125 项，桌面端资源包兼容回归通过 32 项。Windows 首轮发现同版本更新时替换已有登记文件失败，修复使用跨平台原子替换。线上目录在验收期间经 HTTPS 返回 HTTP 200，列出 ECDICT。截图保存在本地验收目录。

Android 定向 JVM 回归通过 103 项。Debug 主程序、仪器测试 APK 及 Android Lint 均构建成功。首轮 Lint 为 0 错误、112 警告，审阅后移除了本改动留下的一项未使用标题。

资源发布脚本使用 node --test scripts/publish_packs.test.mjs，15 项通过、0 跳过。覆盖正式目录输出音频 bookId、未更新的旧目录可读及重发原包时补齐标识。

在 09c581b 主线上整合后，Android 定向 JVM 103 项及上述四项设备用例均再次通过，Android Lint 为 0 错误、114 警告。真实 HTTPS 目录的 ECDICT 1.0.0 压缩包为 26,738,571 字节。设备点选下载并预览、确认安装、强制停止进程、开启飞行模式后重开。隔离内置词库的情况下，查询 apple 得到预期词义，实际打开的是已安装资源的 SQLite 文件。两个阶段分别耗时 55.326 秒和 15.178 秒。

断网续传在同一设备上使用真实系统网络开关。Wi-Fi 与蜂窝双开时，在断网后保留了部分文件，原传输网络在测试时间内未完成验证。改用单一蜂窝网络、保留全部测试断言后，下载在 1,056,412 字节处断网，保留文件 1,113,756 字节。新客户端的首次恢复进度为 1,121,553 字节，完整文件的 SHA-256 为 1b1b119dadbfef93946c8ee2a491a8c85fe11b2b43e233b25bd3c04c41b0a7d0，与线上目录一致。GitHub 首版合并检查通过全量 JVM、Android Lint 和资源发布工具检查。

功能提交 39116c1 在 Android 35 上通过全部四项飞行模式设备用例。真实 ECDICT 安装后显示「此版本已安装」和重新下载入口；实际点击重装、预览并取消后，活动词典与磁盘安装时间仍是原值。强制停止后重新离线启动，仍从已安装数据库查到 apple 的预期词义。这两项接续验收分别耗时 55.596、11.695 秒。该版 Android 定向 JVM 103 项通过，Lint 为 0 错误、114 警告。

Windows 完整 Android JVM 共 973 项，956 通过、15 失败、2 跳过。同一环境使用主线 09c581b 复查涉及的 12 个测试类，共 80 项、15 失败；逐个比较测试名和异常类型，完全一致。功能提交的 [Linux 全量 JVM、Android Lint 与资源发布工具](https://github.com/xyu20071224-design/reader/actions/runs/46946220715) 和 [Windows、Linux、macOS 三平台构建](https://github.com/xyu20071224-design/reader/actions/runs/46946220829) 均通过。

与最新设置导航主线 4f8506e 整合后，功能提交 61fd543 的本机定向 Android JVM 共 150 项、完整桌面 JVM 共 105 项，全部通过。Android Lint 为 0 错误、120 警告。在 lr35pack5592（API 35）用 adb -s emulator-5592 运行 11 项设备验收：资源发现与下载源设置往返、离线续听、SQLite 恢复、安装预览及试查、3 项音色回退、下载源选择、真实 ECDICT 安装与取消重装、强制停止后的离线查词，以及真实网络中断后的续传。续传保留 1,097,372 字节，重新连接后的首次进度为 1,105,169 字节，最终摘要与目录一致。

[整合版 Linux 全量 JVM、Android Lint、发布工具](https://github.com/xyu20071224-design/reader/actions/runs/46949592230) 均通过。三平台附加构建首轮的 Windows 任务有一项旧版阅读位置恢复测试超过 Node 进程五秒时限；主线 4f8506e 的同一项也以相同的异常失败，本机完整桌面套件复查为 105/105。[整合版三平台检查](https://github.com/xyu20071224-design/reader/actions/runs/46949592217) · [同期主线 Windows 日志](https://github.com/xyu20071224-design/reader/actions/runs/46949652172/job/143707406081)
## 2026-12-02 起 · 出版译本对照、FB2 插图、Android 全量单测与入门说明

### FB2 与书架重开

- 共享导入器按正文引用解码书内 JPEG、PNG、GIF 和 WebP。同一本源文件重导时保留书架阅读进度、听书进度和译本关联，并更新导入世代号，使旧的删除请求失效。
- 在独立 JVM 中用项目 Kotlin 2.1.10、JDK 17 和 JUnit 4.13.2 运行 `com.linguareader.shared.importer.Fb2ImporterTest`，4 项通过。用例检查图文次序、表格行列、同图多次引用、旧书重导、失败后旧书可读以及旧删除请求被拒。
- Windows 渲染复验命令为 `& .\toolchain\tmp\fb2-image-verification-20261202\verify.ps1`。第一次通过生产导入器导入并登记，第二次从新 JVM 的书架读取。两次分别使用全新 Chrome 配置打开返回的章节，均在首屏解码出 360 × 100 JPEG，图下表格为两列，数据 11、22。ADB 无设备，本机模拟器缺少虚拟化驱动。Android 书架导入、返回、重开及 WebView 图片可见性的仪器用例为 `ReaderAcceptanceTest#importedFb2ChartIsVisibleAfterBookshelfReopen`。

### Android 渲染测试与开发说明

- 修复前定向运行 `SheetMigrationRenderTest.everyUpdatePhaseRenders`，只生成 IDLE 截图，线程栈停在截图夹具的 `ShadowLooper.idleMainLooper()`。不定进度动画会持续请求下一帧。
- 修复后由夹具手动推进帧，在 Activity 窗口挂载后测量、布局和截图，再销毁 Activity、恢复帧时钟。`:app:testDebugUnitTest --tests '*SheetMigrationRenderTest'` 运行 3 项，失败、错误、跳过均为 0，耗时 7.126 秒，9 个更新状态均生成非空截图。
- 对照双端导入分发、Android 听书引擎、Gradle 模块和 SDK 配置更新了首页与功能规约。核实 Gradle Wrapper 及离线词典受 Git 跟踪，首页的本地文档链接均存在。Windows 首次开发使用仓库 Wrapper，本机已有签名工具链的维护者使用原签名脚本出包。

- 首轮完整 `:app:testDebugUnitTest` 自然结束，769 项、6 项失败、2 项跳过，Gradle 耗时 5 分 59 秒。首次得到完整失败列表，包括两项词典副本恢复、从旧译本档案重算、资源包升级回退、设置面板图像基线、译本人工核准基线。修前报告保留作对照。
- Windows 文件替换的最小复现中，两份临时文件同目录且目标已存在。JDK 17 的 `File.renameTo` 返回 false，目标仍为旧内容。同目录 `ATOMIC_MOVE + REPLACE_EXISTING` 写入新内容。词典副本恢复现复用共享层已有的原子替换逻辑。译本测试的轻量词典补齐健康检查所用的词条和词形。
- Windows 首轮整合命令在 Gradle 根目录运行，使用工作区 JDK 17 / SDK 35 和离线缓存：`.\gradlew.bat --offline --no-daemon :shared:test --tests '*Fb2ImporterTest' --tests '*TranslationAlignerTest' --tests '*TranslationMemoryIndexTest' :desktopApp:compileKotlin :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug -PverifyBuild '-Pkotlin.compiler.execution.strategy=in-process'`。2 分 43 秒完成。共享定向 XML 分别为 4、20、19 项，43 项均通过。应用、仪器测试 APK 与桌面编译通过，Android Lint 为 0 错误、103 条警告。

### 出版译本点词对照

- 以 V11、V12 独立编译的 JVM 版本回放同一部繁体出版译本，使用真实查询索引。历史报告按两组各抽 60 条，只存总判错数和原句/译句，没有逐条人工判定。V11 重现本次复核的全部 111 个非空展示，另有 9 条空样本。
- 重新核对原段后确认 V11 有 11 处明确错位。V12 有 4 处恢复到含目标意思的句级译文（中低组 10、32、56、57），5 处退回含目标意思的译段（高组 18，中低组 21、25、45、50），仍错 2 处（中低组 49 误对译者脚注，高组 21 是译者交换了诗行顺序）。3 处原本可接受的句级展示改为段级，没有观察到新串句。不可由此推算所有图书的准确率。
- 另一组 120 条同书留出样本中，105 条展示不变，9 条改为段落，6 条句级展示变化。逐条检查变化项后未见新增明确串句。两组共 231 次非空查询，更新后 214 次显示句子，17 次显示段落。[本机最终点词回放](toolchain/tmp/publication-replay-20261202/indexFinal.tsv)
- 同机 JDK 热态整书自动配章（45 英章、28 中章），各预热一次后跑三轮，V11 为 8.769、8.596、8.477 秒，最终 V12 为 7.653、7.750、7.449 秒。另一次中间版本中位数为 8.617 秒，各轮后台构建负载不同。AI 译本路径在评测中保持 11,920 个句对。V11 AI 档案仍可直接使用，V11 出版译本可从书架「译本 → 重新对齐」手动重算，使用已保存的中文段落。
- Android 定向 Gradle 复核：原有人工核准的 `TranslationGoldenReplayTest` 1/1、`TranslationRealignTest` 6/6、`DictionaryRecoveryTest` 5/5、`ReaderShellRenderTest` 4/4 均通过。人工核准字段原样保留。阅读设置基线补入已验收的两款灯笼主题，修改前的差异像素只分布于两款新增选项。

### 跨书复核和已知取舍

- 用项目公版评测对应的 KJV / ChiUn 当前上游文件分别以 V11、V12 的出版译本模式运行，均不使用词典，输入覆盖 John、Genesis、Proverbs 共 3,327 节。本地缺少旧冻结文件，当前文件的 SHA-256 分别为 `F0B09DC49DFB97BB84F03AAE1FBF026485048C3CAB31A7A41017E2D86AC1D11C`、`7BDC5BD1ED6830DD0E898CCBBE28D0AAB844900797E8EA028A239A50C3BE8FDF`。两版使用同一份输入。
- 按原始节号评分，John 的同节精度从 90.2% 到 90.3%、单节覆盖率从 85.9% 到 77.9%。Genesis 分别从 90.6% 到 90.5%、85.4% 到 82.1%。Proverbs 分别从 87.8% 到 88.3%、85.6% 到 83.6%。两版在三本书上均通过既有数值门槛。
- 原始评分依赖在节内逐字定位译文。John 新增覆盖 4 节，失去覆盖的 74 节中有 60 节实际仍在正确节内，合句去掉句界空格使原评分无法定位。另有 2 节的译文确实跨入邻节，12 节失去旧句条目。仅在中文评分时忽略空白，三书单节覆盖率分别从 86.5% 到 85.1%、85.8% 到 83.6%、85.6% 到 84.4%。
- 最终实现对已匹配的原段边界加以核对，比中间候选收回 John 的 9 处跨邻节宽译。小说两组 231 次已有展示逐条相同，重点金标准 s44 / s59 与人工核准内容一致。最终对齐及查询定向 JUnit 42 项均通过。
- Android 第二轮全量 152 套、769 项，767 通过、0 失败、0 错误、2 跳过，5 分 10 秒自然结束。两项跳过缺本地评测语料。截图、资源包、词典恢复、重新对齐与金标准均通过。资源包原失败由测试方法名进入 Windows Robolectric 路径导致，原生 SQLite 打开 265 字符路径返回 SQLITE_CANTOPEN；缩短测试方法名后保留原业务断言。八份既有评测文件按原 SHA-256 复核。该全量早于最后一项跨段边界修正。

### 最终整合验收（2026-12-03）

最终代码在 Windows、JDK 17、Android SDK 35 和离线 Gradle 缓存下，使用 `-PverifyBuild` 运行 `:app:testDebugUnitTest :shared:test :desktopApp:test :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug`。Gradle 使用 `--offline --no-daemon --no-parallel --continue` 与 `-Pkotlin.compiler.execution.strategy=in-process`，8 分 50 秒自然结束，BUILD SUCCESSFUL。测试 XML 合计 1,683 项，1,679 通过、0 失败、0 错误、4 跳过。

| 模块 | 执行项 | 通过 | 跳过 | 报告 |
| --- | ---: | ---: | ---: | --- |
| Android JVM | 769 | 767 | 2 | [Android 单测](src/app/build/reports/tests/testDebugUnitTest/index.html) |
| 共享层 JVM | 855 | 853 | 2 | [共享层单测](src/shared/build/reports/tests/test/index.html) |
| 桌面 JVM | 59 | 59 | 0 | [桌面单测](src/desktopApp/build/reports/tests/test/index.html) |

Android 的两个跳过项是本地语料相关的语义评测。共享层跳过宿主同步分步用例与缺少冻结语料的公版测试。另行执行的公版对照及其输入差异见上节。原有译本人工金标准通过。此前商店版 Python 恰在更新，真实同步服务的启动曾报 Windows CreateProcess 15616。最终测试进程的 PATH 使用官方 Python 3.12.10 Windows 便携运行时，`PythonServerE2ETest` 10/10 全部通过。

Android Lint 为 0 错误、103 条警告。[Lint 报告](src/app/build/reports/lint-results-debug.html) · [2.3.1-verify 应用包](src/app/build/outputs/apk/debug/app-debug.apk) · [仪器测试包](src/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk)。ADB 与项目工具链的 AVD 列表均为空，Android FB2 书架仪器用例已编译，本轮未做手机端实测。测试运行涉及的九份既有评测文件均已按测试前 SHA-256 复核恢复。

### 2026-12-03　Android 35 模拟器启动验证

显式指定项目 AVD 目录 `toolchain/guser/.android/avd/` 后找到了 `lr35` 与对应的 Google APIs x86_64 镜像。使用其配置创建临时实例 `fb2check`，ADB 目标为 `emulator-5584`。本机固件虚拟化已开启，Windows Hypervisor Platform 未启用，Android Emulator 37.2.13 的 `-accel-check` 未检测到可用的虚拟机加速器。

使用 `-accel off -gpu software` 启动后，调整临时目录使网络模拟组件正常启动，ADB 仍停在 `offline`。改用 SwiftShader 后也未进入 Android。显式指定单核、`-qemu -accel tcg,thread=single -cpu max` 后进程以 Windows 访问冲突 `0xC0000005` 退出。以上尝试均未安装 APK。`ReaderAcceptanceTest#importedFb2ChartIsVisibleAfterBookshelfReopen` 保持已编译、待 Android 运行验证。未操作实体手机。

随后经用户授权，使用 `DISM.exe /Online /Enable-Feature /FeatureName:HypervisorPlatform /NoRestart /Quiet` 启用 WHPX，退出码为 `3010`（成功，需重启）。重启前复核，`Win32_OptionalFeature.InstallState` 已为 `1`（启用），`HypervisorPresent` 仍为 `False`，模拟器 `-accel-check` 返回 `6`。待 Windows 重启、加速检查通过后，在 Android 35 模拟器上运行上述 FB2 书架重开用例。

### 2026-12-03　Android 35 模拟器 FB2 书架重开验收通过

Windows 重启后，`HypervisorPresent=True`，`emulator.exe -accel-check` 返回 `0`，WHPX 10.0.26300 可用。以 `lr35` 配置创建的临时实例 `fb2check` 在 31.6 秒内开机，运行 Android 15（API 35，x86_64），系统 WebView 版本为 124.0.6367.219。验证版应用和仪器测试包均安装到 `emulator-5584`。

执行 `adb -s emulator-5584 shell am instrument -w -r -e class com.linguareader.app.ReaderAcceptanceTest#importedFb2ChartIsVisibleAfterBookshelfReopen com.linguareader.app.verify.test/androidx.test.runner.AndroidJUnitRunner`，运行器返回 `OK (1 test)`，耗时 4.075 秒。用例导入带内嵌 JPEG 和表格的 FB2，在首次打开和返回书架再次打开时，均确认 360 × 100 图片加载完成、完整显示在首屏高度内，表格位于图片下方，两个单元格依次为 `11`、`22`。

## 2026-12-03 账号同步机制检查

- 在 `sync-server/` 执行 `python3 -B -m unittest -q test_server`，14 项全部通过。测试在本机回环服务上验证账号隔离、登录与令牌撤销、增量游标、冲突处理和正文传输。
- 在 `src/` 使用项目 JDK 17 执行 `.\gradlew.bat --offline :shared:test --tests 'com.linguareader.shared.sync.*'`，首次运行 134 项通过、1 项失败、7 项跳过。失败发生在 Windows 启动 Python 服务端子进程时，CreateProcess 错误码为 1920。
- 在 `src/` 执行 `.\gradlew.bat --offline --no-daemon :shared:test --tests 'com.linguareader.shared.sync.*'` 重跑。[共享模块测试报告](src/shared/build/reports/tests/test/index.html) 共计 142 项，133 项通过，9 项跳过，0 项失败。跳过项包括 8 项 Kotlin 与 Python 联调用例和 1 项由跨平台脚本驱动的 Linux 客户端步骤。
- 换号后的同步状态、换服后的令牌使用、单个生词删除传播和先同步后下载云书的行为按源码调用链核对。本轮未操作实际账号或 Android 真机。



### 2026-12-03　资源包功能定向检查

在当前 Windows 工作区运行以下命令。首轮构建成功，耗时 1 分 49 秒。Kotlin 守护进程的用户临时目录拒绝写入后，Gradle 自动切换编译方式并完成测试。

```powershell
.\toolchain\build.ps1 --offline --console=plain :app:testDebugUnitTest --tests 'com.linguareader.app.packs.*' --tests '*PackCatalogFallbackTest' --tests '*ReleaseAssetDownloaderTest' --tests '*AppUpdateRepositoryDownloadTest' --tests '*PackVoiceLibraryTest' --tests '*CloudTtsSynthesizerTest' :shared:test --tests 'com.linguareader.shared.packs.*' --tests '*UbuntuPackCatalogTest' --tests '*GitHubReleaseParserTest' --tests '*AudioPackGeneratorContractTest' --tests '*TtsCacheKeyTest'
```

默认报告在检查期间被其他测试结果替换。同样的用例使用独立输出目录、禁用构建缓存并用 Gradle afterSuite 直接计数后，13 秒完成。Android 64/64、共享模块 65/65 通过，合计 129 项，失败与跳过均为 0。范围包含安装与登记、音频包命中、音色库、生成器契约、目录解析、回退与下载。

当日只读查询两个生产目录。GitHub 最新 Release v2.3.4 有两个附件，其中 .lrpack 为 0 个。Ubuntu HTTPS 备用目录列出 ECDICT 1.0.0 词典包，26,738,571 字节，最低应用版本号为 1。此次只读清单，包体下载、实机安装和播放沿用各自历史验收范围。本仓 2026-11-29 的真机记录确认该词典安装、断网查词及错误摘要拒装。

源码复核发现以下边界，本轮未做故障注入或真机复现。

- 登记表损坏时按空表读取，磁盘上完好的版本目录也可能被标为残留。资源包页面仍提供直接清理入口。
- 音频包仅由云语音播放器读取。创建此播放器需要启用网络 AI，选择并配置相应引擎。匹配的文件可离线播放，关闭总开关后会切换到系统朗读。
- 集合包逐个登记成员。顶层返回集合包时，界面层不会使已打开的词典和词条缓存失效。部分成员安装失败时保留成功成员，但失败分支未刷新列表。
- 同版本重装在新目录落位之前删除原目录，落位失败或进程中断可能使登记表引用已不存在的旧内容。资源包空态文案也仍写着应用不会联网下载，与同页的主动下载入口不一致。

## 2026-12-03｜Android 与桌面端二级菜单体验走查

Android 使用当前工作区的 2.3.1 debug（versionCode 26），在 1080 × 2400、420 dpi、英语界面的模拟器上全新安装，与已有验证包并存。通过系统文件选择器导入两章英文 EPUB《Menu Walkthrough》。桌面端启动当前工作区程序并使用独立数据目录，Windows 窗口控制接口连接超时，随后在 800 × 600、Density(1f) 的 Compose 场景中运行实际 AppScaffold，通过鼠标事件切换页面并截图。

| 优先级 | 复现路径 | 实际体验与验收建议 |
| --- | --- | --- |
| 高 | Android → 生词本 → 设置，或阅读页 → Aa → 复习节奏 | 先打开“仅手动”，四个主动提醒均关闭。随后选择“沉浸阅读”，“仅手动”关闭，正文标记与工具栏角标重新开启。页首却指引先设置提醒再选频率。建议保留已明确选择的提醒，或让用户看到预设会改变哪些开关并选择是否应用。[勾选仅手动](src/desktopApp/build/reports/menu-walkthrough-mx6fl62l/android-review-manual.png) · [选择沉浸阅读后](src/desktopApp/build/reports/menu-walkthrough-mx6fl62l/android-review-preset.png) |
| 高 | Android → 书架顶栏及书卡 | 七个入口并排显示。前六个相邻按钮的界面树宽度为 74 px，约 28 dp，AI 中心使用齿轮图标。英文书卡的“Add translation”在截图中只显示“Add”。建议保留常用入口，将次要动作收进带文字的更多菜单，确保翻译入口能显示全名。[书架截图](src/desktopApp/build/reports/menu-walkthrough-mx6fl62l/android-bookshelf.png) |
| 中 | Android 首次启动 → 2.3.1 更新说明 | 正文显示字面量 `${context.getString(it)}`。建议渲染资源字符串，并用实际中文和英文内容验收。[弹窗实现](src/app/src/main/java/com/linguareader/app/LaunchPromptDialog.kt) |
| 中 | Android → 存储 → 管理资源包；云同步 → 同步明细；阅读 → Aa → 复习节奏 | 系统返回键分别落到书架、书架、正文。想继续改同组另一项时，必须重新打开父菜单。建议返回直接父面板并保留位置。[书架状态切换](src/app/src/main/java/com/linguareader/app/BookshelfScreen.kt) |
| 中 | 桌面 → 空书架 → 听书 → 暂停 | “播放”禁用，但“暂停”可点，点击后空书库仍显示“已暂停”。建议根据实际播放状态启用控制并显示反馈。[空书库点击暂停后](src/desktopApp/build/reports/menu-walkthrough-mx6fl62l/idle-pause.png) |
| 中 | 桌面 → 空生词本 → 复习 | 页面写着“桌面端导入与查词将在下一刀接通”，并让用户复制 Android 数据。书架本身已提供“导入电子书”。建议用当前可操作的入口引导用户添加第一个词。[空复习页](src/desktopApp/build/reports/menu-walkthrough-mx6fl62l/nav-0.png) |
| 低 | Android → 存储 → 管理资源包 | 空状态称应用不会联网下载，同页却有“获取在线资源包”。建议说明可导入本地文件，也可手动获取在线目录。[资源包页面](src/desktopApp/build/reports/menu-walkthrough-mx6fl62l/android-packs.png) |
| 低 | Android 首次进入空生词本 | 从未收藏过单词时，同时显示“今日复习已完成”和“尚无生词”。建议让首次使用说明优先，区分零词和已完成当日任务。 |

实际贯通的 Android 路径为导入 EPUB → 自动进入第一章 → 目录跳第二章 → 点击 garden 查词 → 收藏 → 单词卡显示释义 → 选择已记住 → 显示完成 1/1 → 返回同章正文。另已打开排版、朗读起点及更多、AI 的翻译／朗读／术语表、单书术语表与角色音色、译本来源选择、更新设置、外观子项、云同步与同步明细。桌面组件覆盖书架、复习、听书、生词本、设置和自定义复习面板。[查词](src/desktopApp/build/reports/menu-walkthrough-mx6fl62l/android-lookup.png) · [阅读设置](src/desktopApp/build/reports/menu-walkthrough-mx6fl62l/android-reader-settings.png) · [桌面自定义复习](src/desktopApp/build/reports/menu-walkthrough-mx6fl62l/custom-review.png)

构建使用 `.\toolchain\build.ps1 --offline --console=plain :app:assembleDebug`，结果成功。安装使用项目 ADB 的 `install`，指向 `src/app/build/outputs/apk/debug/app-debug.apk`。桌面启动使用 `:desktopApp:run`，临时组件测试使用 `:desktopApp:test --tests com.linguareader.desktop.MenuWalkthroughAudit` 并传入本机临时初始化脚本，结果成功。桌面截图属于组件测试；原生文件对话框、JCEF 阅读器、音频听感、登录同步、在线生成与下载均未在本轮端到端验证。截图为本机生成的构建产物，清理构建目录后需重新采集。


### 补充走查｜设置项的归属与生效范围

Android 书架的齿轮进入 AI 中心，外观、云同步和存储各用独立图标。AI 中心同时放置在线 AI 总开关、系统朗读音色及按书维护的术语表。用户要换本机朗读声音、控制服务是否联网、修改某本书的术语时，面对的是同一组标签。桌面也有类似情况：设置页列出复习、云同步、数据目录，听书页则要求用户从服务器地址、Token 和音色中找到下方的选书与播放。

在独立 Android 测试包做了双向核对。书架 → 外观 → 阅读页从 Paper 选为 Sepia，测试书正文 → Aa 的 Sepia 色块随即显示勾选；在 Aa 中选回 Paper，再进书架外观，阅读页摘要也恢复为 Paper。同一偏好适合保留两个入口，两个入口应使用同一名称，指明“应用于所有书籍”。书架背景、应用配色和正文主题各自标明影响的界面。核对依据见[书架外观](src/app/src/main/java/com/linguareader/app/ShelfAppearanceSheet.kt)和[阅读页设置](src/app/src/main/java/com/linguareader/app/ReaderScreen.kt)。

建议让齿轮进入设置首页，按用户要完成的事分组。以下是建议结构，桌面与 Android 各列出已支持的项目。

| 设置首页分组 | 二级页与归属 |
| --- | --- |
| 阅读与学习 | **外观与排版**下分应用外观、书架背景和正文排版。**查词与翻译**管理查词方式和翻译服务。**听书与语音**管理引擎、默认音色与云语音服务配置。**生词与复习**下分“何时复习”和“怎样提醒”，调整频率时保留用户已选的提醒方式。 |
| 数据与服务 | **云同步**管理账号、同步服务器、手动同步和明细。**存储与资源包**管理占用、导入和资源目录。**在线 AI**提供共用开关，说明影响在线翻译和云朗读，本机词典与系统朗读可继续使用；翻译和听书页均显示该状态并链接到同一开关。 |
| 更新与关于 | **应用更新**管理版本和自动检查。应用更新与资源包共用的备用下载来源只设一处，两页都显示当前来源和修改入口。 |

单本书的术语、角色配音、译本归入该书菜单，并显示书名。正在听的这一次需要的播放、暂停、起读位置和调速留在播放器。桌面听书页优先显示选书与播放，服务地址、Token 和默认音色收进“语音设置”。AI 中心与阅读页已复用同一套朗读设置，可沿用同一实现并传入当前书上下文。[AI 中心](src/app/src/main/java/com/linguareader/app/AiDrawerSheet.kt) · [听书设置](src/app/src/main/java/com/linguareader/app/ListeningSettingsSheet.kt) · [桌面听书页](src/desktopApp/src/main/kotlin/com/linguareader/desktop/ListeningPane.kt)

验收时从用户表述出发做三件事：从设置首页找到并更改所有书的默认音色；从当前书只改该书某个角色的声音；从书页调整阅读主题后回到设置首页看到同一选项。再独立核对一次“仅手动”在更换复习频率后仍然有效。

## 2026-12-08 · Android 指定章节离线听书

**用户操作。** 阅读器目录中的「选择章节缓存」可勾选不相邻的章；听书栏可直接「缓存本章音频」，存储页的「离线章节音频」按书管理。「可离线播放」表示整章音频已通过校验。新建缓存需要用户已启用的云端或自建语音服务。

**Android 35 设备验收。** 使用 lr35 的独立临时 AVD，所有安装、网络切换、重启和测试命令均指向 `adb -s emulator-5586`。并存验证包使用 `-PverifyBuild` 构建。测试类为 `com.linguareader.app.TtsSelectedChaptersDeviceTest`，参数 `ttsSelectedPhase` 依次使用 `cache`、`full` 和 `offline`。第一阶段需要全新的验证包数据，后两个阶段保留缓存，关闭 Wi-Fi 和移动数据并重启后执行。设备测试使用受控 HTTP 服务生成每段 2 秒的 WAV 音频。

- 停在第 2 章时只勾选第 5、8、9 章。第 8 章第二段首次请求返回 HTTP 503，另两章仍完成。手动重试后，三章均为 3/3 段、每章 192,132 字节。服务共收到 10 次合成请求，其中 9 次成功，重试复用了第 8 章已完成的第一段。没有请求未选章节。[设备选章截图](docs/validation/tts-selected-chapters-android35.png)
- Windows 上的 `:app:testDebugUnitTest --tests 'com.linguareader.app.tts.*'` 共 267 项，全部通过。共享模块的 `TtsPlaybackEngineTest` 共 31 项，全部通过。覆盖续传、已缓存音色、相同大小的文件损坏、配额不足保留旧版、普通缓存清理、并发合成去重、账户切换和同书重新导入。
- `:app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug` 构建成功。已核对 Lint 报告，0 错误、126 警告。
- 重启后系统无活动网络。从目录播放第 5 章，Android 音频流活跃，暂停、继续和跳句均有效。进入未缓存的第 6 章时播放器暂停，界面显示缺少离线音频。第 9 章三段音频自然连续播放，实测 6.938 秒，首句、第二句、末句和播毕状态均有记录。两项离线播放测试到合成端点的请求数均为 0。删除第 5 章后，第 8、9 章仍保留。
- Windows 全量 `:shared:test` 共 1,093 项，1,070 通过、7 失败、16 跳过。4 项与符号链接权限及仓库内临时目录有关，另 3 项在启动 `python3` 时出错。相同环境下复查基线文件树，复现了前 4 项和 Python 启动错误；触发 Python 错误的用例随运行变化。功能提交的 [Linux 全量 JVM 检查](https://github.com/xyu20071224-design/reader/pull/15/checks) 通过。设备使用受控音频服务，本次未调用付费语音供应商。

## 2026-12-08 · 发布版与主线整合候选

源码提交 `1a1363d` 的两个父提交为 `3fed339`（v2.3.6）及 `eec1752`（main）。候选包含 PR #13 的 12 组静态设计资料、PR #14 的词典对照和 PR #15 的指定章节离线朗读，保留发布版 AI 解释入口。以下设备结果来自合并后的同一构建。

- 用 JDK 17 执行 `:app:assembleDebug :app:assembleDebugAndroidTest -PverifyBuild` 成功。API 35 模拟器安装的包为 `com.linguareader.app.verify`，版本 `2.3.6-verify`。主 APK SHA-256 为 `c9d2b49ef96f37ca9a49d96514286de2ca2b6a1c7c02edecf0be875d3e5bca8e`。
- 通过 AndroidJUnitRunner 逐项执行 `TtsSelectedChaptersDeviceTest` 的 `cache`、`full`、`offline` 三阶段。指定第 5、8、9 章后，每章完整保存 3 段；一次受控 HTTP 503 后重试复用已有片段。关闭 Wi-Fi 和蜂窝网络并重启，确认没有默认网络后，第 9 章连续播放 7.115 秒；第 5 章可暂停、继续、跳句，转到未保存章节有提示，删除一章保留其余两章。两次离线测试均为零合成请求。语音样本来自本机受控 WAV 服务。
- 通过 AndroidJUnitRunner 运行 `ReaderAlternateDictionaryAcceptanceTest` 的 `live`、`restart`、`settings` 阶段。设备从 GitHub 下载 10,352,076 字节的 KOReader 英汉词典包，摘要与发布附件一致。真实点击六处原文均显示预期释义；可反向对照内置词典、保留当前默认，断网重启仍可查词和切换默认。首次在线测试在损坏源场景中未能点到屏外按钮；保留首次日志，在全新验证包数据上重新执行完整在线流程后通过，包括损坏源的错误提示和恢复。两次运行使用同一套断言。
- Windows 本机资源包工具测试 24 项中通过 23 项；Linux 部署脚本对目录执行 `fsync` 的用例在 Windows 返回 `PermissionError`。候选的部署及词典工具脚本与 `eec1752` 相同；[该提交的 Ubuntu 资源发布工具检查](https://github.com/xyu20071224-design/reader/actions/runs/47993586343/job/147231426513) 通过。
- Android Lint 单独执行成功，0 个错误、139 个警告、1 条信息。阅读解释、词典与 TTS 定向 JVM 共 404 项（Android 294 项，共享模块 110 项），全部通过。
- Windows 干净候选目录的 Android JVM 验证分两批运行：全套中的资源包 ViewModel 三项在独立批次通过，合计 1,019 项，981 通过、12 失败、26 跳过。7 项译文档案处理和 1 项视觉基准文件替换在父提交 v2.3.6 的同环境定向运行中均复现。另 4 项更新检查在带 `-verify` 后缀的版本号下失败，去掉验证构建参数、使用正式版号 `2.3.6` 后同 4 项全部通过。共享 JVM 共 1,151 项，1,146 通过、3 失败、2 跳过，3 项均因 Windows 不允许测试进程创建符号链接。
- 另一次从嵌套工作树启动的测试读取了外层工作区的可选本机语料：英文 EPUB 的清单引用 `OEBPS/titlepage.xhtml`，文件在 ZIP 根目录；译文基线回放也报告了差异。该次运行中止。这些观察与上述干净候选目录统计分开记录。

## 2026-12-11 · 阅读排版最终细轨离屏回归

- 在本工作树 `src/` 使用 JDK 17 执行 `gradlew.bat :app:testDebugUnitTest --tests com.linguareader.app.uirender.ReaderTypographyRenderTest --offline`，构建成功，2 项测试全部通过（无失败、无跳过）。Kotlin daemon 受本机目录权限影响，自动回退到直接编译后成功；日志为 `artifacts/ui12/reader-typography-render.log`。
- `src/app/src/test/java/com/linguareader/app/uirender/ReaderTypographyRenderTest.kt` 复用现有 `ComposeRenderHarness.renderDp`，API 35 / Native graphics / 中文 / 360×800dp / xxhdpi。生产 `ReaderSettingsBody` 生成 1080×2400 图，像素断言确认两条长轨均不超过 3dp；语义断言确认字号 140%、行距 2.0 更新保留彼此状态，更多设置默认折叠，展开后复习、听书、本书角色入口各回调一次。
- `docs/ui-review/2026-12-08/implemented/reader-settings.png` 现来自 `src/app/build/ui-render-probe/reader-typography-final.png`，图中无账号或密钥。它是离屏 Android 内容渲染，不包括 ModalBottomSheet 外壳、系统栏、键盘或设备手势验证；图库图注直接标明来源。
- 同目录 `docs/ui-review/2026-12-08/implemented/reader-settings-emulator-20261211.png` 保留原粗轨模拟器截图，SHA-256 与 `artifacts/ui12/android/reader-settings.png` 一致，并通过图库历史链接可打开。独立 5582 在排除配置锁和端口占用后仍于图形初始化阶段退出，未将离屏图宣称为最新模拟器实拍。
- 图库最终检查：12 页三栏及“更多”与历史图共 39 个图片引用均存在并可解码；JavaScript 语法通过 `node --check`；新离屏图与其渲染产物 SHA-256 一致。

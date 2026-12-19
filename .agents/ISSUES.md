# LinguaReader 待解决问题

按[项目规则 LR-8.2](../AGENTS.md#L139)维护。登记不构成修复授权。先按模块、现象和历史编号查重，新编号沿用 `LR-I-0001` 格式，解决后保留编号和证据。

| 编号 | 优先级 | 模块 | 现象和依据 | 状态 | 下一次核对 |
| --- | --- | --- | --- | --- | --- |
| LR-I-0001 | P2 | 部署验证 | [合并前复验](../VALIDATION.md#L10)的 21 项部署激活检查中，6 项依赖 Linux 路径、1 项受 Windows 符号链接权限影响。未确认当前版本仍有故障 | 待确认 | 下次涉及部署时在匹配环境复测，区分环境限制与产品缺陷 |
| LR-I-0002 | P3 | Android 选段解释 | [书架解释设置](../src/app/src/main/java/com/linguareader/app/reader/ReaderExplanationSetupDialog.kt)选定文体后无法切回旧全局默认 | 已解决 | 2026-12-19 随本条提交修复。[界面回归](../src/app/src/test/java/com/linguareader/app/reader/ReaderExplanationSheetTest.kt)验证切换和重开，[存储回归](../src/shared/src/test/java/com/linguareader/shared/ai/ReadingExplanationLibraryTest.kt)验证旧数据与按书隔离。未做真机验证 |

## 记录边界

- P0 严重风险，P1 核心故障，P2 一般缺陷，P3 体验问题。状态可用待确认、已确认、处理中、待验证、已解决、暂缓处理。
- [旧问题库](../bug收集/README.md)按原编号查阅，不把旧分支状态直接带入主线。未测场景和跳过的测试不自动视为产品缺陷。
- 复现或关闭时补充对应提交、平台、结果和证据位置。仅保留脱敏后的最小信息。

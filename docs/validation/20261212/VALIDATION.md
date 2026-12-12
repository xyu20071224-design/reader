# 2026-12-12 跨平台集成验证

## 合入范围与证据

- Android 2.3.8（33）和桌面选段解释来自 [发布标签](https://github.com/xyu20071224-design/reader/blob/c2520c029a34dbb92975e6a6850a37ee51954bb8/VALIDATION.md)。版本号沿用发布线，本次没有新建发行版。
- [词典排序记录](https://github.com/xyu20071224-design/reader/blob/b71140987447c2aee117d2ec9c7511ae1247c0b7/VALIDATION.md) 覆盖名词 evening、动词 even 和 made。F19 使用冻结样本的 lemma，设备验收仍精确匹配词头和“傍晚”。
- [角色识别与缓存](https://github.com/xyu20071224-design/reader/blob/a8be59070e49136edd931801b9ee1aa00fb95790/VALIDATION.md) 包含跨段引语和小数身高修复。已比对 Kotlin、Python、内置样例的管线版本均为 4，内置样例两章六段。
- [桌面二期记录](https://github.com/xyu20071224-design/reader/blob/66472dc7a73c7917e94aaa7f3428c466f16d141d/VALIDATION.md) 覆盖导入原件、PDF、听书和译本。历史的设备、桌面结果仅对应各自的来源提交。

## 集成回归

- 首阶段 [CI](https://github.com/xyu20071224-design/reader/actions/runs/48934676646) 与 [三平台构建](https://github.com/xyu20071224-design/reader/actions/runs/48934676633) 对应 3f91f5f。JVM 首次运行下载 Robolectric 依赖遭遇 HTTP 429，已单独重试。Lint、资源发布工具及三个平台的桌面单测均通过。
- 桌面存储用例在 Windows 与 macOS 均曾报告预期 3、实际 1。现使用带路径别名的测试目录与实际账号存储实现，保留原有 3 项、16 字节断言，并校验候选路径集合。生产目录保护不变。
- 桌面合并保留 PDF 分流、解释选区和账号级清理，新增删除取消、解释材料代际与其他书保留的回归。检查旧版音频仍显示占用、不能触发自动合成或抢占播放，显式重建后可播放。
- 集成分支的最终结果按对应提交的检查记录判断。书架冒烟不证明 JCEF 阅读成功。Windows 本地终端启动受阻，本机真机、模拟器、同步服务、听感与独立人工译本质量仍未核验。

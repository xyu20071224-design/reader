# 2026-12-12 跨平台集成验证

## 合入范围与证据

- Android 2.3.8（33）和桌面选段解释来自 [发布标签](https://github.com/xyu20071224-design/reader/blob/c2520c029a34dbb92975e6a6850a37ee51954bb8/VALIDATION.md)。版本号沿用发布线，本次没有新建发行版。
- [词典排序记录](https://github.com/xyu20071224-design/reader/blob/b71140987447c2aee117d2ec9c7511ae1247c0b7/VALIDATION.md) 覆盖名词 evening、动词 even 和 made。F19 使用冻结样本的 lemma，设备验收仍精确匹配词头和“傍晚”。
- [角色识别与缓存](https://github.com/xyu20071224-design/reader/blob/eb38eb4f912bb13eec9d92fb7d037f5e3274c305/VALIDATION.md) 包含跨段引语和小数身高修复。已比对 Kotlin、Python、内置样例的管线版本均为 4，内置样例两章六段。
- [桌面二期记录](https://github.com/xyu20071224-design/reader/blob/66472dc7a73c7917e94aaa7f3428c466f16d141d/VALIDATION.md) 覆盖导入原件、PDF、听书和译本。历史的设备、桌面结果仅对应各自的来源提交。

## 集成回归

- 首阶段 [CI](https://github.com/xyu20071224-design/reader/actions/runs/48934676646) 与 [三平台构建](https://github.com/xyu20071224-design/reader/actions/runs/48934676633) 对应 3f91f5f。JVM 首次运行下载 Robolectric 依赖遭遇 HTTP 429，已单独重试。Lint、资源发布工具及三个平台的桌面单测均通过。
- 桌面存储用例在 Windows 与 macOS 均曾报告预期 3、实际 1。现使用带路径别名的测试目录与实际账号存储实现，保留原有 3 项、16 字节断言，并校验候选路径集合。生产目录保护不变。
- 桌面合并保留 PDF 分流、解释选区和账号级清理，新增删除取消、解释材料代际与其他书保留的回归。检查旧版音频仍显示占用、不能触发自动合成或抢占播放，显式重建后可播放。
- 集成分支的最终结果按对应提交的检查记录判断。书架冒烟不证明 JCEF 阅读成功。Windows 本地终端启动受阻，本机真机、模拟器、同步服务、听感与独立人工译本质量仍未核验。

## 候选复验

- [0438a93 的三平台运行](https://github.com/xyu20071224-design/reader/actions/runs/48935506762) 已覆盖桌面存储预览和清理。首次端到端验收的 Windows 启动器等待超时，Android 端缺少工具路径，均未计为产品验收成功。
- [571412c 的 Windows 实际阅读器](https://github.com/xyu20071224-design/reader/actions/runs/48936481976/job/150510940557) 以相同 SHA-256 的 ASCII 路径夹具、隔离数据目录和预装内核运行，六项通过，JS 往返 1 次。该次模拟器没有定位到 AVD，设备验收未执行。
- Android 设置页经渲染复核，外观预览、九种主题和换行字体按钮对应发布线新版布局。沿用像素阈值。登录页使用统一地址框，空密码按钮不可用，改测四种目标切换与六次非空提交，验证更换目标与提交即清除密码和授权。
- [19a1f45 的真实词典与阅读器](https://github.com/xyu20071224-design/reader/actions/runs/48937247735/job/150513442757) 核对固定 EPUB 六项、KOReader 原包五组查询。名词 evening 三组、动词 even 和 made → make 均通过。内置词典另测 studied、making、running、went，保留表层词和既有复习状态。
- [19a1f45 的 Android 和共享层单测](https://github.com/xyu20071224-design/reader/actions/runs/48937247727/job/150513442427) 来自 XML。Android 共 1028，失败 0，错误 0，跳过 27。共享层共 1168，失败 0，错误 0，跳过 8。跳过项包括专项语料审计、外部夹具与独立同步服务。跳过项不计入通过。
- [19a1f45 的三平台桌面测试与打包](https://github.com/xyu20071224-design/reader/actions/runs/48937247687) 均通过。桌面测试各 153 项，失败和错误均为 0。Windows 跳过 1 项，Linux 与 macOS 各跳过 2 项，均含需独立服务的原书续传，后两者另跳过 Windows 系统音色。
- 后续检查从本目录所在提交的 GitHub Actions 读取。CI 和 Platform Build 输出各模块 XML 的测试数、失败数、错误数及跳过项。Reader acceptance 只在集成分支或手动运行，不随普通主线推送自动启动。验证使用托管环境的临时签名和隔离数据，不交付 APK，不代表真机听感或独立人工译本质量。

## 扩展验收范围

- 桌面新增旋转 PDF 页面点击、真实内置词典、收藏复习、重开定位及 CSV 导出。存储用例补充扫描后引入目录链接的保护，Windows 使用目录联接。
- Android 验收在一次性 API 35 模拟器上使用独立的 verify 包。临时同步服务仅监听回环地址，使用随机生成的临时凭据和两个隔离账号。先核对分块中断续传、原书哈希及 Android 恢复进度，再以另一账号核对阅读进度、生词和术语备注的双向变更。
- 触屏词典比较、选章缓存、断网重启、真实媒体播放、解释选区及材料重试分别判定。只认实际执行的仪器状态，缺失、失败或跳过不可当作通过。

## 3010b47 分项结果

- [JVM 与 Lint](https://github.com/xyu20071224-design/reader/actions/runs/48938282279) 通过。Android 1028 项、跳过 27，shared 1168 项、跳过 8。与 19a1f45 一致。
- [桌面三平台](https://github.com/xyu20071224-design/reader/actions/runs/48938282386) 各 155 项，错误及失败均 0，Windows 跳过 1，其余各跳过 2。新增旋转 PDF 及重定向目录用例均执行。另有 [Windows 实际阅读器与真实词典](https://github.com/xyu20071224-design/reader/actions/runs/48938282332/job/150516878863) 通过。
- [Android 35 模拟器](https://github.com/xyu20071224-design/reader/actions/runs/48938282332/job/150516878592) 成功恢复 2099485 字节 EPUB，双向同步通过。选章缓存故障重试、断网重启后第九章三句完整播放（7117 ms、零合成请求）、暂停/跳句/播完/按章删除、三项实际选区和材料保存失败重试通过。
- 同轮六组词典触屏比较均得到预期的词头与中文义项。切换默认词典后的反向比较失败，2400 像素高屏幕上操作按钮顶部始终位于 3935 像素。随后两项检查继承了未恢复的默认词典状态。复验采用标准设备动画，滑动前确认实际词头可见，异常时也恢复初始默认词典，保留真实点击及屏幕可见断言。最终通过与否以新提交对应的 Reader acceptance 为准。

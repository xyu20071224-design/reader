# KOReader Dicts 英汉资源包

包身份为 `koreader-en-zh@1.0.0`。这是来源于 koreader-dicts 2026-09-11 发布版的另一部词典；不能将它标成 ECDICT 的升级，也不覆盖内置词典。分发与现有其他资源包共用 `deploy/packs/README.md` 的目录及激活流程。

## 可重复构建

使用 Node 24+（内置 `node:sqlite`）和可读取 ZIP 的系统 `tar`。从 [koreader-dicts v1.3.0](https://github.com/DanielGregorini/koreader-dicts/releases/download/v1.3.0/en-zh.zip) 下载英汉词典。该文件为 15,171,052 字节，包内日期为 2026-09-11。转换器离线运行，先核对 SHA-256 `910d8fc3bf054f7a36f5db134f0624619711e5b414ebf7de45a3c0e04e98232c`。

```powershell
node scripts/build_koreader_dictionary.mjs --source C:\verified\en-zh.zip --out C:\output\koreader-en-zh-1.0.0.lrpack
node --test scripts/build_koreader_dictionary.test.mjs
```

输出同名 `.sqlite`、`.lrpack` 与 `.lrpack.receipt.json`；拒绝覆盖既有输出。收据包含输入/输出摘要、字节数、计数及运行时版本。在相同 Node、SQLite、zlib 版本下，重新构建的 SQLite 与包应逐字节相同。SQLite 表结构与 `src/scripts/build_dictionary.py` 兼容，包含 `entries(word,phonetic,translation,definition)` 与 `forms(form,lemma)`。

仅纳入带汉字中文释义的词条，保留对应 `.syn` 词形；英文独释词条不进入本英汉包。HTML 实体解码，OMW 的 `+` 分词标记移除，词性和源释义顺序保留，英语定义另存。大小写不敏感的词条合并，避免 `Even` / `even` 的来源释义丢失；源 `.syn` 的 `evening → even` 仍然保留，不能据此宣称消除了上游词形歧义。转换没有按评估样本添加词条或改释义。

## 署名和许可

包内 `NOTICE.txt` 解释来源、修改、发布日、输入摘要与构建方式；`upstream/ATTRIBUTION.txt`、`upstream/LICENSE.txt`、`upstream/README.txt`、`upstream/en-zh.ifo` 是源包原文。完整 CC-BY-SA-4.0 与 WordNet-3.0 条款分别在 `licenses/CC-BY-SA-4.0.txt` 和 `licenses/WordNet-3.0.txt`。

来源包括 Chinese Open Wordnet（通过 Open Multilingual Wordnet 1.4）、Princeton WordNet 3.0、English Wiktionary contributors（通过 kaikki.org / wiktextract）及 DanielGregorini / koreader-dicts。适配数据以 CC-BY-SA-4.0 分发，各来源的 WordNet 条款继续适用。应用应让用户能打开包内的署名与许可文本；清单 `dictionary.source`、`dictionary.license` 为已有显示字段，`dictionary.licenseFile` 与顶层 `licenseFiles` 记录可访问的文档路径。

仓库许可资源来源：`scripts/dictionary-licenses/CC-BY-SA-4.0.txt` 下载自 `https://creativecommons.org/licenses/by-sa/4.0/legalcode.txt`；`scripts/dictionary-licenses/WordNet-3.0.txt` 下载自 `https://wordnetcode.princeton.edu/3.0/LICENSE`。制包期间不重新抓取许可，避免线上正文变动影响重建。

## 发布

### GitHub 下载源

本次分发使用项目已有的 [v2.3.5 Release](https://github.com/xyu20071224-design/reader/releases/tag/v2.3.5)。附件名为 `koreader-en-zh-1.0.0.lrpack`，大小为 10,352,076 字节，SHA-256 为 `4b0af5a6449ed0eff5e4994016eb6470e0072eeacd96ead3834e7415d38674ea`。上传后，应独立从公开地址下载并核对摘要，再用 Android 应用的 GitHub 下载源验证发现、预览和安装。GitHub 按附件名列出下载，应用通过包内清单识别词典。

用户可以在资源包页面获取词典，也可以把下载好的资源包从本地导入。在带有释义对照功能的应用版本中，安装后可以查看另一部词典的释义，或在资源包页手动选择默认词典。

应用的 GitHub 目录读取最新稳定 Release。后续发布稳定版时，把同一份已校验的词典附到新 Release，并在应用中刷新目录确认可发现。原版本的附件地址仍可用于直接下载和本地导入。

### Ubuntu 目录部署

现有 Ubuntu 目录端点为 `https://62.234.28.97:25447/packs/index.json`，公共根目录为 `/srv/linguareader-packs/public`。以下命令供需要同时维护该目录时使用。

```powershell
$env:JAVA_HOME='C:\actual\jdk17'
node scripts/publish_packs.mjs publish --root C:\output\packs-site --base-url https://62.234.28.97:25447 --pack C:\output\koreader-en-zh-1.0.0.lrpack
node deploy/packs/package.mjs --site C:\output\packs-site --base-url https://62.234.28.97:25447 --out C:\output\koreader-packs-server.tar.gz
```

远端由操作者使用现有 `scripts/deploy_packs.ps1` 或 `deploy/packs/activate.py` 激活；合并服务器已有目录，不覆盖其他包。只有真实外网下载、应用预览/安装/切换/离线查询通过后才可标记上线。不要把源 ZIP、SQLite、资源包或服务器交接归档提交 Git。

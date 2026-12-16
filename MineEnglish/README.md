# 矿山工程英语

面向矿山、冶金与总图工程师的离线安卓英语学习应用。当前内置 14,310 条词卡，包含 V3 的 5,000 个单词和 500 个专业搭配。

## 手动导入 Excel

在右上角菜单选择「导入词库」，打开 V3 格式的 .xlsx 文件。工作表按表头识别，可调整列顺序。每张数据表需要「单词」或「英文搭配」列，以及「中文释义」「词条 ID」两列。可以同时导入两种表。单词的等级 L1 至 L4 显示在学习专题前。导入会按 ID 匹配，再按英文匹配，更新释义、分类和已填写的音标及搭配。未出现的旧词和学习记录继续保留。请保留原始词条 ID，以便后续修订。

## 安装与使用

- 将 `矿山工程英语.apk` 传到 Android 8.0 或更新的手机，从文件管理器点开安装。应用名为 **矿山工程英语**。
- 学习页根据 FSRS-6 遗忘曲线估算每张词卡的记忆概率。预计降至 90% 的本地日期会进入今日复习，复习时优先考虑预计较容易遗忘的词。每日新词默认 20 条。点「忘记」的词在 10 分钟后优先重练。
- 在场景页选择一组词，进行英译中、中译英或英文拼写。学习时选择「忘记」或练习答错都会记入词库页的错词本。
- 右上角的菜单可更改每日新词数、选择英美发音、导入和导出词库，以及备份和恢复学习进度。发音依赖系统已安装的对应离线英语语音包。更换设备前，可先导出学习备份。

## 在线更新

首次手动覆盖安装 0.1.2 或较新版本，再进入右上角的「应用更新」，允许系统更新通知，并为本应用授权安装更新。应用打开时会检查，联网后台任务约每小时运行一次，实际时间由系统调度。新版本会在应用内标为「有更新」。已授权通知时也会发送系统通知。自动安装由 Android 执行。系统如需本人确认，可点通知或应用内「确认安装」。

应用仅从 `https://139.224.119.64/mine-english/` 获取更新。客户端根据当前 APK 的签名证书验证发布清单，并检查安装包的 SHA-256、版本号和签名。更新请求不上传词库或学习记录。「应用更新 → 历史更新」按版本显示发布日期和改动。离线时仍可查看内置记录和最近已验证的更新记录。

## 完整词库

词库分为矿山冶金与总图、海外出差与旅游、日常高频英语、商务及工程会议、工程文件与技术写作、健身摄影与个人兴趣六类。

Excel 总表可筛选并校订词条。APK 可直接导入同批词条的 JSON 和 CSV。修改词条内容时保留原有 ID，学习记录会继续关联同一词条。词库导入按 ID 新增或更新。完整备份另含学习历史、收藏、错词和设置。恢复会替换应用内的当前数据。

### 编制规则

1. 每条指定主要使用场景和释义。词条可为单词、固定搭配、专业术语或完整短句。词库附有来源与许可证。英文和中文例句有可用的场景示例或平行语料时填入。
2. 音标保留原词库读音，增补条目采用词典标注音标及宽式美式音标。难度为 1 至 3 的初始编辑标记，优先级 1 最先进入新词队列。FSRS 根据每次评分单独维护每张卡的记忆状态。
3. `lexicon/core.tsv`、`lexicon/expanded.jsonl` 和 `lexicon/received-supplement.jsonl` 显式保存固定 ID。新增词条用未分配的 ID。导入最少需要 `id`、`word`、`meaning` 三列。JSON 使用词条数组，CSV 使用 UTF-8 和标准逗号分隔。多个常用搭配在 JSON 中用数组，在 CSV 中用全角竖线分隔。
4. 专业用语参考公开术语资料核对。项目文件中的术语最终以合同、业主词汇表和当地规范为准。 [OSMRE 术语表](https://www.osmre.gov/resources/glossary) · [昆士兰州矿山道路设计与施工标准](https://www.resources.qld.gov.au/__data/assets/pdf_file/0008/1453175/recognised-standard-19-mine-roads.pdf) · [全球尾矿管理行业标准](https://unece.org/sites/default/files/2025-07/global-industry-standard_EN.pdf)

## 构建

原生 Android Views、Java、SQLite 和系统 TTS。来自官方 SDK 的工具用于编译、对齐和签名。记忆排程使用 FSRS-6 公开缺省权重，目标留存率为 90%。 [Android 命令行构建说明](https://developer.android.com/build/building-cmdline) · [FSRS 算法说明](https://github.com/open-spaced-repetition/fsrs4anki/wiki/The-Algorithm/bccece8e7888c8121784ef9d9e8022d4961baf83)

需要 PowerShell 7、JDK 17 或更新版本、Python 3，以及 Android SDK Platform 35 和 Build Tools 35.0.0。

```powershell
./tools/build-apk.ps1 -Sdk 'C:/Android/Sdk' -Jdk 'C:/Java/jdk-21' -OutputDirectory './release'
```

如已设置 `ANDROID_HOME` 和 `JAVA_HOME`，可省略对应参数。未安装 SDK 时，可先运行 `python tools/provision-android.py` 将编译工具下载到项目的 `.build/sdk`。脚本还会生成同批 JSON 和 CSV。较早的 Android 构建工具遇到含非 ASCII 字符的临时路径时，可用 `-BuildFolder` 指定一个可写的英文路径。

测试 APK 使用项目本地测试签名。开发机上的 `.build/mine-english-test.p12` 用于签署后续测试升级包。安装时若发现签名不一致，先从原版本导出学习备份，再安装新版本并恢复。

### 发布新版本

在 `app/src/main/AndroidManifest.xml` 增加 `versionCode` 并更新 `versionName`。在 `releases/history.json` 首项登记相同的版本、实际发布日期和改动。用原签名构建，将同一 APK 作为 GitHub Release 资产并通过 SSH 发布到手机更新渠道。若未配置 `JAVA_HOME`，按构建示例给这两条命令加上 `-Jdk`。

```powershell
./tools/build-apk.ps1 -OutputDirectory './release'
./tools/publish-update.ps1 -Apk './release/矿山工程英语.apk'
```

发布命令会检查 APK 签名，并把版本历史写进已签名的清单。可通过 `-PublishedAt` 传入 GitHub Release 的 ISO 8601 发布时间，应用按北京时间显示到分钟。服务器先写入版本化 APK，再切换 `update.json`。已经发布的版本号对应同一份 APK，重建后要发布新包时需增加 `versionCode`。签名密钥保存在构建机，服务器仅提供 APK 和签名清单。

服务器配置在 `server/configure-updates.sh`。Nginx 从 `/srv/mine-english/mine-english` 提供文件，`mine-english-certbot.timer` 每天检查两次 IP 证书续期。

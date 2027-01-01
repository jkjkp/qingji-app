<p align="center">
  <img src="docs/assets/readme/icon.png" width="96" alt="轻记应用图标">
</p>

<h1 align="center">轻记 Qingji</h1>

<p align="center"><strong>一个输入框，记下所有事。</strong></p>

<p align="center">说一句话记下支出、待办和想法；也能直接问「这个月花了多少」。数据只存在你的手机里。</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-8.0%2B-4C8C6F?style=flat-square" alt="Android 8.0+">
  <img src="https://img.shields.io/badge/Kotlin-Compose%20%C2%B7%20Material%203-4C8C6F?style=flat-square" alt="Kotlin · Compose · Material 3">
  <img src="https://img.shields.io/badge/local--first-%E6%97%A0%E8%B4%A6%E5%8F%B7%20%C2%B7%20%E6%97%A0%E5%B9%BF%E5%91%8A-4C8C6F?style=flat-square" alt="Local-first：无账号 · 无广告">
  <img src="https://img.shields.io/badge/license-Apache--2.0-6B7280?style=flat-square" alt="Apache-2.0">
</p>

<p align="center">
  <a href="docs/assets/readme/tasks.png"><img src="docs/assets/readme/tasks.png" width="250" alt="待办列表：按今天、明天、本周分组"></a>
  <a href="docs/assets/readme/ledger.png"><img src="docs/assets/readme/ledger.png" width="250" alt="账单：当月收支与按日分组的账目"></a>
  <a href="docs/assets/readme/chat.png"><img src="docs/assets/readme/chat.png" width="250" alt="对话：询问本月餐饮支出并得到附带金额的回答"></a>
</p>

## 它能做什么

- **一句话，分开记。** 对输入框说「午饭花了 35」「明天下午三点开会」「今天很累，但总算把方案讲清楚了」，分别落成支出、待办和想法；一条消息里有几件事，会拆成多项逐项确认。
- **会记账，也会答账。** 支出、收入、退款和自定义类别；当月流水按日分组，独立统计页看收支趋势、分类占比、星期分布与大额支出。问「这个月吃饭花了多少」，直接按本机数据回答笔数与合计。
- **待办不只是一张清单。** 按今天、明天、本周、下周和未安排分节，进行中 / 已逾期 / 已完成三态；日、周、月日历，周视图可在「日程」和「时间表」间切换，时间块可拖动改期。
- **提醒按你说的来。** 一项待办可挂多个提醒（开始或截止前若干分钟、指定日期时刻），支持每天 / 每周 / 每月 / 每年与按次数的重复规则；「提醒保障」逐项检查通知、精确闹钟、全屏提醒和电池优化，附各手机品牌的离线设置指引。
- **想法随手留。** 按时间倒序的时间线，内容、时间、标签都能改；可按关键词、标签和时间搜索。
- **三套外观。** 经典极简、Dawn 极简、暗夜珊瑚，各含浅色、深色与跟随系统。金额以「分」存储，千分位与等宽数字排版，位数很长时自动缩小字号或换行，不截断金额。

<p align="center"><a href="docs/assets/readme/tour.gif"><img src="docs/assets/readme/tour.gif" width="300" alt="依次查看待办、我的、账单、统计与对话页面的录屏"></a></p>

## 适合谁，不适合谁

| 适合 | 不适合 |
| --- | --- |
| 想把待办、账和随手想法收进一个入口的人 | 需要多端同步、网页版或多人协作的人 |
| 在意数据留在本机，不想要账号和广告的人 | 希望自动导入银行、微信或支付宝账单的人 |
| 愿意自己准备一个 OpenAI 兼容模型 Key（如 DeepSeek） | 希望开箱即用、完全不想配置模型的人 |
| 喜欢克制、安静、可调外观的 Android 用户 | 需要预算、多币种资产账户或 Excel 报表的人 |

## 界面一览

| 待办日历 | 统计 | 想法 |
| :---: | :---: | :---: |
| <img src="docs/assets/readme/calendar.png" width="220" alt="待办日历周视图：选中 12 月 29 日并显示当天日程"> | <img src="docs/assets/readme/stats.png" width="220" alt="统计页：近 30 天收支概览与支出趋势"> | <img src="docs/assets/readme/ideas.png" width="220" alt="想法列表：按时间倒序的卡片与标签"> |

| 暗夜珊瑚 | 经典极简 | Dawn 极简 |
| :---: | :---: | :---: |
| <img src="docs/assets/readme/ledger.png" width="220" alt="暗夜珊瑚风格账单页"> | <img src="docs/assets/readme/theme-classic.png" width="220" alt="经典极简风格账单页"> | <img src="docs/assets/readme/theme-dawn.png" width="220" alt="Dawn 极简风格账单页"> |

## 开始使用

轻记还没有上架应用商店，也没有公开的安装包下载页；目前可以从源码构建安装到 Android 8.0 及以上的手机。

1. 装好后首次打开，在「我的 → 设置 → AI 模型」填入自己的 API Key（如 DeepSeek）并测试连接。**这一步可以跳过**：不配置模型也能手动记待办、账目和想法，只是没有归纳与对话。
2. 在「对话」输入一句话，或在待办、账单、想法页手动新增。
3. 对话中的外币记账、修改、删除和批量操作都会先出确认卡。普通新增遵循「新增记录总是确认」设置。网络失败时会保留原话，恢复联网后可以继续。
4. 记外币时可在金额下方选「用外币记账」，也可对话输入「记支出 68.8 美元」。轻记内置参考汇率查询。可直接在确认卡改日期、填实际人民币金额或手动汇率。查询失败时可在原卡重试，折算完成后再确认。账目保留原价，统计统一使用人民币。
5. 在待办时间选择器点「农历」切换日期。在「重复」选「每月（农历）」或「每年（农历）」，可预览接下来三次日期。也可对话输入「每年农历八月十五上午九点提醒我给家人打电话」。支持公历 1901–2100 年。

## 隐私与数据

- **没有账号、广告、埋点统计或崩溃上报**，也不集成第三方统计 SDK。
- 记录保存在本机 Room 数据库；对话按会话存成本机私有文件。除你配置的模型服务外，查询汇率或自动折算外币时会按需访问 [Frankfurter](https://frankfurter.dev/)。仅向汇率服务发送币种和可选日期，服务可见网络地址。参考汇率可能与实际扣款不同。
- 主动查公历对应的农历时，未命中本机缓存会向[香港天文台开放接口](https://data.gov.hk/tc-data/dataset/hk-hko-rss-gregorian-lunar-calendar-conversion-table)发送该公历日期，服务可见网络地址。数据来源及知识产权归香港特别行政区政府及香港天文台所有。离线时使用 [lunar-java](https://github.com/6tail/lunar-java) 生成的本地历表，浏览日历、农历反查和重复提醒不依赖网络。
- API Key 由 Android Keystore 加密保存，不会写入本机备份。
- 「我的 → 设置 → 本机备份」可导出单个明文 JSON（含业务数据、对话和设置）。导入会覆盖现有数据，请只恢复可信文件；卸载或清除应用数据会删除全部本机记录。
- AI 辅助可以整个关掉。关闭后除归纳与对话以外的功能照常可用。

你也可以使用自己的 OpenAI 兼容接口：在「AI 模型」里填写接口地址、API Key 和模型名即可，不绑定任何特定厂商。

## 自己构建

需要 JDK 17、Android SDK Platform 37.0 与 37.1、Build Tools 36.0.0；包名 `cn.jkp.qingji`，minSdk 26。用 Android Studio 打开 `qingji-android/`，或在终端执行：

```sh
cd qingji-android
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk

# 测试
./gradlew :app:testDebugUnitTest
./gradlew :app:connectedDebugAndroidTest
```

Release 构建启用 R8 与资源压缩，默认产出未签名 APK，正式侧载前需配置自己的签名。工程使用 Kotlin、Jetpack Compose、Material 3、Room 与 DataStore，不含 WebView、Flutter、React Native 或 Firebase。设备测试需要连接手机或已启动的模拟器，多设备时可设置 `ANDROID_SERIAL`。

<details>
<summary>升级、备份与测试说明</summary>

- 首次从旧版本升级时会后台迁移会话文件，需要额外空间；中断后重新打开应用可以继续，切换后旧版无法读取新消息，请勿直接降级。
- 本地单测覆盖金额解析、月份边界、待办输入、日期分节、想法规则与页面状态；设备测试另覆盖待办、账目、想法、提醒、统计、搜索、对话与备份恢复的主要流程。
- 提醒依赖系统通知、精确闹钟与电池策略，部分手机厂商的后台限制可能影响长时间待机后的提醒，可在「我的 → 设置 → 提醒保障」按品牌指引逐项放行。

</details>

## 许可

[Apache License 2.0](LICENSE)。

> README 中的界面截图与录屏均使用演示数据，不包含任何真实个人信息。

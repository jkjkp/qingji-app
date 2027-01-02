<p align="center">
  <img src="qingji-android/app/src/main/res/mipmap-xxxhdpi/ic_app.webp" width="84" alt="轻记">
</p>

<h1 align="center">轻记 Qingji</h1>

<p align="center">无需注册。账单、待办和想法，离线也能记。</p>

<p align="center">
  <strong><a href="https://github.com/jkjkp/qingji-app/releases/latest">下载 APK</a></strong>
  · Android 8.0+ · 无广告 · AI 可选
</p>

## 一句话，一笔账，一个提醒

> 买洋桔梗花了 28 元，明晚 8 点提醒我给花换水。

轻记在 AI 对话里把这句话拆成**一笔支出**和**一条待办**。确认前可以改金额、调时间，也可以只勾选其中一项。

<p align="center">
  <a href="docs/assets/readme/chat.png"><img src="docs/assets/readme/chat.png" width="32%" alt="对话确认卡，洋桔梗支出和换水提醒可分别勾选、编辑"></a>
  <a href="docs/assets/readme/ledger.png"><img src="docs/assets/readme/ledger.png" width="32%" alt="账单，今天的购物支出中新增了 28 元洋桔梗"></a>
  <a href="docs/assets/readme/tasks.png"><img src="docs/assets/readme/tasks.png" width="32%" alt="待办，明天 20 点给花换水"></a>
</p>

## 「购物这 70 元买了什么？」

问「这个月钱都花在哪儿了」，看完分类占比，还能接着问购物明细。轻记从本机账单里查到两笔支出，昨天的玻璃花瓶 42 元，今天的洋桔梗 28 元。

不用 AI，也能打开「账单」看[收支趋势和分类排行](docs/assets/readme/stats.png)，在周视图里长按拖动日程改期，或在「想法」里按「摄影」标签找回拍花的灵感。

<p align="center">
  <a href="docs/assets/readme/chart.png"><img src="docs/assets/readme/chart.png" width="32%" alt="深色模式下查看分类占比环图，追问 70 元购物支出的明细"></a>
  <a href="docs/assets/readme/calendar.png"><img src="docs/assets/readme/calendar.png" width="32%" alt="周视图时间表，用不同颜色区分还书、打球和插画日程"></a>
  <a href="docs/assets/readme/ideas.png"><img src="docs/assets/readme/ideas.png" width="32%" alt="想法列表，窗台上的洋桔梗带有生活和摄影标签"></a>
</p>

<sub>点图可查看原图。截图来自 Android 模拟器，使用演示数据和预设的 AI 回复，图表由轻记根据演示账目生成。</sub>

## 开始使用

1. 在 [GitHub Releases](https://github.com/jkjkp/qingji-app/releases/latest) 的 **Assets** 下下载 `.apk`，在手机上打开安装。当前是抢先体验版，使用调试证书签名。升级前建议先备份。
2. **直接手动记。** 打开「待办」或从「我的」进入「账单」「想法」，点「＋」新增。需要提醒时，在「我的 → 设置 → 提醒保障」检查通知、精确闹钟和电池设置。
3. **想用对话时再配置 AI。** 在「我的 → 设置 → AI 模型」选择服务商，填入自己的 API 密钥，选中支持工具调用的模型，点「测试连接」。可使用兼容 OpenAI Chat Completions 和 `tools` 的服务。

<details>
<summary>更多用法与外观设置</summary>

- **农历生日**　在待办日期选择器里切到「农历」，选好生日，再将重复设为「每年（农历）」。保存前可以预览接下来三次日期。
- **外币记账**　在金额下方选「用外币记账」。一笔 9.99 美元的订阅可以按参考汇率折算，也可以填入实际人民币扣款或手动指定汇率。账单保留原价，统计统一用人民币。
- **对话确认**　默认先核对再新增。关闭「新增记录总是确认」后，信息明确的单项新增可以直接保存。外币记账、修改、删除和批量操作仍需确认。可以在卡片上改金额或日期。
- **外观**　在「我的 → 主题与风格」选择经典极简、Dawn 极简或暗夜珊瑚，都支持浅色、深色和跟随系统。

</details>

## 隐私与备份

记录和对话保存在本机，不提供多端同步。轻记没有广告、埋点统计或崩溃上报。可在「我的 → 设置」关闭 AI 辅助，继续手动管理全部记录。

**换机或卸载前**，在「我的 → 设置 → 本机备份」导出 JSON 文件并妥善保存。备份是明文，包含记录、对话和设置，不含 API 密钥。**导入会覆盖现有数据。** 卸载或清除应用数据会删除本机记录。

<details>
<summary>哪些操作会联网？会发送什么？</summary>

- **AI 对话与归纳**　相关输入和上下文（可能包含查到的记录）会发送给你配置的模型服务。API 密钥通过 Android Keystore 加密保存在本机。
- **参考汇率**　查询或自动折算时向 [Frankfurter](https://frankfurter.dev/) 发送币种和可选日期，不发送金额。参考汇率可能与实际扣款不同。
- **公历转农历**　主动查询且本机没有缓存时，向[香港天文台](https://data.gov.hk/tc-data/dataset/hk-hko-rss-gregorian-lunar-calendar-conversion-table)发送公历日期。离线可使用由 [lunar-java](https://github.com/6tail/lunar-java) 生成的本地历表。日历浏览、农历反查和重复提醒均可离线使用。天文台数据来源及知识产权归香港特别行政区政府及香港天文台所有。

汇率和农历服务可见网络地址，不会收到原话或模型密钥。

</details>

## 从源码构建

轻记使用 Kotlin、Jetpack Compose、Material 3、Room 和 DataStore。包名为 `cn.jkp.qingji`，最低支持 Android 8.0（API 26）。

准备 JDK 17、Android SDK Platform 37.0 和 37.1、Build Tools 36.0.0。用 Android Studio 打开 `qingji-android/`，或在仓库根目录执行以下命令。

```sh
cd qingji-android
./gradlew :app:assembleDebug
```

生成的 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。自行构建的签名可能和下载版不同，遇到签名冲突请先备份，避免直接卸载导致数据丢失。

<details>
<summary>安装、测试与升级说明</summary>

在 `qingji-android/` 下执行。安装和设备测试请使用专用测试设备，多设备时先设置 `ANDROID_SERIAL`。

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testDebugUnitTest
./gradlew :app:connectedDebugAndroidTest
```

- Release 构建启用 R8 与资源压缩，默认产出未签名 APK，安装前需自行签名。
- 首次从旧版本升级时，后台迁移会话文件需要额外空间。中断后重新打开应用可以继续。迁移后旧版无法读取新消息，请勿直接降级。

</details>

## 许可

[Apache License 2.0](LICENSE)。

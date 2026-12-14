# HyperBar

**把时间挪到右边，左边多留几个字给歌词。**

HyperBar 是一个给 **HyperOS 4（Android 17）** 用的 Xposed 状态栏模块。你可以在左边看双语逐字歌词，把通知图标排成 2×2，再把时间、Wi-Fi 和手机信号收进右边的电量胶囊。三个功能各有开关，只用其中一个也可以。

[下载最新版 APK](https://github.com/linainailiao-dev/HyperBar/releases/latest) · [v1.2.5 更新说明](CHANGELOG.md#v125) · [安装方法](#使用方法)

## 状态栏三合一

打开首页的「状态栏三合一」，在「快捷编辑」里点选样式。外圈或实心胶囊表示剩余电量，支持单双卡蜂窝信号，断开 Wi-Fi 后会显示移动网络类型（支持小大写 `5GA`）。

| 样式 | 怎么看 |
| --- | --- |
| 圆环 | 顶部是电量数字，中间是柔润四格 Wi-Fi，下方是弧形信号点。只想看外圈可以关掉数字。 |
| 胶囊 | 时间和网络并排，支持显秒。右边显示时间，左边就不再重复显示。关掉时间，电量数字会从顶部滑进胶囊。 |
| 月弧 | 电量放在中间，Wi-Fi 和信号点沿右上方斜排。 |
| iOS 26 | 双卡堆叠信号（单卡自动切 4 柱）+ 三段柔润 Wi-Fi + 无边框实心百分比电池，对齐系统原生图标间距，可独立调节高度与间距。 |

四款样式分别记住自己的设置。调了某一款的高度、间距、线宽和颜色，不会改到其他样式。右上角的恢复默认也只重置当前款。

- 在设置页预览日常、充电、低电量、省电和移动网络，点预览区可以切换深浅背景。
- 日常颜色与歌词共用系统取色逻辑。充电、低电量和省电颜色可以自己选。
- 下拉、锁屏、息屏可分别开关，实际显示取决于系统是否提供兼容的电池位置。合并时隐藏原生网络图标，关闭后恢复。

## 状态栏歌词

- **普通歌词**：支持双语、逐字进度与主歌词/翻译字体粗细独立调节（`300～900`）。17 种显示模式里有横向跑马灯、纵向滚屏，也有立体滚筒、逐字浮起、纵深飞入、侧翻书页、波浪翻字。已唱、未唱和翻译可以分别选色或输入 HEX 色值。
- **左置超级岛**：把封面、歌词和动态声波放在左侧胶囊里。点击可打开音乐应用、控制播放或打开控制中心。可以隐藏中间重复的音乐岛，保留其他类型的系统岛。
- **歌词来源**：通过系统媒体会话获取歌曲和播放进度，不用给播放器勾选作用域。支持网易云音乐、QQ 音乐、酷狗、LRCLIB 等并发查询与同平台官方时间轴校准，内置 60 首内存 LRU 缓存，同时支持通知歌词、车载歌词和兼容的外部歌词广播。

## 2×2 通知四宫格

通知多的时候，把横向排开的四个图标收成一小块，和歌词并排显示。可以选纯图标、微底盒、智能混合或单宫格 `+N`。想让一条通知保留原来大小，第二条来了再合并，选「智能混合」即可。

## 运行环境与适配版本

- 设备已 Root，并安装支持 **Android 17** 的 Xposed 框架（原生支持现代 **`libxposed` API 101** 如 **JingMatrix/Vector v2+**，同时保留旧版 API 82 自动兼容降级）
- **适配系统**：**HyperOS 4（基于 Android 17）**
- **实机适配系统界面版本**：`com.android.systemui` **`17.03.260226.r`**（`versionCode: 202602260`，SDK 37）
- 底层 `SystemUI` Hook 点基于上述 HyperOS 4 实机系统界面拆包适配；同代相邻小版本一般可通用，HyperOS 3 及更老版本或非小米系 ROM 暂未兼容。

## 使用方法

1. 从 [Releases](https://github.com/linainailiao-dev/HyperBar/releases) 下载并安装最新的 `HyperBar-v*.apk`。
2. 在 XP 框架中启用 **HyperBar**，作用域**仅勾选 `系统界面`（`com.android.systemui`）**。
3. 重启手机，或在模块已激活的情况下使用右上角按钮重启系统界面。
4. 打开 **HyperBar** 确认主页顶部状态已激活；如需稳定后台拉取在线双语歌词，建议在系统设置中将本应用设为**省电策略无限制 / 允许后台运行**。

从旧版 HyperBar 或 HyperStatusLyric 升级时，包名仍为 `com.hyperlyric.status`，签名不变，可覆盖安装。三合一默认关闭，需要在首页开启。

## 源码分包

源码根目录：[app/src/main/java/com/hyperlyric/status](app/src/main/java/com/hyperlyric/status)。测试在 `app/src/test` 下按相同包名组织。

| 目录 | 职责 |
| --- | --- |
| `home/` | 首页导航、功能卡片、通用设置、主题、更新和重启弹窗 |
| `lyric/` | 歌词设置与预览、取词与匹配、媒体会话、动画、颜色、左置超级岛和歌词 Hook |
| `notifgrid/` | 2×2 通知图标的配置、设置、预览、绘制和 Hook |
| `combinedstatus/` | 三合一：`model` 配置与状态、`data` 信号监听和胶囊时钟、`renderer` 共用绘制、`hook` 电池位和网络插槽适配、`ui` 首页入口与设置预览 |
| `common/` | 公共控件、配置读写、IPC 协议、Hook 工具、SystemUI 调度与重启 |

歌词、通知四宫格和三合一不互相导入。各自的设置页通过回调更新本功能配置，`common/config/AppConfig.kt` 保留旧版 JSON 格式（歌词字段在根节点，通知四宫格在 `notifGrid`，三合一在 `combinedStatus`，各样式配置保存在 `profiles`）。同屏显示和宽度联动由 `common/systemui/coordinator/` 接线。

`ui/MainActivity.kt`、`ipc/LyricProvider.kt` 和 `xposed/` 下的两个入口保留原类名，供 Android 和模块框架加载。

## 本地编译

使用 Android Studio（JDK 17 + Android SDK 34）或 Gradle 8.7 打开本项目：

```bash
gradle testDebugUnitTest assembleRelease
```

生成的 Release APK 位于 `app/build/outputs/apk/release/app-release.apk`。

## 开源协议

本项目基于 [GNU General Public License v3.0 (GPL-3.0)](LICENSE) 协议开源。

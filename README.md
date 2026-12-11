# Hyper状态栏歌词 (HyperStatusLyric)

面向 **HyperOS 4（Android 17）** 的 Xposed 状态栏双语对照歌词模块。

只需要在 Xposed 框架中勾选 **`系统界面`（`com.android.systemui`）** 一个作用域，即可在状态栏时钟位置显示双语歌词与逐字卡拉OK进度，支持超级岛避让与明暗自动反色。

## 主要特性

- **作用域极简**：仅 Hook `com.android.systemui`，无需 Hook 网易云音乐、QQ音乐、酷狗等第三方播放器。
- **时钟位替换**：播放歌词时将状态栏原生 `MiuiClock` 设为 `GONE` 让出左侧完整宽度，暂停、下拉控制中心或锁屏时自动恢复原生时钟。
- **多源融合歌词引擎**：
  - 按当前播放 App 优先拉取对应平台官方时间轴（网易云 YRC/LRC、QQ音乐官方接口、酷狗 KRC 含 `FileHash` 二次检索，兜底 LRCLIB 含 `<mm:ss.xxx>` 增强型逐字 LRC）并本地缓存；
  - 支持将跨平台酷狗逐字 KRC 数学对齐到官方平台基准时间轴（偏差过大自动拒收，防止剪辑版/Live 错位）；
  - 无网或冷门歌曲自动降级接管系统通知栏歌词（魅族/MIUI 模式）与车载蓝牙歌词（`MediaMetadata.TITLE`），并支持与在线词库自动校准时间轴；
  - 兼容 `Lyric_Server` 与自定义外部广播推送。
- **HyperOS 4 细节适配**：
  - 实时跟随 `DarkIconDispatcher` / 时钟明暗反色；
  - 直连 `StatusBarIslandControllerImpl` 监听超级岛显隐与位置，支持**自动缩窄避让 / 显示岛时暂隐 / 不避让**三种策略；
  - 可选播放歌词时隐藏左侧通知图标，停止后自动恢复；
  - 解锁完成后延迟挂载 + R8 单 DEX 裁剪（约 2.1 MB），避免开机卡死。
- **12 种切换动效与热生效调参**：
  - 上滑交叉、下滑落入、柔光模糊聚焦、双语错峰上浮、弹性微缩回弹、横向推入、3D 滚轮翻转、左向右展开、柔和渐变、横向无限跑马灯、纵向无限滚屏、无动画瞬切；
  - 长句支持按真实字形像素宽度紧贴演唱进度平滑滚动（唱过显示区约 38% 后开始跟随滑动，右侧保留充足提前预读空间）；
  - App 内可实时调整字号、间距、透明度、最大宽度、柔光玻璃底色、手动偏移等参数并热生效，附带顶部实时对轴诊断与真机状态栏一键测试。

## 运行环境与适配版本

- 设备已 Root，并安装支持 **Android 17** 的 Xposed 框架（如 **JingMatrix/Vector** 等）
- **适配系统**：**HyperOS 4（Android 17）**
- **适配系统界面版本**：`com.android.systemui` **`17.03.260226.r`**（`versionCode: 202602260`，SDK 37）
- 底层 `SystemUI` Hook 点基于上述 HyperOS 4 实机系统界面拆包适配；同代相邻小版本一般可通用，HyperOS 3 及更老版本或非小米系 ROM 暂未兼容。

## 使用方法

1. 从 [Releases](https://github.com/linainailiao-dev/HyperStatusLyric/releases) 下载并安装最新的 `HyperStatusLyric-v*.apk`。
2. 在 XP 框架中启用 **Hyper状态栏歌词**，作用域**仅勾选 `系统界面`（`com.android.systemui`）**。
3. 重启手机（或使用 Root 终端执行 `kill $(pidof com.android.systemui)` 重启系统界面）。
4. 打开 App 确认顶部显示已连接；建议在系统设置中将本应用设为**省电策略无限制 / 允许后台运行**，确保切歌时能稳定拉取在线双语歌词。

## 本地编译

使用 Android Studio（JDK 17 + Android SDK 34）或 Gradle 8.7 打开本项目：

```bash
gradle testDebugUnitTest assembleRelease
```

生成的 Release APK 位于 `app/build/outputs/apk/release/app-release.apk`。

## 开源协议

本项目基于 [GNU General Public License v3.0 (GPL-3.0)](LICENSE) 协议开源。

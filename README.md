# HyperBar

面向 **HyperOS 4（Android 17）** 的 Xposed 状态栏增强模块（原 `HyperStatusLyric` 更名升级）。

在 Xposed 框架中**仅需勾选 `系统界面`（`com.android.systemui`）** 一个作用域，即可独立开启并自由组合 **状态栏双语逐字歌词** 与 **状态栏通知四宫格（2×2）**，全面采用 **Material Design 3（Material You 动态配色）** 界面，支持实时热生效。

> 包名继续保留 `com.hyperlyric.status`，从旧版 `HyperStatusLyric` 直接覆盖安装即可无损升级，无需重新勾选作用域或重配参数。

## 主要功能

### 1. 状态栏双语逐字歌词
- **免 Hook 音乐 App**：仅 Hook `com.android.systemui`，通过系统媒体会话实时获取歌名、歌手与毫秒进度。
- **多源同平台智能词库**：
  - 按当前播放 App 优先拉取同平台官方基准（QQ音乐官方、网易云官方 YRC/LRC、酷狗 KRC 含 `FileHash` 二次检索，兜底 LRCLIB 含 `<mm:ss.xxx>` 增强型逐字 LRC）并本地缓存；
  - 支持将跨平台酷狗逐字 KRC 数学校验并对齐到官方时间轴（偏差过大自动拒收，保留原唱精准节奏）；
  - 无网或冷门歌曲自动降级接管系统通知栏歌词（魅族/MIUI 模式）与车载蓝牙歌词（`MediaMetadata.TITLE`），并兼容 `SuperLyric` / `Lyric_Server` 外部广播。
- **时钟位替换与长句跟唱**：
  - 放歌时将状态栏原生 `MiuiClock` 设为 `GONE` 让出完整空间，暂停、下拉控制中心或锁屏自动恢复时钟；
  - 内置 **12 种原生切换动效**（含横向无限跑马灯、纵向无限滚屏、柔光模糊聚焦、双语错峰等），长句按真实字形像素宽度紧贴演唱进度平滑滚动（唱过显示区约 38% 开始跟进）。

### 2. 状态栏通知四宫格（四个一组 · 2×2）
- **大幅节省顶栏空间**：将原本横向平铺、极易溢出的多个通知图标每 4 个折叠进一个紧凑 2×2 微型宫格（6~8 条通知通常可省 60%–75% 宽度）。
- **4 种分组样式随心切**：纯图标 2×2 紧排、柔光微底盒分组、智能混合（1 条大图标 / ≥2 条自动宫格）、单宫格 `+N` 极限省空间。
- **无动画冲突 & 可与歌词共存**：仅挂 1 个 48 指令的轻量 `NotificationIconContainer.applyIconStates` 钩子，直接镜像实时通知 `Drawable` 与反色滤镜，不与 MIUI Folme 动画打架；支持与状态栏双语歌词同屏并排显示。

### 3. HyperOS 4 细节适配 & Material Design 3 界面
- 实时同步 `DarkIconDispatcher` 明暗反色，直连 `StatusBarIslandControllerImpl` 精确避让多应用超级岛；
- 解锁后再延迟挂载 Stage 2 Hook + R8 单 DEX 裁剪（约 2.3 MB），杜绝开机卡死；
- 全新 **Material Design 3** 界面：默认开启 **Material You 莫奈动态取色** 与跟随系统深浅色，主页提供功能宫格列表框与底部导航栏，设置页支持深浅色/色系切换、缓存管理、开源库与致谢列表。

## 运行环境与适配版本

- 设备已 Root，并安装支持 **Android 17** 的 Xposed 框架（如 **JingMatrix/Vector** 等）
- **适配系统**：**HyperOS 4（基于 Android 17）**
- **实机适配系统界面版本**：`com.android.systemui` **`17.03.260226.r`**（`versionCode: 202602260`，SDK 37）
- 底层 `SystemUI` Hook 点基于上述 HyperOS 4 实机系统界面拆包适配；同代相邻小版本一般可通用，HyperOS 3 及更老版本或非小米系 ROM 暂未兼容。

## 使用方法

1. 从 [Releases](https://github.com/linainailiao-dev/HyperBar/releases) 下载并安装最新的 `HyperBar-v*.apk`。
2. 在 XP 框架中启用 **HyperBar**，作用域**仅勾选 `系统界面`（`com.android.systemui`）**。
3. 重启手机（或使用 Root 终端执行 `kill $(pidof com.android.systemui)` 重启系统界面）。
4. 打开 **HyperBar** 确认主页顶部状态已激活；如需稳定后台拉取在线双语歌词，建议在系统设置中将本应用设为**省电策略无限制 / 允许后台运行**。

## 本地编译

使用 Android Studio（JDK 17 + Android SDK 34）或 Gradle 8.7 打开本项目：

```bash
gradle testDebugUnitTest assembleRelease
```

生成的 Release APK 位于 `app/build/outputs/apk/release/app-release.apk`。

## 开源协议

本项目基于 [GNU General Public License v3.0 (GPL-3.0)](LICENSE) 协议开源。

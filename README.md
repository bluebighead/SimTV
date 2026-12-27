# 模拟电视 SimTV

一款面向 Android TV / 电视盒子的轻量级电视直播应用：打开即看，只保留 **央视** 与 **卫视** 两类频道，支持遥控器数字选台、多线路自动切换、自定义 M3U 直播源，并内置经过验证的精选线路。

![Platform](https://img.shields.io/badge/Platform-Android%206.0%2B-3DDC84?logo=android&logoColor=white)
![Target](https://img.shields.io/badge/Target-Android%20TV-4285F4?logo=androidtv&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.1.20-7F52FF?logo=kotlin&logoColor=white)
![Player](https://img.shields.io/badge/Media3%20ExoPlayer-1.11.2-FF6F00)
![Version](https://img.shields.io/badge/Version-v1.0.0-orange)

## 软件简介

「模拟电视」把老式电视的观看体验搬到了智能电视上：没有复杂的首页和推荐流，启动后直接进入全屏直播画面。

- **只留精品**：仅保留 **央视（18 个）** 与 **卫视（35 个）** 共 53 个频道，自动过滤地方台、国外频道、购物台等杂项。
- **开机即播**：内置经过逐条验证的精选线路与频道快照，首次启动先秒出画面，再在后台静默刷新到最新列表。
- **稳定为先**：每个频道配备多条备用线路，播放失败自动切换；全部失败后 3 秒自动重试，并给出明确的状态提示，不黑屏、不闪退。
- **遥控器友好**：数字键直接输入频道号、上下键换台、左右键调音量、OK 打开频道列表、菜单键进入设置。

## 功能特性

- **精选直播源**：内置 18 个央视频道与 35 个卫视频道的验证线路；每天自动拉取公开维护的央视 / 卫视列表并合并补充，镜像并发竞速，缓存 12 小时，断网时回退旧缓存。
- **频道管理**：央视频道按 CCTV 序号排序（CCTV-5+ 紧随 CCTV-5 之后），卫视按热度顺序排列；同名频道自动合并多线路。
- **智能播放**：Media3 ExoPlayer 内核，5 秒连接超时 / 8 秒读取超时快速失败，立即切到备用线路；支持跨协议重定向。
- **自定义直播源**：在设置中输入 M3U / M3U8 地址，或从电视本地存储导入文件；同样会自动过滤为央视与卫视分组。
- **完整 OSD**：频道号与频道名、当前分组、线路状态、右上角时钟日期、音量条、数字输入提示、信息键显示当前线路域名。
- **状态反馈**：正在连接 / 缓冲中 / 无信号（显示原因与重试次数）/ 无法加载频道列表，每一步都有提示。
- **健壮性设计**：直播源读取上限 5MB 防 OOM、缓存原子写入防损坏、退出正确释放播放器、延时任务统一清理。

## 界面截图

| 直播播放 | 频道列表 |
| :---: | :---: |
| ![直播播放](docs/screenshots/01-home.jpg) | ![频道列表](docs/screenshots/02-channel-list.jpg) |

| 卫视换台 OSD | 设置 · 直播源 |
| :---: | :---: |
| ![卫视 OSD](docs/screenshots/03-satellite-osd.jpg) | ![设置](docs/screenshots/04-settings.jpg) |

## 下载安装

前往 [Releases](../../releases) 页面下载最新安装包：

| 文件 | 说明 |
| --- | --- |
| `SimTV-v1.0.0.apk` | 正式版，体积小，推荐日常使用 |
| `SimTV-v1.0.0-debug.apk` | 调试版，便于排查问题（可选） |

安装方式：

1. 将 APK 拷贝到 U 盘，插入电视后使用文件管理器安装；或
2. 通过 adb 安装：

```bash
adb install -r SimTV-v1.0.0.apk
```

系统要求：Android 6.0（API 23）及以上，推荐 Android TV 9 / 10+；横屏电视与电视盒子均可使用。

## 遥控器操作

| 按键 | 播放界面 | 频道列表 | 设置面板 |
| --- | --- | --- | --- |
| 上 / 下 | 切换上一个 / 下一个频道 | 选择频道 | 选择项目 |
| 左 / 右 | 调节音量 | 切换分组（央视 / 卫视） | — |
| OK | 打开频道列表 | 播放所选频道 | 确认 |
| 数字键 | 输入频道号，1.5 秒后自动切换 | — | — |
| 菜单键 | 打开设置 | — | — |
| 信息键 | 显示频道与当前线路信息 | — | — |
| 音量 / 静音键 | 调节音量 / 静音 | 同左 | 同左 |
| 返回键 | 退出应用 | 关闭列表 | 关闭设置 |

## 内置频道

**央视（001–018）**：CCTV-1 综合、CCTV-2 财经、CCTV-3 综艺、CCTV-4 中文国际、CCTV-5 体育、CCTV-5+ 体育赛事、CCTV-6 电影、CCTV-7 国防军事、CCTV-8 电视剧、CCTV-9 纪录、CCTV-10 科教、CCTV-11 戏曲、CCTV-12 社会与法、CCTV-13 新闻、CCTV-14 少儿、CCTV-15 音乐、CCTV-16 奥林匹克、CCTV-17 农业农村

**卫视（019–053）**：北京、湖南、东方、四川、天津、安徽、山东、广东、广西、江苏、江西、河北、河南、浙江、海南、深圳、湖北、山西、东南、贵州、重庆、辽宁、黑龙江、内蒙古、宁夏、陕西、甘肃、吉林、云南、三沙、青海、新疆、西藏、延边、兵团

频道列表会随每日源自动更新，以应用内实际显示为准。

## 直播源说明

- **精选源（默认）**：由应用内置的「央视优先线路 + 卫视优先线路」与每日自动更新的公开央视 / 卫视列表合并而成。内置线路经过逐条验证并优先使用，每日列表仅作为补充和更新。
- **IPTV-org 中国频道**、**Gitee 综合源**：可在设置中一键切换，切换后同样只保留央视与卫视。
- **自定义源**：支持任意 http(s) M3U / M3U8 地址，以及通过系统文件选择器导入本地 m3u / m3u8 文件；可随时删除。

所有直播源均来自互联网公开信息。若某频道失效，可在设置中执行「重新加载当前直播源」或切换其他源。

## 技术栈

- 语言：Kotlin
- 播放内核：AndroidX Media3 ExoPlayer 1.11.2（HLS）
- 架构：单 Activity + ViewBinding + RecyclerView + Kotlin Coroutines
- 构建：Gradle 8.13 / Android Gradle Plugin 8.11.1 / Kotlin 2.1.20
- SDK：compileSdk 36，minSdk 23，targetSdk 34

## 项目结构

```text
SimTV/
├── app/
│   └── src/
│       ├── main/
│       │   ├── assets/
│       │   │   ├── cctv_priority.m3u        # 内置央视优先线路
│       │   │   ├── satellite_priority.m3u   # 内置卫视优先线路
│       │   │   └── channels_seed.json       # 首次启动频道快照
│       │   ├── java/com/simtv/app/
│       │   │   ├── MainActivity.kt          # 播放、OSD、面板、遥控器按键
│       │   │   ├── Const.kt                 # HTTP User-Agent
│       │   │   ├── data/
│       │   │   │   ├── ChannelRepository.kt # 源加载、镜像竞速、缓存
│       │   │   │   └── M3uParser.kt         # M3U 解析与央视/卫视过滤
│       │   │   ├── model/Channel.kt
│       │   │   └── ui/ChannelListAdapter.kt
│       │   └── res/                         # 布局与主题资源
│       └── test/                            # M3uParser 单元测试
├── docs/screenshots/                        # README 截图
├── gradle/wrapper/
├── build.gradle.kts
└── settings.gradle.kts
```

## 构建

环境要求：JDK 17、Android SDK（platform 36 与对应 Build-Tools）。

```bash
# 运行单元测试并构建调试包与正式包
./gradlew testDebugUnitTest assembleDebug assembleRelease
```

构建产物：

- 正式包：`app/build/outputs/apk/release/app-release.apk`
- 调试包：`app/build/outputs/apk/debug/app-debug.apk`

> 提示：在 Windows 上如果项目路径包含中文，建议先用 `subst T: <项目路径>` 映射一个纯英文盘符，再从 `T:` 盘执行 Gradle，避免单元测试类加载异常。

## 更新日志

### v1.0.0

- 首个正式版本：仅保留央视与卫视共 53 个频道
- 内置逐条验证的精选线路，首次启动秒开播放
- 每日自动更新央视 / 卫视列表，多镜像竞速 + 12 小时缓存 + 断网回退
- 多线路自动切换与 3 次自动重试
- 遥控器数字选台、频道面板分组切换、信息键线路信息
- 自定义 M3U 直播源与本地文件导入
- 稳定性加固：5MB 读取上限、原子写缓存、播放器安全释放、非法地址校验

## 免责声明

- 本项目不存储、不制作、不分发任何直播流，所有频道地址均来自互联网公开信息。
- 本项目仅供学习、研究与个人交流使用，请勿用于任何商业用途。
- 如相关直播源侵犯了您的权益，请联系删除，本项目会及时移除相关内容。

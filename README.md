# 聚光影视

> 聚光成幕，恰好想看

面向 **PICO OS 6** 的空间影视聚合客户端。只做内容聚合，播放交给 PICO 系统播放器。

- 搜索点播资源并展示结果海报
- 查看影片详情与剧集，选集后直接拉起 PICO 原生播放器
- 管理点播源：手动添加、粘贴 JSON 导入、订阅地址自动更新

本仓库不提供任何资源站列表或视频内容，请自行配置有权访问的来源。

## 与上游的关系

本工程改编自同事的 [`if-lensman/libretv-standalone`](https://github.com/if-lensman/libretv-standalone)（原名「片刻」），部分业务设计与解析逻辑参考 [LibreTV](https://github.com/LibreSpark/LibreTV)。两者均非本仓库的官方发行版。

相对上游，本分支砍掉了直播、手机端与扫码配对、远程 NAS 登录、应用内播放器、投屏、首页推荐、收藏/历史/片单与自更新，只保留「搜索 → 结果 → 详情选集 → 播放」这条主链路和点播源管理。详见 [NOTICE.md](NOTICE.md)。

## 运行要求

- PICO Space Pro 等 PICO OS 6 设备（空间窗口模式），或任意 Android 设备（2D 兼容模式）
- Android 15 / API 35 及以上
- JDK 21、Android SDK 35

## 构建

```sh
./gradlew :app:assembleDebug
```

产物在 `app/build/outputs/apk/debug/app-debug.apk`。安装包名为 `family.libretv.standalone`。

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n family.libretv.standalone/family.libretv.tv.MainActivity
```

## 使用

启动即搜索页。

1. 顶部输入框输入片名，按「搜索」。结果按海报网格展示，底部状态行显示已完成与不可用的来源数量。
2. 点选结果进入详情页，可查看封面、年份、地区、简介与剧集列表。
3. 点剧集直接拉起 PICO 系统播放器（`com.picoxr.videoplayer`），应用内不解码。
4. 顶部「来源」进入点播源管理：启用/停用、删除、添加（订阅地址或 CMS JSON）、订阅更新频率与立即更新。

眼手交互（注视 + 捏合）与遥控器方向键均可操作。

## 空间窗口

应用接入 PICO Spatial SDK 6.3.4，窗口尺寸由 `AndroidManifest.xml` 中的 `pico.spatial.windowcontainer.*` meta-data 决定，默认 `1280x720`（dp）。

## 内置订阅

首次前台启动时自动登记一条内置订阅（LibreTV 双源合集），条目登记与下载分开，设备连不上订阅站时条目仍会保留并在后续启动重试。可在「来源」页取消订阅或调整更新频率。

## 目录结构

```
app/src/main/java/family/libretv/tv/
├── MainActivity.java          搜索 / 详情 / 来源三屏
├── LocalRepository.java       本机点播源存储、CMS 搜索与详情抓取
├── SourceSubscriptions.java   订阅条目、更新频率与状态
├── SourceRefreshApplication.java  前台启动时检查订阅
├── PosterCard.java            结果海报卡片
├── PosterLoader.java          封面加载与缓存
├── PiankeUi.java              玻璃拟态视觉与圆角 hover
└── Main.kt                    PICO 空间容器声明
```

## 许可

[MIT](LICENSE)。第三方组件按各自许可提供，见 [NOTICE.md](NOTICE.md)。

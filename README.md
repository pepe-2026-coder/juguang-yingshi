# 聚光影视

> 聚光成幕，恰好想看

面向 **PICO OS 6** 的空间影视聚合客户端。只做内容聚合，播放交给 PICO 系统播放器。

- 搜索点播资源并展示结果海报
- 查看影片详情与剧集，选集后直接拉起 PICO 原生播放器
- 播放历史：自动记录看过的片子与完整剧集列表，随时继续播放
- 管理点播源：手动添加、粘贴 JSON 导入、订阅地址自动更新

本仓库不提供任何资源站列表或视频内容，请自行配置有权访问的来源。

## 与上游的关系

本工程改编自同事的 [`if-lensman/libretv-standalone`](https://github.com/if-lensman/libretv-standalone)（原名「片刻」），部分业务设计与解析逻辑参考 [LibreTV](https://github.com/LibreSpark/LibreTV)。两者均非本仓库的官方发行版。

相对上游，本分支砍掉了直播、手机端与扫码配对、远程 NAS 登录、应用内播放器、投屏、首页推荐、收藏/片单与自更新，只保留「搜索 → 结果 → 详情选集 → 播放」这条主链路、点播源管理与播放历史。详见 [NOTICE.md](NOTICE.md)。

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
2. 点选结果进入详情页，可查看封面、年份、地区、简介与剧集列表；来源提供多条播放线路时可在「播放线路」里切换，集数名称按源给出的名称显示。
3. 点剧集直接拉起 PICO 系统播放器（`com.picoxr.videoplayer`），应用内不解码。开始播放时该片的完整剧集列表与当前集数会写入播放历史。
4. 顶部「历史」进入播放历史：按海报展示看过的片子与进度（当前集 / 总集数 / 上次播放时间），点开即可用已保存的完整列表继续播放；搜索页顶部也有「继续播放」直接接着上次那一集。记录可单条删除或整体清空。
5. 顶部「来源」进入点播源管理：启用/停用、删除、添加（订阅地址或 CMS JSON）、订阅更新频率与立即更新。

眼手交互（注视 + 捏合）与遥控器方向键均可操作。

## 搜索结果排序

结果边到边出，但每一条都落在它该在的位置上，所以优质资源始终排在前面。

- **画质**取自源给出的标签（`vod_remarks`、`vod_play_note`、`vod_tag` 与片名）：4K / 2160P / 超高清 → 100，蓝光 / BD / REMUX / 1080P / 超清 → 88，HD / 高清 / 720P → 75，未标注（已完结、更新至 N 集）→ 55，DVD / 标清 → 40，枪版 / TS / TC / CAM / 预告 → 30。预告与枪版即使带高清标签也按最低档算。
- **连接速度**取自该来源本次搜索首包的响应时间：0 ms 为 100 分，每 40 ms 扣 1 分，4 秒及以上为 0 分；没有测量值时按 50 分算。
- **综合得分** = 画质 × 0.7 + 速度 × 0.3。画质是主序，速度可以翻盘一档以内的差距（例如快源的 HD 会排在慢源的蓝光前面）；同一来源内则完全由画质决定。得分相同的条目保持到达顺序。
- 卡片底部会显示该来源的实测响应时间（例如 `0.3s`），状态行注明「按画质与响应速度排序」。

权重定义在 `LocalRepository` 的 `QUALITY_WEIGHT` / `SPEED_WEIGHT`，需要调整时改这两个常量即可。

## 播放历史

播放历史只保存在本机（`standalone-playback` 偏好），最多保留 100 条。

- 每条记录保存影片标识、来源、封面，以及**每一条播放线路的完整剧集列表**（含集名与地址）和上次播放到的那一集。
- 因为列表是随播放一起落盘的，来源之后连不上或被删除时，仍能从历史里翻出该片并继续播放已保存的那一集。
- 播放交给 PICO 系统播放器，应用拿不到播放进度，因此「继续播放」以集数为准，不记录片内秒数。

## 系统播放器的播放列表

PICO 系统播放器（`com.picoxr.videoplayer`）的 Intent 只接收**一个**地址，直接调起时它的播放列表里只有这一集。播放器另有一条 `files_list_uri` 通道：它会用 `ContentResolver.query(uri, null, "mime_type LIKE ?", ["video/*"], null)` 查询该 URI，并从游标读取 `identification / name / path / duration / width / height / orientation / type / hasRecognized` 这些列来生成播放列表。

本应用据此把整条线路的剧集交给系统播放器：

- `PlaylistProvider`（`family.libretv.standalone.playlist`，未导出，仅按 URI 授权给播放器）按历史条目标识返回该片的完整剧集，游标里的 `path` 就是每一集的播放地址。
- 调起播放器时附带 `files_list_uri` 与 `name`，并在启动前对播放器包授予该 URI 的只读权限；下次启动应用时撤销旧授权。

实测（设备 PICO OS 6、播放器 6.3.0）：调起后播放器向本应用查询并取走全部剧集行，播放列表不再是单集。播放器**不提供**任何播放进度事件（无 MediaSession、不发广播），所以应用侧无法得知播到第几秒，续播只能精确到集。

## 空间窗口

应用接入 PICO Spatial SDK 6.3.4，窗口尺寸由 `AndroidManifest.xml` 中的 `pico.spatial.windowcontainer.*` meta-data 决定，默认 `1280x720`（dp）。

## 内置订阅

首次前台启动时自动登记一条内置订阅（LibreTV 双源合集），条目登记与下载分开，设备连不上订阅站时条目仍会保留并在后续启动重试。可在「来源」页取消订阅或调整更新频率。

## 目录结构

```
app/src/main/java/family/libretv/tv/
├── MainActivity.java          搜索 / 详情 / 历史 / 来源四屏
├── LocalRepository.java       本机点播源存储、CMS 搜索与详情抓取
├── PlaybackHistory.java       播放历史与完整剧集列表的本地存储
├── PlaylistProvider.java      向系统播放器供给完整剧集列表
├── SourceSubscriptions.java   订阅条目、更新频率与状态
├── SourceRefreshApplication.java  前台启动时检查订阅
├── PosterCard.java            结果海报卡片
├── PosterLoader.java          封面加载与缓存
├── PiankeUi.java              玻璃拟态视觉与圆角 hover
└── Main.kt                    PICO 空间容器声明
```

## 许可

[MIT](LICENSE)。第三方组件按各自许可提供，见 [NOTICE.md](NOTICE.md)。

# 许可与来源说明

本仓库以根目录 `LICENSE` 的 **MIT** 许可发布。

## 来源

本工程改编自 `if-lensman/libretv-standalone`（原名「片刻」），并进一步参考了 LibreTV 的部分业务设计与解析逻辑；两者均非本仓库的官方发行版。原始仓库与上游项目：

- https://github.com/if-lensman/libretv-standalone
- https://github.com/LibreSpark/LibreTV

改编过程中移除了直播、手机端与扫码配对、远程 NAS 登录、应用内播放器、投屏、首页推荐、收藏/片单与自更新等模块，保留点播搜索、搜索结果展示、点播源管理，并新增本机播放历史。

## 第三方组件

当前构建仅依赖以下组件，各按其原许可提供：

| 组件 | 用途 | 许可 |
|---|---|---|
| AndroidX Core 1.8.0 | 基础兼容库 | Apache-2.0 |
| AndroidX RecyclerView 1.3.0 | 搜索结果网格 | Apache-2.0 |
| PICO Spatial SDK 6.3.4（core / ui:platform / ui:foundation） | 空间窗口容器 | 见 PICO 开发者协议 |
| Gradle Wrapper | 构建 | Apache-2.0 |

仓库内已不再包含 Media3、ZXing、UPnPCast、kotlinx.coroutines 等早期版本使用的依赖。

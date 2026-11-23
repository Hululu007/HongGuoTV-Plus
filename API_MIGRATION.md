# HongGuoTV 红果 API 移植清单

目标分支：`api`；目标文件：`hongguo.js`；请求/签名模板：`xycvip/RedGuoAPI/modules/hongguo/main.js`。

本清单以 `openhongguo` 的 27 个公开方法作为功能覆盖目录；它只作为接口/字段线索，不复制其实现代码。接口实现以红果上游请求路径、参数、签名方式和响应结构为依据。**有同名函数不代表真实服务端已经验证。**

## 27 项覆盖情况

| 分组 | 方法 | 当前实现 | 状态 |
|---|---|---|---|
| 发现搜索 | `discover` | `discover` → `bookmall/tab/v` + `bookmall/cell/change` | 已实现：SDK 公开频道映射、首屏预加载及服务端游标翻页 |
| 发现搜索 | `discoverAll` | `discoverAll` | 已实现：沿服务端 cell/change 游标聚合、去重并限制最大页数 |
| 发现搜索 | `search` | `search` | 已实现 |
| 发现搜索 | `searchAll` | `searchAll` | 已实现：读取搜索响应 next_offset，检查游标前进并防止重复页死循环 |
| 发现搜索 | `suggest` | `suggestions` | 已实现 |
| 发现搜索 | `hotSearch` | `hotSearch` | 已实现 |
| 发现搜索 | `searchCues` | `searchCues` | 已实现 |
| 发现搜索 | `newReleases` | `newReleases` | 已实现 |
| 内容 | `getSeries` | `detail` / App 详情请求 | 已实现 |
| 内容 | `getSeriesBatch` | `getSeriesBatch` | 已实现 |
| 内容 | `listEpisodes` | `listEpisodes` | 已实现；分集从详情响应读取 |
| 内容 | `listDanmaku` | `listDanmaku` + `danmaku` | 已实现：从详情 video_list[].duration 读取秒数并转毫秒；缺失时按 SDK 60 分钟回退，cursor 延续服务端时间窗口 |
| 内容 | `seasons` | `seasons` | 已实现 |
| 内容 | `seriesRecommend` | `seriesRecommend` | 已实现 |
| 内容 | `getAlbum` | `getAlbum` | 已实现 |
| 榜单筛选 | `shortRank` | `shortRank` | 已实现 |
| 榜单筛选 | `shortFilterPanel` | `shortFilterPanel` | 已实现 |
| 榜单筛选 | `shortFilter` | `shortFilter` | 已实现 |
| 榜单筛选 | `rankRows` | `rankRows` | 已实现 |
| 榜单筛选 | `rankGroups` | `rankGroups` | 已实现 |
| 榜单筛选 | `ranking` | `ranking` | 已实现；活动榜使用独立普通 JSON POST，不套 App 签名查询 |
| 榜单筛选 | `categories` | `categories` + `categoryFront` | 已实现：保留原短剧分类目录，并新增 SDK category_tab_config 标签读取（全部/男生/女生）；分类小说列表仍由 categoryLanding 分页 |
| 榜单筛选 | `categoryLanding` | `categoryLanding` | 已实现：new_category landing 独立请求与解析器 |
| 演员 | `person` | `person` | 已实现 |
| 演员 | `personWorks` | `personWorks` | 已实现；动态读取用户主页的剧作 tab |
| 播放设备 | `resolvePlayback` | `resolveMedia` | 已实现；播放密钥处理并入播放解析 |
| 播放设备 | `resetDevice` | `resetDevice` | 已实现；清空本地匿名设备状态并重新注册 |

**统计：27 项均已有对应实现；发现页、搜索、弹幕和分类的分页/标签逻辑均有独立测试。真实服务器联调仍需在模块宿主环境执行，不能由合成 fixture 测试代替。**

## 本轮新增实现

- 经典榜单：`rankGroups`、`rankRows`。
- 活动榜：`ranking`，使用活动接口独立主机和普通 JSON POST。
- 短剧榜：`shortRank`，解析内容目录、子榜、短剧行及演员行。
- 短剧筛选：`shortFilterPanel`、`shortFilter`，使用 Distribution 主机与独立筛选请求体。
- 搜索：`hotSearch`、`searchCues`。
- 上新：`newReleases`。
- 演员：`person`、`personWorks`。
- 内容：`getSeriesBatch`、`listEpisodes`、`getAlbum`、`seriesRecommend`。
- 分页辅助：`discover`、`discoverAll`、`searchAll`、`categoryLanding`、`listDanmaku`；分类首页新增 `categoryFront`，用于读取受众标签配置。
- 设备：`resetDevice`。

## 验证边界

- 语法检查：`node --check hongguo.js`。
- 解析器单测：`node --test scripts/hongguo-api.test.cjs`。当前测试使用合成 fixture，验证字段映射、异常数据和分页解析；不代表真实 API 请求成功。
- 真实接口验证：需要支持该模块 `host` 运行时，使用有效匿名设备完成请求。当前不能把 GitHub Node 测试描述为真实接口联调。

## 参考边界

- `RedGuoAPI/modules/hongguo/main.js`：JS 宿主接口、签名和请求实现模板。
- `beilunyang/openhongguo`：27 项方法目录、路径/参数/响应字段的公开协议线索；不复制其实现代码。
- 不对齐 HongGuoTV Kotlin 实现；本分支只按上游 JS 请求规范及公开接口证据推进。
- 所有更改仅在 `api` 分支，不改主分支。

## 最新验证记录（2026-11-23）

- GitHub Actions：[`45134139604`](https://github.com/xycvip/HongGuoTV/actions/runs/45134139604) 成功。
- `node --check hongguo.js`：通过。
- `node --test scripts/hongguo-api.test.cjs`：24 项通过，0 项失败。
- 新增弹幕分页解析验证：从 `common_list_info.cursor` 取服务端游标，从 `common_list_info.has_more` 取分页标记，并验证下一时间窗口。
- 上述仍是合成响应 fixture 测试；真实 API 网络请求尚未在模块宿主环境执行。

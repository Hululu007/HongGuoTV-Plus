# HongGuoTV 红果 API 移植清单

目标分支：\`api\`；目标文件：\`hongguo.js\`；模板：\`xycvip/RedGuoAPI/modules/hongguo/main.js\`。

状态：**已有**表示 RedGuoAPI 有相近能力，不代表已逐项对齐；**新增**表示本分支已实现；**待移植**表示尚未进入本分支；**待验证**表示缺少当前真实接口成功记录。

| 分组 | 参考方法 | 功能 | RedGuoAPI 对应 | 当前状态 |
|---|---|---|---|---|
| 发现搜索 | discover | 频道发现 | recommendations/catalogPage | 已有，待核对频道 |
| 发现搜索 | discoverAll | 频道分页遍历 | recommendations 分页状态 | 已有相近能力，待核对 |
| 发现搜索 | search | 短剧搜索 | search | 已有 |
| 发现搜索 | searchAll | 搜索分页遍历 | search | 已有，待核对游标 |
| 发现搜索 | suggest | 搜索联想 | suggestions | 已有 |
| 发现搜索 | hotSearch | 热搜 | 无完整对应 | 待移植 |
| 发现搜索 | searchCues | 搜索提示词 | 无完整对应 | 待移植 |
| 发现搜索 | newReleases | 新剧上新日历 | catalogPage/extraMetadata | 待移植 |
| 内容 | getSeries | 短剧详情 | detail | 已有 |
| 内容 | getSeriesBatch | 批量详情 | 无批量入口 | 待移植 |
| 内容 | listEpisodes | 分集列表 | detail | 已有，待核对分页 |
| 内容 | listDanmaku | 弹幕分页 | danmaku | 已有，待核对游标 |
| 内容 | seasons | 多季列表 | seasons | 已有 |
| 内容 | seriesRecommend | 详情相关推荐 | recommendations | 已有相近能力，待核对 |
| 内容 | getAlbum | 多季合集详情 | seasons | 已有相近能力，待核对 |
| 榜单筛选 | shortRank | 短剧榜及演员榜 | rankingPage + actorRanking | 部分覆盖；网页榜单与演员榜已存在，SDK 对应短剧榜接口仍待核对 |
| 榜单筛选 | shortFilterPanel | 官方筛选面板 | categories/validCategory | 待移植 |
| 榜单筛选 | shortFilter | 条件筛选分页 | catalogPage | 待移植 |
| 榜单筛选 | rankRows | 书城榜单分页 | recommendations/cell change | 待移植 |
| 榜单筛选 | rankGroups | 书城榜单目录 | 无完整对应 | 待移植 |
| 榜单筛选 | ranking | 活动榜单 | rankingPage（网页榜单，不同接口） | 待移植 |
| 榜单筛选 | categories | 分类入口 | categories | 已有，待核对 |
| 榜单筛选 | categoryLanding | 分类落地页分页 | catalogPage | 已有相近能力，待核对 |
| 演员 | person | 演员主页 | 无完整对应 | 待移植 |
| 演员 | personWorks | 演员作品分页 | actorWorks | 已有对应实现，需真实接口验证 |
| 播放设备 | resolvePlayback | 播放模型 | resolveMedia | 已有 |
| 播放设备 | resetDevice | 匿名设备重置 | devices(register) | 已有相近能力，待核对 |

ContentKey 已并入 resolvePlayback，不单独计数。以上共 27 个公开方法。

## 本轮已新增

- \`actorRanking(offset, sessionId, subBoard)\`：支持剧星榜 \`ranklist_series_actor\` 和人气榜 \`ranklist_actor_fans\`；兼容 \`cell_view.cell_data\` / \`cell\` 两种响应结构；区分主页账号 \`user_id\` 与演员作品查询 ID \`actor_id_str\`；返回分页游标。
- \`actorWorks(actorId, offset, pageSize)\`：按演员 ID 请求官方参演作品；支持累计列表分页；映射封面、简介、集数。

## 测试策略

- 语法：\`node --check hongguo.js\`
- 解析器：\`node --test scripts/hongguo-api.test.cjs\`
- 真实接口：必须在支持 host 运行时执行；Node 单元测试不模拟宿主签名和设备注册，不冒充真实服务端测试。

## 许可边界

参考 SDK 的仓库免责声明明确禁止商业用途。本分支不复制其实现代码；以 RedGuoAPI 结构及 HongGuoTV 自有接口实现为基础独立移植。
## 当前验证记录（2026-11-23）

- `node --check hongguo.js`：通过。
- `node --test scripts/hongguo-api.test.cjs`：4 项解析器测试通过。
- GitHub Actions：[`45128923722`](https://github.com/xycvip/HongGuoTV/actions/runs/45128923722) 成功。
- 本轮只完成演员榜和演员作品的解析器/参数层单元测试；尚未在真实宿主中执行网络请求，因此不能标记为真实接口验证通过。

## 第二批核对：动态短剧榜单

- 已有实现核对：`rankingPage(boardId, page)` 使用官网榜单页面，不是把四个榜单合并成一个固定列表。
- 已核对四个榜单路由及上游类型：综合热播 `hot-drama/hongguo`、真人剧 `hot-real-drama/real`、漫剧 `hot-comic-drama/comic`、AI剧 `hot-ai-drama/ai`。
- 本批补充四类榜单解析、排名、热度、总页数、更新时间，以及榜单类型/页码错配测试。
- 这四个榜单是 HongGuoTV 现有网页榜单链路；不能据此声称已经移植了 SDK 的 `rankGroups`、`rankRows` 或活动榜单 `ranking` App 接口，它们仍单独待移植。


### 第二批：官方剧场筛选与内容分页

- [x] `theaterCatalog(page, type, selected)`：按上游 JS 的 `/reading/distribution/category/landpage/v/` 请求筛选面板与内容分页。
- [x] `parseTheaterFilters`：解析 `selector_rows`，按 `type` 返回筛选组，按 `selector_item_id` 去重。
- [x] `parseTheaterPage`：解析 `video_data`、`has_more`、`next_offset`、`session_id`，校验分页必须前进。
- [x] 分页会话按内容类型与筛选条件隔离；累计已展示 ID 用于 `filter_ids`。
- [ ] 真实服务端联网验证：待支持宿主环境执行。
- 剧场请求统一使用上游 JS 的 `paths.landpage`（`/reading/distribution/category/landpage/v/`）与 `appRequest` 参数规范，不添加上游模板中不存在的版本参数或回退行为。

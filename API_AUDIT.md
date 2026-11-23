# HongGuoTV API 模块协议审计

审计分支：`api`  
审计对象：`hongguo.js`、`scripts/hongguo-api.test.cjs`、`.github/workflows/test-api-module.yml`  
对照来源：
- `xycvip/RedGuoAPI/modules/hongguo/main.js`：上游 JS 宿主、请求和签名模板。
- `beilunyang/openhongguo`：公开 SDK 的请求路径、参数、分页和响应结构线索。

> 结论边界：当前自动化测试是 Node.js 模拟宿主与合成响应 fixture。没有在真实模块宿主中使用匿名设备完成网络联调，因此本报告不把任何接口标记为“真实服务器已验证”。

## 一、审计摘要

- 27 个公开方法均能在模块中找到对应入口，但“存在入口”不等于协议完全对齐。
- 上游 JS 的 `signPlayer`、`signComment`、`appQuery`、`playbackQuery` 与当前模块逐段一致。
- `appRequest` 相对上游的主要扩展是允许通过 `options.baseUrl` 选择特殊接口主机；默认主机仍遵循上游 JS。
- 本轮发现并修复 3 个明确问题：发现页首个 cell/change 请求漏传 `client_template`；搜索全量分页没有保留首屏 `next_offset` 且把服务端 offset 换算成本地页码；弹幕终页缺少 next-window 字段时被错误拒绝。
- 最新自动化验证：29 项通过，0 项失败。真实网络请求仍未验证。

## 二、已修复问题

| 优先级 | 接口 | 审计发现 | 修复 |
|---|---|---|---|
| P1 | `discover` | 首次预加载 cell/change 请求没有携带首屏返回的 `client_template`，与 SDK 的 continuation 请求构造不一致 | 抽出 `discoverCellChangeQuery`，首屏和后续页共用，存在值时一并发送 |
| P1 | `searchAll` | 首屏 `fetchVideoSearch` 丢弃了 `nextOffset`；后续把服务端 offset 换算成本地页码，非整页边界可能跳页 | 保留首屏 `nextOffset`；后续搜索请求直接使用服务端 offset；校验游标前进和重复 offset |
| P1 | `listDanmaku` | 终页没有 `next_query_danmaku_list_time` 时，解析器仍强制要求 next 大于 start，可能丢掉最后一页 | 仅在 `has_more=true` 时强制校验 next；终页缺失 next 时以分集时长作为最后窗口上界 |

## 三、仍需处理的协议差异

### P1：发现频道映射与数据类型覆盖不一致

当前 `discoverChannel` 映射了 14 种频道，映射值与 SDK 的 `ResolveDiscoverChannel` 一致。但 `discoverRows` 主要读取 `video_data` 并通过短剧解析器转换；SDK 的 `ParseDiscoverTab` 还处理：
- `video_detail.cards`
- `book_data`
- 嵌套 `cell_data`

因此频道映射齐全，不代表所有频道的数据都能完整输出。特别是小说、听书、漫画等频道，可能返回书籍或其他 cell 类型，当前解析器存在漏项风险。建议补充通用 cell 解析，并明确每类结果的输出模型；不能把书籍强行伪装成短剧。

### P1：搜索 tab_type 与 SDK 定义冲突，暂不擅自改动

- 当前上游 JS 与本地模块：`searchSeriesTab = "29"`。
- SDK 协议：`SearchTabShortPlay = "11"`，`29` 定义为“剧集”tab。
- SDK 搜索还带 `use_correct`、`search_source`、`tab_name`、`bookstore_tab`、`user_is_login` 等字段；当前上游 JS 搜索请求使用另一套较精简参数。
- 当前 JS 的每页数量为 10，SDK 默认值为 20。

这是上游 JS 与另一版本 SDK 的真实协议冲突。因为本项目明确以 RedGuoAPI JS 为模板，不能仅凭 SDK 代码把 29 改成 11。需要用模块宿主抓取请求和真实响应确认 29 是否是当前上游版本的目标 tab，再决定是否改动。

### P1：默认 API 主机存在来源差异

- 上游 JS 的普通 `appRequest` 默认使用 `api5-normal-sinfonlineb.fqnovel.com`。
- SDK 的 `APIHost` 定义为 `api5-normal-sinfonlinea.fqnovel.com`，并说明其采样请求均使用该主机。
- 本地模块沿用上游 JS 的普通主机；Distribution / 活动 / 部分批量内容接口使用 `distributionBaseUrl`（sinfonlinea）；播放接口使用独立播放主机。

这是需要真实联调确认的主机差异。当前保留上游 JS 的默认主机，避免没有证据就全局切换导致已有接口失效。

### P1：弹幕签名策略与 SDK 不同

- 上游 JS 对评论接口使用 `signComment`，并添加 `Comment-Source`、`Server-Channel`。
- SDK 的弹幕调用使用通用 `SignPOST`，携带设备查询参数和 POST body 签名。
- 本地模块与上游 JS 的 `signComment` 实现一致，但没有真实请求结果证明两种签名在当前服务端版本上等价。

当前不替换签名。必须用同一匿名设备、同一弹幕请求做 A/B 网络验证，比较 HTTP 状态、业务 code 和响应结构。

### P2：通用设备查询参数与 SDK 指纹字段不完全相同

上游 JS 的 `appQuery` 使用其固定应用/设备字段；SDK 的 `DeviceQueryPairs` 还包含 `cdid`、`openudid`、`host_abi`、`dragon_device_type`、`pv_player`、`need_personal_recommend` 等字段。当前签名层严格沿用上游 JS，不应未经请求抓包就直接追加字段，因为签名依赖查询参数顺序和值。

### P2：请求层自动化覆盖不足

现有 29 项测试主要验证解析器和合成响应：
- 没有完整的 HTTP 请求捕获测试，无法自动证明每个接口最终发出的 URL、主机、方法、query、body。
- 没有对 `signPlayer` / `signComment` 输出头进行已知样本回归。
- 没有真实匿名设备注册、请求重试、HTTP 错误码和业务错误码联调。
- 没有验证服务端返回空页、重复页、缺少字段、字符串/数字混合类型时所有分页函数的终止行为。

## 四、当前已核对为一致的部分

- 发现频道的 14 组 tab / bottom-tab 映射与 SDK `channel.go` 对应。
- 发现页 `bookmall/tab/v` → `bookmall/cell/change/v` 的基础参数结构一致；本轮补齐了 `client_template`。
- 分类首页 `new_category/front/v1/` 的字段结构与 SDK `ParseCategoryFront` 一致。
- 分类落地页 `new_category/landing/v1/` 的 `query_gender`、筛选参数映射、offset 与响应字段基本一致。
- 分集详情 `video_list[].duration` 以秒读取，换算毫秒并额外加 1 秒，与 SDK 弹幕时长缓存策略一致。
- 上游 JS 的 `signPlayer`、`signComment`、`appQuery`、`playbackQuery` 与本地实现一致。

## 五、下一轮审计/修复顺序

1. 补齐 `discover` 的 `book_data`、`video_detail.cards` 等 cell 解析，按内容类型输出，不混淆短剧与书籍。
2. 给搜索请求增加可捕获的请求构造测试；以当前上游 JS 为基准，验证 tab_type=29 的实际业务含义，再解决与 SDK tab_type=11 的冲突。
3. 对普通 API 主机 A/B 做同请求对照；先比较发现、搜索、详情、演员主页、弹幕，不做全局替换。
4. 对弹幕签名做 A/B 请求验证；成功后才决定保留评论专用签名还是迁移到通用 POST 签名。
5. 增加请求层回归测试和真实宿主冒烟测试，覆盖 URL、query 顺序、body 字节、签名头、业务 code 和分页 cursor。

## 六、当前验证记录

- GitHub Actions：[`45137158803`](https://github.com/xycvip/HongGuoTV/actions/runs/45137158803) 成功。
- `node --check hongguo.js`：通过。
- `node --test scripts/hongguo-api.test.cjs`：29 项通过，0 项失败。
- 测试类型：合成 fixture / 解析器与局部协议逻辑测试；非真实服务器联调。
- 所有审计修复仅提交到 `api` 分支。

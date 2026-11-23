const fs = require('node:fs');
const vm = require('node:vm');
const test = require('node:test');
const assert = require('node:assert/strict');
const source = fs.readFileSync('hongguo.js', 'utf8') + '\nmodule.exports.__test = { parseActorRankResponse, parseActorWorksResponse, parseRanking, parseTheaterFilters, parseTheaterPage, parseRankGroups, parseRankRows, parseActivityRanking, parseShortRank, parseShortFilter, parseSearchCues, parseHotSearch, parseNewReleases, parsePerson, parseSeriesBatch, parseAlbum, parseWorksTab, parsePersonWorks, parseCategoryLanding, parseDanmaku, parseDiscoverTab, parseDiscoverCellChange, discoverChannel, discoverCellChangeQuery, parseCategoryFront, parseAppDetail };';
const sandbox = { module: { exports: {} }, exports: {}, host: { source: 'hongguo', dramaId: id => 'hongguo:' + id, chapterId: (series, episode) => 'hongguo:' + series + ':' + episode, hexDecode: value => Uint8Array.from(value.match(/../g), byte => parseInt(byte, 16)), preserveIntegers: value => value } };
vm.runInNewContext(source, sandbox, { filename: 'hongguo.js' });
const parser = sandbox.module.exports.__test;

test('演员榜：旧版 cell_view、user_id 与 actor_id 分离、分页游标', () => {
  const result = { code: 0, data: { has_more: true, next_offset: 2, session_id: 'actor-session', rank_version: 'v1',
    cell_view: { cell_data: [{ ugc_user_data: [{ user_info: { user_id: '7100000000001301',
      base_info: { user_name: '测试演员', actor_id_str: '7100000000001401', user_avatar: 'https://example.com/actor.jpg' } },
      rec_text_item: { RecommendText: '700万人气' }, sub_title_list: [{ content: '10部作品' }],
      rank_change_data: { rank_change_type: 1, ChangeNum: 2 } }] }] } } };
  const page = parser.parseActorRankResponse(result, 0);
  assert.equal(page.items.length, 1);
  assert.equal(page.items[0].userId, '7100000000001301');
  assert.equal(page.items[0].actorId, '7100000000001401');
  assert.equal(page.items[0].name, '测试演员');
  assert.equal(page.items[0].popularity, '700万人气');
  assert.equal(page.items[0].position, 1);
  assert.deepEqual(Array.from(page.items[0].details), ['10部作品']);
  assert.equal(page.nextOffset, 2);
  assert.equal(page.sessionId, 'actor-session');
  assert.equal(page.hasMore, true);
});

test('演员榜：精简 cell 与 rank_session', () => {
  const result = { code: 0, data: { has_next: true, rank_session: 'star-session',
    cell: [{ ugc_user_data: [{ user_info: { user_id: '7200000000001301', user_name: '星光榜演员',
      base_info: { actor_id_str: '7200000000001401' } }, rec_text_item: { RecommendText: '900万人气' } }] }] } };
  const page = parser.parseActorRankResponse(result, 0);
  assert.equal(page.items[0].name, '星光榜演员');
  assert.equal(page.sessionId, 'star-session');
  assert.equal(page.hasMore, true);
});

test('演员作品：作品映射和累计列表分页', () => {
  const result = { code: 0, data: { works: { '7100000000001401': { total_count: 3, has_more: true,
    video_list: [
      { series_id: '7700000000000001', title: '作品甲', cover: 'https://example.com/a.jpg', episode_cnt: 24, sub_title: '全24集' },
      { series_id: '7700000000000002', title: '作品乙', episode_cnt: 12, sub_title: '全12集' },
      { series_id: '7700000000000003', title: '作品丙' }
    ] } } } };
  const page = parser.parseActorWorksResponse(result, '7100000000001401', 0, 2);
  assert.equal(page.items.length, 2);
  assert.equal(page.items[0].sourceId, '7700000000000001');
  assert.equal(page.items[0].title, '作品甲');
  assert.equal(page.items[0].totalEpisode, 24);
  assert.equal(page.nextOffset, 2);
  assert.equal(page.hasMore, true);
});

test('演员作品：拒绝串用其他演员数据', () => {
  assert.throws(() => parser.parseActorWorksResponse({ code: 0, data: { works: {} } },
    '7100000000001401', 0, 20), /没有当前演员/);
});

test('四类官方动态榜单：综合、真人剧、漫剧、AI剧均按各自路由和 rankKey 解析', () => {
  const boards = [
    ['hongguo-hot', 'hot-drama', 'hongguo'],
    ['hongguo-real', 'hot-real-drama', 'real'],
    ['hongguo-comic', 'hot-comic-drama', 'comic'],
    ['hongguo-ai', 'hot-ai-drama', 'ai'],
  ];
  for (const [id, path, upstreamKey] of boards) {
    const route = 'rank_' + path + '/page';
    const payload = {
      isSuccess: true,
      rankList: [{
        id: '7700000000000001', seriesId: '7700000000000001', rank: 1,
        title: '榜单测试短剧', heatText: '1200万热度', scoreText: '评分8.8',
        description: '榜单解析测试', episodeCount: 24, cover: 'https://example.com/cover.jpg',
        tags: ['都市', '逆袭'],
      }],
      pagination: { pageNum: 1, totalPages: 3 },
    };
    const html = '<script>window._ROUTER_DATA = ' + JSON.stringify({
      loaderData: { [route]: { rankKey: upstreamKey, pageNum: 1, updatedText: '刚刚更新', content: payload } },
    }) + ';</script>';
    const result = parser.parseRanking(html, { path, upstreamKey }, 1);
    assert.equal(result.items.length, 1, id);
    assert.equal(result.items[0].rank, 1, id);
    assert.equal(result.items[0].drama.sourceId, '7700000000000001', id);
    assert.equal(result.items[0].drama.title, '榜单测试短剧', id);
    assert.equal(result.items[0].metric, '1200万热度', id);
    assert.equal(result.hasMore, true, id);
    assert.equal(result.totalPages, 3, id);
    assert.equal(result.updatedText, '刚刚更新', id);
  }
});

test('动态榜单：拒绝榜单类型错配和分页错配', () => {
  const route = 'rank_hot-ai-drama/page';
  const payload = { isSuccess: true, rankList: [], pagination: { pageNum: 1, totalPages: 1 } };
  const html = '<script>window._ROUTER_DATA = ' + JSON.stringify({
    loaderData: { [route]: { rankKey: 'comic', pageNum: 1, content: payload } },
  }) + ';</script>';
  assert.throws(() => parser.parseRanking(html, { path: 'hot-ai-drama', upstreamKey: 'ai' }, 1));
  assert.throws(() => parser.parseRanking(html, { path: 'hot-ai-drama', upstreamKey: 'comic' }, 2));
});


test('剧场筛选面板：解析官方 selector_rows、去重选项和字段', () => {
  const filters = parser.parseTheaterFilters([
    { type: 'category_dim_theme', row_name: '题材', items: [
      { selector_item_id: '1001', show_name: '都市' },
      { selector_item_id: '1001', show_name: '都市重复' },
      { selector_item_id: '1002', show_name: '甜宠' },
    ] },
    { type: 'sort', row_name: '排序', items: [{ selector_item_id: 'new', show_name: '最新' }] },
  ]);
  assert.equal(filters.length, 2);
  assert.equal(filters[0].type, 'category_dim_theme');
  assert.deepEqual(Array.from(filters[0].options, x => x.id), ['1001', '1002']);
  assert.equal(filters[1].options[0].label, '最新');
});

test('剧场内容分页：短剧映射、next_offset 和 session_id', () => {
  const result = { code: 0, data: {
    selector_rows: [{ type: 'sort', row_name: '排序', items: [{ selector_item_id: 'new', show_name: '最新' }] }],
    video_data: [{ series_id: '7700000000000001', title: '剧场测试', cover: 'https://example.com/a.jpg', episode_cnt: 12 }],
    has_more: true, next_offset: 18, session_id: 'theater-session',
  } };
  const parsed = parser.parseTheaterPage(result, 0, 1, []);
  assert.equal(parsed.items.length, 1);
  assert.equal(parsed.items[0].title, '剧场测试');
  assert.equal(parsed.nextOffset, 18);
  assert.equal(parsed.sessionId, 'theater-session');
  assert.equal(parsed.hasMore, true);
});

test('剧场分页：拒绝未前进游标和缺失 session', () => {
  const result = { code: 0, data: {
    selector_rows: [{ type: 'sort', row_name: '排序', items: [{ selector_item_id: 'new', show_name: '最新' }] }],
    video_data: [{ series_id: '7700000000000001', title: '剧场测试' }],
    has_more: true, next_offset: 0, session_id: '',
  } };
  assert.throws(() => parser.parseTheaterPage(result, 0, 1, []), /分页游标无效/);
});

test('经典榜单分组：递归读取 rank_algo_list 并去重', () => {
  const groups = parser.parseRankGroups({ data: { cell: [{ rank_with_category_data: { rank_algo_list: [
    { rank_algo: 179, rank_name: '推荐榜' }, { rank_algo: 180, rank_name: '热播榜' },
    { rank_algo: 179, rank_name: '重复推荐榜' },
  ] } }] } });
  assert.deepEqual(Array.from(groups, x => [x.id, x.name]), [['179', '推荐榜'], ['180', '热播榜']]);
});

test('经典榜单分页：解析 book_data、recommend_info 和 next_offset', () => {
  const page = parser.parseRankRows({ code: 0, data: {
    has_more: true, next_offset: 20, session_id: 'rank-session',
    cell_view: { book_data: [{ book_id: '7700000000000001', book_name: '榜单作品',
      author: '作者甲', thumb_url: 'https://example.com/cover.jpg', rank_score: '99',
      recommend_info: JSON.stringify({ rank: 1 }) }] },
  } }, 0);
  assert.equal(page.items[0].seriesId, '7700000000000001');
  assert.equal(page.items[0].rank, 1);
  assert.equal(page.items[0].actor, '作者甲');
  assert.equal(page.nextOffset, 20);
  assert.equal(page.hasMore, true);
  assert.equal(page.sessionId, 'rank-session');
});

test('活动榜：解析榜单列表、作品/演员条目和投票状态', () => {
  const result = parser.parseActivityRanking({ code: 0, data: {
    can_vote: true, activity_basic: { activity_stage: 2, all_rank_list_basic: [
      { id: 'list-a', name: '星粉榜', type: 1, shortlisted_number: 50 },
    ] },
    rank_list: { rank_list_short_info: { name: '星粉榜' },
      turn_page_info: { has_more: true, next_offset: 50 },
      items: [
        { type: 1, rank_item_basic: { index: 1, vote_count: 123 },
          actor_info: { name: '演员甲' }, playlet_info: { id: '7700000000000001', title: '作品甲', cover: 'https://example.com/a.jpg' } },
        { type: 2, rank_item_basic: { index: 2, vote_count: 99 }, actor_info: { name: '演员乙' } },
      ] },
  } });
  assert.equal(result.lists[0].id, 'list-a');
  assert.equal(result.listName, '星粉榜');
  assert.equal(result.items[0].seriesId, '7700000000000001');
  assert.equal(result.items[1].title, '演员乙');
  assert.equal(result.canVote, true);
  assert.equal(result.hasMore, true);
  assert.equal(result.nextOffset, 50);
});

test('短剧榜：内容目录、子榜单和短剧条目', () => {
  const fixture = {
    code: 0,
    data: {
      next_offset: 18, has_more: true, session_id: 'short-rank-session', rank_version: 'v2',
      cell_view: {
        cell_selector: { outer_row: { items: [{
          selector_item_id: 'all', show_name: '全部', is_selected: true,
          sub_cell_selector: { outer_row: { items: [{ selector_item_id: 'hot', show_name: '热播榜', is_selected: true }] } },
        }] } },
        cell_data: [{
          video_data: [{
            series_id: '7700000000000001', title: '短剧榜测试', cover: 'https://example.com/cover.jpg',
            episode_cnt: 20, recommend_info: { rank: 1 }, rec_text_item: { RecommendText: '800万热度' },
          }],
        }],
      },
    },
  };
  const page = parser.parseShortRank(fixture, 0);
  assert.equal(page.contents[0].id, 'all');
  assert.equal(page.contents[0].boards[0].id, 'hot');
  assert.equal(page.items[0].seriesId, '7700000000000001');
  assert.equal(page.items[0].rank, 1);
  assert.equal(page.nextOffset, 18);
  assert.equal(page.hasMore, true);
  assert.equal(page.sessionId, 'short-rank-session');
});
test('短剧筛选：独立解析筛选选项和内容分页', () => {
  const page = parser.parseShortFilter({ code: 0, data: {
    selector_rows: [{ type: 'genre', row_name: '类型', items: [{ selector_item_id: 'short_play', show_name: '短剧' }] }],
    video_data: [{ series_id: '7700000000000002', title: '筛选结果剧', episode_cnt: 12 }],
    next_offset: 18, has_more: true, session_id: 'filter-session',
  } });
  assert.equal(page.filters[0].options[0].id, 'short_play');
  assert.equal(page.items[0].sourceId, '7700000000000002');
  assert.equal(page.nextOffset, 18);
  assert.equal(page.hasMore, true);
  assert.equal(page.sessionId, 'filter-session');
});

test('搜索提示：读取 data_v1 并去重', () => {
  assert.deepEqual(Array.from(parser.parseSearchCues({ code: 0, data_v1: [
    { text: '热搜甲' }, { text: '热搜乙' }, { text: '热搜甲' }, { text: '' },
  ] })), ['热搜甲', '热搜乙']);
});

test('搜索页热搜：解析 lynx_data 内的猜你想搜和热搜榜', () => {
  const lynx = JSON.stringify([{ video_data: [{ series_id: '7700000000000001', title: '猜你想搜剧' }],
    cell_data: [{ cell_name: '短剧热搜榜', video_data: [{ series_id: '7700000000000002', title: '热搜剧' }] }] }]);
  const parsed = parser.parseHotSearch({ code: 0, data: [{ lynx_data: lynx }] });
  assert.equal(parsed.guesses[0].title, '猜你想搜剧');
  assert.equal(parsed.boards[0].name, '短剧热搜榜');
  assert.equal(parsed.boards[0].items[0].id, '7700000000000002');
});

test('上新日历：解析上线/预告作品、日期和分页', () => {
  const page = parser.parseNewReleases({ code: 0, data: {
    calendar_schema: { default_date: '20261123', date_list: ['20261123', '20261124'] },
    subscribe_items: [
      { is_online: true, item_id: '7700000000000003', name: '已上线剧', cover: 'https://example.com/a.jpg',
        schedule_publish_time: 1795392000, rec_tags: [{ content: '热度高' }] },
      { is_online: false, name: '预告剧', expected_rec_text: '即将上线',
        subscribe_data: { series_id: '7700000000000004', title: '预告剧', episode_cnt: 16 } },
    ],
    next_offset: 20, has_more: true, session_id: 'release-session',
  } });
  assert.equal(page.date, '20261123');
  assert.equal(page.items.length, 2);
  assert.equal(page.items[0].id, '7700000000000003');
  assert.equal(page.items[1].id, '7700000000000004');
  assert.equal(page.hasMore, true);
  assert.equal(page.sessionId, 'release-session');
});

test('演员主页：核对账号 ID、基础资料与关系数据', () => {
  const person = parser.parsePerson({ code: 0, data: { ugc_user: {
    user_id: '7100000000001301',
    base_info: { user_name: '演员甲', description: '演员简介', user_avatar: 'https://example.com/avatar.jpg' },
    user_relation: { fans_num: 12345, recv_digged_count: 67890 },
    user_tag: { sub_title_list: [{ text: '代表作' }] },
    user_expand: { sub_title_list: [{ text: '演员' }] },
  } } }, '7100000000001301');
  assert.equal(person.name, '演员甲');
  assert.equal(person.followers, 12345);
  assert.equal(person.likes, 67890);
  assert.equal(person.tags[0], '代表作');
  assert.equal(person.labels[0], '演员');
});

test('批量详情：按 series_id 映射短剧和分集', () => {
  const result = parser.parseSeriesBatch({ code: 0, data: {
    '7700000000000001': { video_data: {
      series_id_str: '7700000000000001', series_title: '批量剧甲', series_intro: '简介',
      series_cover: 'https://example.com/a.jpg', episode_cnt: 2,
      video_list: [{ vid: '8800000000000001', vid_index: 1, title: '第1集', duration: 60 },
        { vid: '8800000000000002', vid_index: 2, title: '第2集', duration: 61 }],
    } },
  } });
  assert.equal(result.length, 1);
  assert.equal(result[0].seriesId, '7700000000000001');
  assert.equal(result[0].drama.title, '批量剧甲');
  assert.equal(result[0].episodes.length, 2);
  assert.equal(result[0].episodes[1].id, '8800000000000002');
});

test('合集详情：解析 album_data 和季列表', () => {
  const album = parser.parseAlbum({ code: 0, data: { album_data: JSON.stringify({
    album_id_str: '9900000000000001', album_title: '系列合集', season_cnt: 2,
    series_list: [
      { series_id_str: '7700000000000001', series_title: '系列第一季', season_index: 1, episode_cnt: 24 },
      { series_id_str: '7700000000000002', series_title: '系列第二季', season_index: 2, episode_cnt: 30 },
    ],
  }) } }, '9900000000000001');
  assert.equal(album.id, '9900000000000001');
  assert.equal(album.title, '系列合集');
  assert.equal(album.seasonCount, 2);
  assert.equal(album.seasons[1].seriesId, '7700000000000002');
});

test('演员作品：先识别动态作品标签和子标签', () => {
  const tab = parser.parseWorksTab({ code: 0, data: { tabs: [
    { name: '作品', tab_type: 23, sub_tabs: [{ name: '剧作', tab_type: 22 }] },
  ] } });
  assert.equal(tab.tab, 23);
  assert.equal(tab.sub, 22);
});
test('演员作品：解析视频列表和服务端游标', () => {
  const page = parser.parsePersonWorks({ code: 0, data: {
    data_list: [{ video: { video_id: '7700000000000009',
      common: { title: '演员参演作品', intro: '作品简介', cover: 'https://example.com/a.jpg' },
      stat: { hot: 1234, play_cnt: 5678 }, expand: { episode_cnt: 24, sub_title_list: [{ text: '都市' }] },
    } }],
    common_list_info: { cursor: 'next-cursor', has_more: true },
  } });
  assert.equal(page.items[0].id, '7700000000000009');
  assert.equal(page.items[0].title, '演员参演作品');
  assert.equal(page.items[0].episodeCount, 24);
  assert.equal(page.cursor, 'next-cursor');
  assert.equal(page.hasMore, true);
});

test('分类落地页：解析分类信息、筛选规则和书目分页', () => {
  const page = parser.parseCategoryLanding({ code: 0, data: {
    offset: 20, has_more: true,
    category: { id: 12, name: '都市', description: '都市题材', book_num: 300 },
    rule: { sort_by: [{ name: '最新', value: 'new' }], book_status: [{ name: '连载', value: '1' }] },
    book_info: [{ book_id: '7700000000000012', book_name: '分类测试作品',
      author: '作者甲', abstract: '作品简介', thumb_url: 'https://example.com/a.jpg',
      category: '都市', word_number: 120000, score: '9.2' }],
  } });
  assert.equal(page.categoryId, '12');
  assert.equal(page.categoryName, '都市');
  assert.equal(page.filters.length, 2);
  assert.equal(page.items[0].id, '7700000000000012');
  assert.equal(page.items[0].words, 120000);
  assert.equal(page.nextOffset, 20);
  assert.equal(page.hasMore, true);
});

test('弹幕分页：保留服务端游标、时间窗口和总量', () => {
  const page = parser.parseDanmaku({ code: 0, data: {
    data_list: [{ comment: { comment_id: 'comment-1',
      common: { group_id: '8800000000000001', status: '1', content: { text: '测试弹幕' } },
      expand: { offset_time: 12000 },
    } }],
    common_list_info: { cursor: JSON.stringify({ danmaku_count: 321, start_offset_time: 0, end_offset_time: 30000 }), has_more: true },
    extra: { next_query_danmaku_list_time: 30000 },
  } }, '8800000000000001', 0, 60000);
  assert.equal(page.items[0].text, '测试弹幕');
  assert.equal(page.nextMs, 30000);
  assert.equal(page.total, 321);
  assert.equal(page.hasMore, true);
  assert.ok(page.cursor.includes('danmaku_count'));
});

test('弹幕终页：服务端不再返回 next_query_danmaku_list_time 时仍保留终页弹幕', () => {
  const page = parser.parseDanmaku({ code: 0, data: {
    data_list: [{ comment: { comment_id: 'comment-final',
      common: { group_id: '8800000000000001', status: '1', content: { text: '片尾弹幕' } },
      expand: { offset_time: 59000 },
    } }],
    common_list_info: { cursor: '', has_more: false },
    extra: {},
  } }, '8800000000000001', 50000, 60000);
  assert.equal(page.items.length, 1);
  assert.equal(page.items[0].text, '片尾弹幕');
  assert.equal(page.nextMs, 60000);
  assert.equal(page.hasMore, false);
});

test('发现页：按 SDK tab_item 读取频道内容和 cell/change 游标', () => {
  const channel = { responseTab: '16', label: '推荐' };
  const first = parser.parseDiscoverTab({ code: 0, data: { tab_item: [{
    tab_type: 16, has_more: true, session_id: 'discover-session', client_template: 2,
    cell_data: [{ cell_id_str: '7224069876808155173', show_type: 169, cell_data: [
      { video_data: [{ series_id: '7700000000000101', title: '发现页测试剧', episode_cnt: 12 }] },
    ] }],
  }] } }, channel);
  assert.equal(first.items[0].title, '发现页测试剧');
  assert.equal(first.continuation.cellId, '7224069876808155173');
  assert.equal(first.continuation.sessionId, 'discover-session');
  assert.equal(first.continuation.showType, '169');
  assert.equal(first.continuation.clientTemplate, '2');
  const firstQuery = parser.discoverCellChangeQuery({ ...first.continuation, offset: 0 });
  assert.equal(firstQuery.client_template, '2');
  assert.equal(firstQuery.offset, '0');
  const next = parser.parseDiscoverCellChange({ code: 0, data: {
    has_more: true, next_offset: 20, session_id: 'discover-session-2',
    cell_view: { cell_data: [{ video_data: [{ series_id: '7700000000000102', title: '发现下一页剧' }] }] },
  } }, channel, first.continuation);
  assert.equal(next.items[0].title, '发现下一页剧');
  assert.equal(next.cursor.offset, 20);
  assert.equal(next.cursor.sessionId, 'discover-session-2');
});

test('发现频道：覆盖 SDK 已公开的全部频道映射', () => {
  const expected = [
    ['', '-1', '16', '7'], ['找剧', '8', '8', '0'], ['首页真人剧', '38', '38', '0'],
    ['首页漫剧', '32', '32', '0'], ['真人剧', '39', '39', '7'], ['漫剧', '36', '36', '7'],
    ['电影', '14', '14', '0'], ['听书', '5', '5', '0'], ['小说', '2', '2', '0'],
    ['社区', '33', '33', '10'], ['漫画', '9', '9', '0'], ['大视听', '19', '19', '0'],
    ['经典', '11', '11', '0'], ['知识', '12', '12', '0'],
  ];
  for (const [name, requestTab, responseTab, bottomTab] of expected) {
    const channel = parser.discoverChannel(name);
    assert.deepEqual([channel.requestTab, channel.responseTab, channel.bottomTab],
      [requestTab, responseTab, bottomTab], name || '推荐');
  }
  assert.throws(() => parser.discoverChannel('ai_series'), /暂不支持/);
});

test('分类首页：按 SDK category_tab_config 解析全部/男生/女生标签', () => {
  const page = parser.parseCategoryFront({ code: 0, data: { category_tab_config: {
    default_tab: 8, tab_name_list: ['全部', '男生', '女生'], tab_type_list: [8, 1, 0],
  } } });
  assert.deepEqual(Array.from(page.tabs, x => [x.name, x.value]),
    [['全部', '8'], ['男生', '1'], ['女生', '0']]);
  assert.equal(page.defaultTab, 8);
  assert.throws(() => parser.parseCategoryFront({ code: 0, data: {} }), /未返回受众标签/);
});

test('短剧详情：保留每集真实 duration 秒并转换毫秒', () => {
  const detail = parser.parseAppDetail({ code: 0, data: { video_data: {
    series_id_str: '7700000000000101', series_title: '时长测试剧', episode_cnt: 2,
    video_list: [
      { vid: '8800000000000101', vid_index: 1, duration: 135 },
      { vid: '8800000000000102', vid_index: 2, duration: 246, vertical: true },
    ],
  } } }, '7700000000000101');
  assert.equal(detail.chapters[0].durationMs, 136000);
  assert.equal(detail.chapters[1].durationMs, 247000);
  assert.equal(detail.chapters[1].vertical, true);
});

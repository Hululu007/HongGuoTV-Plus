const fs = require('node:fs');
const vm = require('node:vm');
const test = require('node:test');
const assert = require('node:assert/strict');
const source = fs.readFileSync('hongguo.js', 'utf8') + '\nmodule.exports.__test = { parseActorRankResponse, parseActorWorksResponse };';
const sandbox = { module: { exports: {} }, exports: {}, host: { source: 'hongguo', dramaId: id => 'hongguo:' + id, hexDecode: value => Uint8Array.from(value.match(/../g), byte => parseInt(byte, 16)) } };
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

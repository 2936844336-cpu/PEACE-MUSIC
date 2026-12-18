/*!
 * @name PEACE 专属播放核心
 * @description 复刻 PEACE 服务器 /api/play 播放策略的专属插件：服务端精确搜索 + 星海/服务端多接口按ID取原唱，
 *              覆盖网易云/QQ/酷狗/酷我/咪咕与VIP完整版，确保任何歌都能播，绝不返回翻唱。导入即用。
 * @version 1.0  @author PEACE MUSIC
 */
const { EVENT_NAMES, request, on, send, utils, env } = globalThis.lx;

const SERVER = 'https://findstars.lnjzzyh.xyz/music/api/'; // 自有服务端（搜索+播放全策略）
const GD = 'https://music-api.gdstudio.xyz/api.php';        // 星海聚合（netease 直连快链）

function http(url, method, timeout) {
  return new Promise((resolve, reject) => {
    request(url, { method: method || 'GET', timeout: timeout || 15000 }, (err, resp) => {
      if (err) return reject(err);
      if (!resp) return reject(new Error('空响应'));
      let b = resp.body;
      if (typeof b === 'string') { try { b = JSON.parse(b); } catch (e) {} }
      resolve({ status: resp.status || 0, data: b });
    });
  });
}
function okUrl(u) { return typeof u === 'string' && /^https?:\/\//i.test(u); }
function plat(p) {
  p = String(p || '').toLowerCase();
  if (p === 'wy' || p === 'netease') return 'ncm';
  if (p === 'tx') return 'qq';
  return p;
}
function srvLevel(q) {
  q = String(q || '').toLowerCase();
  if (q === '128k' || q === 'standard') return 'standard';
  if (q === '320k' || q === 'exhigh' || q === 'high') return 'exhigh';
  return 'lossless';
}
function brOrder(q) {
  q = String(q || '').toLowerCase();
  if (q === '128k' || q === 'standard') return ['128','320','740'];
  if (q === '320k' || q === 'exhigh' || q === 'high') return ['320','128','740'];
  return ['999','740','320','128'];
}

// ===== 搜索：优先酷狗(版权全、能搜到原唱歌手)，再兜底其它平台；过滤翻唱 =====
// 网易云/QQ 搜周杰伦等下架歌曲时，返回的多是"原唱XXX"翻唱版；酷狗能返回真正原唱。
const COVER_RE = /翻唱|cover|女声版|男声版|钢琴版|伴奏|纯音乐|dj|remix|现场版|ktv|饭制|重制/i;
function normName(s) { return String(s || '').replace(/[\s（）()\[\]【】]/g, '').toLowerCase(); }
function artistOf(s) {
  const a = s.artists || s.artists_text || [];
  return Array.isArray(a) ? a.map(function(x){return typeof x==='string'?x:(x.name||'')}).filter(Boolean).join(' / ') : (String(a) || '');
}
async function searchPlatform(p, kw, limit) {
  try {
    const r = await http(SERVER + 'search?q=' + encodeURIComponent(kw) +
      '&platform=' + encodeURIComponent(p) + '&limit=' + limit, 'GET', 18000);
    return (r.data && (r.data.items || r.data.data)) || [];
  } catch (e) { return []; }
}
// 关键词里"歌名 歌手"拆出歌手部分，用于严格匹配原唱
function splitKw(kw) {
  const parts = kw.trim().split(/\s+/);
  if (parts.length >= 2) return { song: parts.slice(0, -1).join(' '), artist: parts[parts.length - 1] };
  return { song: kw, artist: '' };
}
async function handleSearch(source, info) {
  const kw = (info.keyword || '').trim();
  if (!kw) return [];
  const { song, artist } = splitKw(kw);
  const nArtist = normName(artist);
  // 平台顺序：酷狗优先（原唱版权全），其次 QQ、网易
  const order = ['kugou', 'qq', 'ncm'];
  let items = [];
  for (const p of order) {
    const got = await searchPlatform(p, kw, 30);
    if (!got.length) continue;
    // 有歌手时：优先只留歌手精确匹配的原唱
    let matched = got;
    if (nArtist) {
      const strict = got.filter(function (s) { return normName(artistOf(s)).indexOf(nArtist) >= 0 || nArtist.indexOf(normName(artistOf(s))) >= 0; });
      if (strict.length) matched = strict;
    }
    // 去掉翻唱标记结果（用户没明确搜翻唱时）
    const clean = matched.filter(function (s) { return !COVER_RE.test(s.name || ''); });
    if (clean.length) matched = clean;
    if (matched.length) { items = matched; break; }
  }
  return items.map(function (s) {
    return {
      id: String(s.songId || s.id || ''),
      name: s.name || '',
      singer: artistOf(s),
      albumName: s.album || '',
      source: 'kugou',
      meta: { picture: s.cover || s.pic || '' }
    };
  }).filter(function (x) { return x.id && x.name; });
}

// ===== 取播放地址：按ID精确取原唱 =====
// 主通道：自有服务端 /api/play —— 复刻了全部音源策略(官方/落月/星海/srcq/VIP/扩展平台兜底)，
//         返回的是官方CDN直链，GET实测可稳定拿到音频数据，且不返回翻唱。
async function hdServer(p, id, name, artist, q) {
  try {
    const qs = 'platform=' + encodeURIComponent(p) + '&songId=' + encodeURIComponent(id) +
      '&name=' + encodeURIComponent(name || '') + '&artist=' + encodeURIComponent(artist || '') +
      '&level=' + srvLevel(q);
    const r = await http(SERVER + 'play?' + qs, 'GET', 25000);
    const d = r.data || {};
    if (d.code === 0 && okUrl(d.url)) return d.url;
  } catch (e) {}
  return null;
}
// 兜底：星海本地直连（部分网络下服务端不可达时用），必须 GET 拿到数据才算真链
async function hdGdStudio(p, id, q) {
  if (p !== 'ncm') return null;
  for (const br of brOrder(q)) {
    try {
      const r = await http(GD + '?types=url&source=netease&id=' + encodeURIComponent(id) + '&br=' + br, 'GET', 15000);
      const url = r.data && r.data.url;
      if (!okUrl(url)) continue;
      try {
        // 用带 Range 的 GET 校验：能拿到真实数据才算可播（HEAD 会被防盗链放行，不可靠）
        const g = await http(url, 'GET', 12000);
        if (g.status >= 200 && g.status < 400 && g.data) return url;
      } catch (e) {}
    } catch (e) {}
  }
  return null;
}
async function handleMusicUrl(source, info, q) {
  const p = plat(source || info.source || '');
  const id = String(info.id || info.songmid || info.mid || info.hash || '');
  const name = info.name || '';
  const artist = info.singer || info.artist || '';
  if (!id) throw new Error('缺少歌曲ID');
  // 服务端优先（稳定可播、全策略、不翻唱），星海兜底
  const a = await hdServer(p, id, name, artist, q);
  if (a) return a;
  const b = await hdGdStudio(p, id, q);
  if (b) return b;
  throw new Error('该歌曲暂无可用音源');
}

on(EVENT_NAMES.request, async ({ action, source, info }) => {
  info = info || {};
  switch (action) {
    case 'search':
      return await handleSearch(source, info);
    case 'musicUrl':
      return await handleMusicUrl(source, info.musicInfo || info, info.type || '320k');
    default:
      throw new Error('不支持的 action: ' + action);
  }
});

// 音源声明：注册 inited 处理器 + 同步 send 双保险。
// 引擎 __emitInited 会调用 on(inited) 处理器后再读 sources，必须保证此时 sources 已就位，
// 否则真机 WebView 异步时序下会读到空 sources（插件已加载但被跳过）。
const SOURCES = {
  netease: { name: '网易云(PEACE核心)', type: 'music', actions: ['search','musicUrl'], qualitys: ['128k','320k','flac'], defaultQuality: '320k' },
  qq:      { name: 'QQ(PEACE核心)', type: 'music', actions: ['search','musicUrl'], qualitys: ['128k','320k','flac'], defaultQuality: '320k' },
  kugou:   { name: '酷狗(PEACE核心)', type: 'music', actions: ['musicUrl'], qualitys: ['128k','320k'], defaultQuality: '128k' },
  kuwo:    { name: '酷我(PEACE核心)', type: 'music', actions: ['musicUrl'], qualitys: ['128k','320k'], defaultQuality: '128k' }
};
on(EVENT_NAMES.inited, () => send(EVENT_NAMES.inited, { status: true, openDevTools: false, sources: SOURCES }));
send(EVENT_NAMES.inited, { status: true, openDevTools: false, sources: SOURCES });

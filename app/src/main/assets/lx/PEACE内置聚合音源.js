/*!
 * @name PEACE 内置聚合音源
 * @description 把服务端云端音源链搬到本地：按歌曲ID精确取各平台原唱地址，支持VIP完整版，不返回翻唱。
 *              星海 gdstudio(netease) 为主，逐档降级 + HEAD 校验；与 App 内置解析逻辑等价。
 * @version 1.0
 */
const { EVENT_NAMES, request, on, send, env } = globalThis.lx;

// 星海聚合（服务端 gdstudio.js 同款）
const GD = 'https://music-api.gdstudio.xyz/api.php';

function http(url) {
  return new Promise((resolve, reject) => {
    request(url, { method: 'GET', timeout: 15000 }, (err, resp) => {
      if (err) return reject(err);
      try {
        resolve(typeof resp.body === 'string' ? JSON.parse(resp.body) : resp.body);
      } catch (e) { reject(e); }
    });
  });
}
function headOk(url) {
  return new Promise((resolve) => {
    request(url, { method: 'HEAD', timeout: 12000 }, (err, resp) => {
      if (err) return resolve(false);
      const s = (resp && resp.status) || 0;
      resolve(s >= 200 && s < 300);
    });
  });
}

// 档位 -> 星海 br 顺序（求无损时从母带逐档降级）
function brOrder(q) {
  q = String(q || '').toLowerCase();
  if (q === '128k' || q === 'standard') return ['128', '320'];
  if (q === '320k' || q === 'exhigh' || q === 'high') return ['320', '128'];
  return ['999', '740', '320', '128']; // lossless/hires/flac 等
}

// 网易云：按 songId 走星海 netease，逐档取真链
async function neteaseUrl(info, quality) {
  const id = info.songmid || info.id;
  if (!id) throw new Error('缺少歌曲ID');
  for (const br of brOrder(quality)) {
    try {
      const j = await http(GD + '?types=url&source=netease&id=' + encodeURIComponent(id) + '&br=' + br);
      const url = j && j.url;
      if (!url || !/^https?:\/\//i.test(url)) continue;
      if (await headOk(url)) return url; // HEAD 通过才是真链
    } catch (e) { /* 换下一档 */ }
  }
  throw new Error('该曲目暂无可用音源');
}

on(EVENT_NAMES.request, async ({ action, source, info }) => {
  info = info || {};
  if (action === 'musicUrl') {
    const q = info.type || '320k';
    const mi = info.musicInfo || info;
    const plat = String(source || mi.source || '').toLowerCase();
    if (plat === 'wy' || plat === 'netease' || plat === 'ncm') {
      return await neteaseUrl(mi, q);
    }
    // 其他平台交还给 App 内置解析/其它插件，这里不强凑（避免翻唱）
    throw new Error('本插件仅聚合网易云源');
  }
  if (action === 'search') {
    // 星海不提供搜索；按 ID 精确取址是本插件核心，搜索交由其它插件/云端
    return [];
  }
  throw new Error('不支持的 action: ' + action);
});

send(EVENT_NAMES.inited, {
  openDevTools: false,
  sources: {
    netease: {
      name: '网易云(内置聚合)', type: 'music',
      actions: ['musicUrl'],
      qualitys: ['128k', '320k', 'flac'], defaultQuality: '320k'
    }
  }
});

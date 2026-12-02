import { createServer } from 'node:http';
import { readFile } from 'node:fs/promises';
import { InputError } from './model.js';
import { checkAndPublish, healthRecord, normalizeSources, testSource } from './catalog.js';
import { addonManifest, addonMatch, addonRequest, matchMedia } from './addon.js';
import { subtitleHints } from './subtitles/match.js';
import { lanSetupPage } from './lan.js';
import { searchSubtitles, subtitleServiceStatus } from './subtitles/services.js';

function json(res, code, body) {
  res.writeHead(code, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' });
  res.end(JSON.stringify(body));
}

function serve(handler) {
  return createServer(async (req, res) => {
    res.setHeader('X-Content-Type-Options', 'nosniff');
    try { await handler(req, res); }
    catch (error) {
      if (error instanceof InputError || error instanceof URIError) return json(res, 400, { error: error.message });
      if (!res.headersSent) json(res, 500, { error: 'İşlem tamamlanamadı.' });
      else res.destroy();
    }
  });
}

const assetType = { js: 'text/javascript; charset=utf-8', css: 'text/css; charset=utf-8', html: 'text/html; charset=utf-8' };

function send(res, type, body) {
  res.writeHead(200, { 'Content-Type': type, 'Content-Length': Buffer.byteLength(body), 'Cache-Control': 'no-cache' });
  res.end(body);
}

async function input(req) {
  if (!/^application\/json(?:;|$)/i.test(req.headers['content-type'] || '')) throw new InputError('JSON isteği gerekli.');
  let size = 0;
  const chunks = [];
  for await (const chunk of req.iterator({ destroyOnReturn: false })) {
    size += chunk.length;
    if (size > 8192) {
      req.resume();
      throw new InputError('İstek çok büyük.');
    }
    chunks.push(chunk);
  }
  try { return JSON.parse(Buffer.concat(chunks).toString('utf8')); }
  catch { throw new InputError('JSON okunamadı.'); }
}

function overview(state, env) {
  return {
    sources: state.sources, health: state.health, refreshedAt: state.refreshedAt,
    videos: state.catalog.videos.length, subtitles: state.catalog.subtitles.length,
    services: subtitleServiceStatus(env)
  };
}

export function createAdminServer({ state, env, origins, request, fetcher, gateway, adapters, lanBaseUrl }) {
  return serve(async (req, res) => {
    const port = req.socket.localPort;
    const host = req.headers.host;
    const trustedHost = host === '127.0.0.1:' + port || host === 'localhost:' + port;
    if (!trustedHost || (req.headers.origin && req.headers.origin !== 'http://' + host)) {
      return json(res, 403, { error: 'Yönetim paneli yerel bağlantı gerektirir.' });
    }
    const url = new URL(req.url, 'http://localhost');
    const path = url.pathname;
    const method = req.method;
    if (method !== 'GET' && req.headers['x-nuviotrlns-admin'] !== '1') {
      return json(res, 403, { error: 'Yönetim isteği doğrulanamadı.' });
    }
    if (method === 'GET' && path === '/addon-kurulum') {
      const page = lanSetupPage(lanBaseUrl?.(), gateway?.prefix);
      res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store',
        'Content-Security-Policy': "default-src 'none'; img-src data:; frame-ancestors 'none'; base-uri 'none'",
        'Cross-Origin-Resource-Policy': 'same-origin', 'Referrer-Policy': 'no-referrer' });
      return res.end(page);
    }
    if (method === 'GET' && path === '/api/state') {
      return json(res, 200, { ...overview(state.read(), env), onlineHealth: gateway?.health(), lanSetup: !!lanBaseUrl?.() });
    }
    if (method === 'GET' && path === '/api/export') {
      res.setHeader('Content-Disposition', 'attachment; filename="public-sources.json"');
      return json(res, 200, state.read().sources.filter(source => !source.authEnv));
    }
    if (method === 'POST' && path === '/api/refresh') {
      const { next, ok } = await checkAndPublish(state, origins, request);
      return json(res, 200, { ...overview(next, env), ok });
    }
    if (method === 'POST' && path === '/api/sources/preview') {
      const [source] = normalizeSources([await input(req)], origins);
      const { items, ...result } = await testSource(source, origins, request, { env });
      return json(res, 200, { ...result, count: items?.length ?? 0 });
    }
    const sourcePath = /^\/api\/sources\/([a-z0-9-]{1,64})(\/test)?$/.exec(path);
    if (method === 'POST' && sourcePath?.[2]) {
      let result;
      const next = await state.change(async current => {
        const source = current.sources.find(item => item.id === sourcePath[1]);
        if (!source) throw new InputError('Kaynak bulunamadı.');
        const [validated] = normalizeSources([source], origins);
        result = healthRecord(await testSource(validated, origins, request, { env }), current.health[source.id]);
        return { ...current, health: { ...current.health, [source.id]: result } };
      });
      return json(res, 200, { ...overview(next, env), result });
    }
    if ((method === 'POST' && path === '/api/sources') || (sourcePath && !sourcePath[2] && ['PUT', 'DELETE'].includes(method))) {
      const value = method === 'DELETE' ? null : await input(req);
      const next = await state.change(current => {
        const sources = [...current.sources];
        const id = sourcePath?.[1] ?? value?.id;
        const index = sources.findIndex(item => item.id === id);
        if (method === 'POST') sources.push(value);
        else {
          if (index < 0) throw new InputError('Kaynak bulunamadı.');
          if (method === 'DELETE') sources.splice(index, 1);
          else sources[index] = { ...value, id };
        }
        const health = { ...current.health };
        delete health[id];
        return { ...current, sources: normalizeSources(sources, origins), health };
      });
      return json(res, 200, overview(next, env));
    }
    const service = /^\/api\/subtitle-search\/([a-z]+)$/.exec(path);
    if (method === 'POST' && service) {
      let results;
      try { results = await searchSubtitles(service[1], url.searchParams, env, fetcher, adapters); }
      catch (error) {
        if (error instanceof InputError) throw error;
        return json(res, 502, { error: 'Altyazı servisine ulaşılamadı veya servis isteği reddetti.' });
      }
      return results === null ? json(res, 409, { error: 'Altyazı servisi yapılandırılmamış.' }) : json(res, 200, { results });
    }
    const asset = /^\/assets\/([\w-]+\.(js|css))$/.exec(path);
    if (method === 'GET' && (path === '/' || asset)) {
      res.setHeader('Content-Security-Policy', "default-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'");
      const file = asset ? 'dist/assets/' + asset[1] : 'dist/index.html';
      try { return send(res, assetType[asset?.[2] || 'html'], await readFile(file)); }
      catch (error) { if (error.code === 'ENOENT') return json(res, 503, { error: 'Önce npm run build çalıştırın.' }); throw error; }
    }
    return json(res, 404, { error: 'Sayfa bulunamadı.' });
  });
}

export function createPublicServer({ state, manifest, tvManifest, providers, baseUrl, gateway, lan }) {
  const clientProviders = new Map([...providers].map(([path, code]) => [path, code.replace(
    "'https://raw.githubusercontent.com/lonesnkh/NuvioTRlns/main/catalog.json'",
    () => JSON.stringify(baseUrl + '/catalog.json')
  )]));
  return serve(async (req, res) => {
    res.setHeader('Access-Control-Allow-Origin', '*');
    if (!['GET', 'HEAD'].includes(req.method)) return json(res, 405, { error: 'Yalnızca GET ve HEAD desteklenir.' });
    const url = new URL(req.url, 'http://localhost');
    if (lan && !lan.allows(req.socket.remoteAddress)) return json(res, 403, { error: 'Yerel ağ erişimi gerekli.' });
    const privatePath = gateway?.identify(url.pathname);
    if (lan && !(privatePath === '/addon/manifest.json' ||
        privatePath?.startsWith('/addon/subtitles/') || privatePath?.startsWith('/addon/file/'))) {
      return json(res, 404, { error: 'Sayfa bulunamadı.' });
    }
    const path = privatePath ?? url.pathname;
    if (privatePath) res.setHeader('Referrer-Policy', 'no-referrer');
    const file = privatePath && /^\/addon\/file\/([a-f0-9-]{36})\.(srt|vtt|ass|ssa)$/.exec(path);
    if (file) {
      const type = gateway.fileType(file[1], file[2]);
      if (!type) return json(res, 404, { error: 'Altyazı bulunamadı.' });
      if (req.method === 'HEAD') {
        res.writeHead(200, { 'Content-Type': type, 'Cache-Control': 'private, no-store' });
        return res.end();
      }
      const track = await gateway.download(file[1]);
      if (!track) return json(res, 404, { error: 'Altyazı bulunamadı.' });
      res.writeHead(200, { 'Content-Type': track.type, 'Cache-Control': 'private, no-store' });
      return res.end(track.content);
    }
    const { catalog } = state.read();
    if (path === '/healthz' && !privatePath) return json(res, 200, { status: 'ok' });
    if (path === '/catalog.json') return json(res, 200, catalog);
    if (path === '/manifest.json') return json(res, 200, manifest);
    if (path === '/tv/manifest.json') return json(res, 200, tvManifest);
    if (clientProviders.has(path)) return send(res, assetType.js, clientProviders.get(path));
    if (path === '/addon/manifest.json') return json(res, 200, lan
      ? { ...addonManifest, id: addonManifest.id + '.lan', name: 'NuvioTRlns · Türkçe altyazı', resources: ['subtitles'] }
      : addonManifest);
    let result = addonMatch(path, catalog, url.searchParams.get('dil'));
    const route = privatePath && req.method === 'GET' && addonRequest(path);
    if (route?.resource === 'subtitles' && route.key) {
      const candidates = [...catalog.videos, ...catalog.subtitles].filter(item => matchMedia(item, route.key));
      const hints = subtitleHints(route.extras);
      const item = candidates.find(item => (hints.hash && hints.hash === item.videoHash) ||
        (hints.filename && hints.filename === item.filename)) ?? (candidates.length === 1 ? candidates[0] : null);
      const known = candidates[0];
      const media = { ...route.key, ...(known ? { imdbId: known.imdbId ?? route.key.imdbId, tmdbId: known.tmdbId } : {}) };
      const playbackHints = subtitleHints(route.extras, item);
      result = addonMatch(path, catalog, url.searchParams.get('dil'), playbackHints);
      const online = await gateway.search(media, playbackHints, baseUrl);
      const hasAutomatic = online[0]?.id.startsWith('auto-');
      const tracks = hasAutomatic
        ? [online[0], ...result.subtitles, ...online.slice(1)]
        : [...result.subtitles, ...online];
      result.subtitles = [...new Map(tracks.map(track => [track.url, track])).values()];
    }
    return result ? json(res, 200, result) : json(res, 404, { error: 'Sayfa bulunamadı.' });
  });
}

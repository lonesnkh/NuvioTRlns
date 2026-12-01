import { createServer } from 'node:http';
import { readFile } from 'node:fs/promises';
import { InputError } from './model.js';
import { checkAndPublish, normalizeSources, testSource } from './catalog.js';
import { addonManifest, addonMatch } from './addon.js';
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

export function createAdminServer({ state, env, origins, request, fetcher }) {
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
    if (method === 'GET' && path === '/api/state') return json(res, 200, overview(state.read(), env));
    if (method === 'GET' && path === '/api/export') {
      res.setHeader('Content-Disposition', 'attachment; filename="public-sources.json"');
      return json(res, 200, state.read().sources);
    }
    if (method === 'POST' && path === '/api/refresh') {
      const { next, ok } = await checkAndPublish(state, origins, request);
      return json(res, 200, { ...overview(next, env), ok });
    }
    const sourcePath = /^\/api\/sources\/([a-z0-9-]{1,64})(\/test)?$/.exec(path);
    if (method === 'POST' && sourcePath?.[2]) {
      let result;
      const next = await state.change(async current => {
        const source = current.sources.find(item => item.id === sourcePath[1]);
        if (!source) throw new InputError('Kaynak bulunamadı.');
        const [validated] = normalizeSources([source], origins);
        const { status, detail } = await testSource(validated, origins, request);
        result = { status, detail, checkedAt: new Date().toISOString() };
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
      try { results = await searchSubtitles(service[1], url.searchParams, env, fetcher); }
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

export function createPublicServer({ state, manifest, tvManifest, providers, baseUrl }) {
  const clientProviders = new Map([...providers].map(([path, code]) => [path, code.replace(
    "'https://raw.githubusercontent.com/lonesnkh/NuvioTRlns/main/catalog.json'",
    () => JSON.stringify(baseUrl + '/catalog.json')
  )]));
  return serve((req, res) => {
    res.setHeader('Access-Control-Allow-Origin', '*');
    if (!['GET', 'HEAD'].includes(req.method)) return json(res, 405, { error: 'Yalnızca GET ve HEAD desteklenir.' });
    const url = new URL(req.url, 'http://localhost');
    const path = url.pathname;
    const { catalog } = state.read();
    if (path === '/catalog.json') return json(res, 200, catalog);
    if (path === '/manifest.json') return json(res, 200, manifest);
    if (path === '/tv/manifest.json') return json(res, 200, tvManifest);
    if (clientProviders.has(path)) return send(res, assetType.js, clientProviders.get(path));
    if (path === '/addon/manifest.json') return json(res, 200, addonManifest);
    const result = addonMatch(path, catalog, url.searchParams.get('dil'));
    return result ? json(res, 200, result) : json(res, 404, { error: 'Sayfa bulunamadı.' });
  });
}

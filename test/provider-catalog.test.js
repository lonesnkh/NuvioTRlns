import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { runInNewContext } from 'node:vm';
import { createWorker } from '../worker/index.js';
import { familyCatalogRequest, familyCatalogResponse } from '../worker/family-catalog.js';
import { providerConfig, queryProvider } from '../worker/video-providers.js';
import bundledNative from '../worker/native-provider-source.json' with { type: 'json' };
import presets from '../config/addon-presets.json' with { type: 'json' };

const root = 'https://edge-fixture.test-account.workers.dev';
const api = 'https://owner.example.org';
const nativePath = '/native/v1/';
const nativeSource = readFileSync(new URL('../plugins/v1/dynamic.js', import.meta.url), 'utf8').replace(/\r\n/g, '\n');
const descriptor = { id: 'owner', name: 'Hak sahibi', adapter: 'json', url: api + '/api',
  origins: [api], rightsConfirmed: true };
const movie = { type: 'movie', tmdbId: 10378, imdbId: 'tt1254207' };

function fixture(providers = [], includeSample = false) {
  const cache = new Map();
  let providerRequests = 0;
  const env = {
    CLOUDFLARE_WORKER_URL: root, SUPABASE_URL: 'https://fixture.supabase.co', SUPABASE_PUBLISHABLE_KEY: 'fixture',
    VIDEO_FEED_CONFIG: JSON.stringify({ schema: 1, includeSample, feeds: [] }),
    VIDEO_QUERY_CONFIG: JSON.stringify({ schema: 1, providers }), TMDB_READ_TOKEN: 'fixture'
  };
  const link = '/p/' + 'b'.repeat(43) + '/addon';
  const worker = createWorker({
    state: () => ({ claim: async () => true, get: async key => cache.get(key),
      put: async (key, value) => cache.set(key, value) }),
    fetcher: async (value, options) => {
      const url = new URL(value);
      if (options?.method === 'HEAD') return new Response(null, { headers: { 'Content-Type': 'video/mp4' } });
      if (url.hostname === 'fixture.supabase.co') {
        return Response.json(JSON.parse(options.body).sha256 ===
          createHash('sha256').update('b'.repeat(43)).digest('hex') ? '00000000-0000-4000-8000-000000000001' : null);
      }
      if (url.hostname === 'api.themoviedb.org') {
        if (url.pathname.endsWith('/external_ids')) return Response.json({ imdb_id: movie.imdbId });
        if (url.pathname.endsWith('/find/' + movie.imdbId)) return Response.json({ movie_results: [{ id: movie.tmdbId }] });
      }
      if (url.origin === api) {
        providerRequests++;
        assert.equal(options.redirect, 'manual');
        if (url.pathname === '/failed') return new Response(null, { status: 503 });
        assert.equal(url.searchParams.get('imdbId'), movie.imdbId);
        return Response.json({ schema: 1, rightsConfirmed: true, items: [
          { ...movie, title: 'Demo', quality: '1080p', url: api + '/label.mp4' },
          { ...movie, title: 'Demo duplicate', quality: '720p', url: api + '/label.mp4' }
        ] });
      }
      assert.fail('Unattached fixture route');
    }
  });
  return { link, providerRequests: () => providerRequests,
    configure: providers => { env.VIDEO_QUERY_CONFIG = JSON.stringify({ schema: 1, providers }); },
    request: path => worker.fetch(new Request(root + path), env) };
}

test('private searchable catalog lists the approved sample once and links to its stream', async () => {
  const { request, link } = fixture([], true);
  const manifest = await (await request(link + '/manifest.json')).json();
  assert.ok(manifest.resources.includes('subtitles'));
  assert.ok(manifest.catalogs[0].extra.some(extra => extra.name === 'search'));
  const path = '/catalog/movie/nuviotrlns-approved/search=Big%20Buck%20Bunny.json';
  assert.equal((await request('/addon' + path)).status, 404);
  assert.equal((await request(link.replace('bbb', 'ccc') + path)).status, 404);
  assert.deepEqual(await (await request(link + path)).json(),
    { metas: [{ id: movie.imdbId, type: 'movie', name: 'Big Buck Bunny' }] });
  assert.deepEqual(await (await request(link + '/meta/movie/' + movie.imdbId + '.json')).json(),
    { meta: { id: movie.imdbId, type: 'movie', name: 'Big Buck Bunny' } });
  const hit = await (await request(link + '/stream/movie/' + movie.imdbId + '.json')).json();
  assert.ok(hit.streams.some(stream => stream.url.includes('mux.dev')));
  assert.ok(hit.streams.every(stream => !stream.url.startsWith(root)));
});

test('catalog match accepts Turkish aliases and retains exact series episode IDs', () => {
  const row = { type: 'tv', imdbId: 'tt1234567', season: 2, episode: 3, title: 'Original',
    catalogAliases: ['Türkçe Başlık'], catalogDescription: 'Dizi açıklaması' };
  const query = familyCatalogRequest('/addon/catalog/series/nuviotrlns-approved/search=turkce%20baslik.json');
  assert.equal(familyCatalogResponse([row, row], query).metas[0].name, 'Original');
  const meta = familyCatalogResponse([row, row], { resource: 'meta', type: 'series', id: row.imdbId }).meta;
  assert.deepEqual(meta.videos, [{ id: 'tt1234567:2:3', season: 2, episode: 3, title: '2. Sezon · 3. Bölüm' }]);
  assert.equal(meta.description, 'Dizi açıklaması');
});

test('dynamic resolutions are cached, deduplicated and survive a failed provider without publishing private sources', async () => {
  const providers = [descriptor, { ...descriptor, id: 'failed', url: api + '/failed' }];
  const { request, link, providerRequests } = fixture(providers);
  const route = '/stream/movie/' + movie.imdbId + '.json';
  assert.equal((await request('/provider/v1' + route)).status, 404);
  assert.equal((await (await request(link + route)).json()).streams.length, 1);
  assert.equal((await (await request(link + route)).json()).streams[0].url, api + '/label.mp4');
  assert.equal(providerRequests(), 2);
  const open = fixture([{ ...descriptor, public: true }]);
  const result = await (await open.request('/provider/v1/stream/movie/tmdb%3A10378.json')).json();
  assert.equal(result.streams[0].url, api + '/label.mp4');
});

test('Stremio adapter asks for the exact episode and drops P2P, proxy headers and other origins', async () => {
  const source = providerConfig({ schema: 1, providers: [
    { ...descriptor, adapter: 'stremio', url: api + '/addon/manifest.json' }
  ] })[0];
  const episode = { ...movie, type: 'tv', season: 3, episode: 4 };
  const rows = await queryProvider(source, episode, async (url, options) => {
    if (url === source.url) return Response.json({ types: ['series'],
      resources: [{ name: 'stream', types: ['series'], idPrefixes: ['tt'] }] });
    assert.equal(url, api + '/addon/stream/series/tt1254207:3:4.json');
    assert.equal(options.redirect, 'manual');
    return Response.json({ streams: [
      { url: api + '/s3e4.m3u8', title: '1080p' },
      { url: api + '/bad.mp4', infoHash: 'test' },
      { url: api + '/proxy.mp4', behaviorHints: { proxyHeaders: { request: {} } } },
      { url: 'https://another.example.org/bad.mp4' }
    ] });
  });
  assert.deepEqual(rows.map(row => [row.season, row.episode, row.quality]), [[3, 4, '1080p']]);
  assert.deepEqual(await queryProvider(source, episode, url => {
    assert.equal(url, source.url);
    return Response.json({ types: ['series'], resources: [{ name: 'stream', idPrefixes: ['kitsu'] }] });
  }), []);
  await assert.rejects(queryProvider(source, episode, () => new Response(null, { status: 302 })));
  assert.throws(() => providerConfig({ schema: 1, providers: [{ ...descriptor, rightsConfirmed: false }] }));
});

test('only the first-party native repository is eligible for automatic setup', () => {
  assert.equal(presets.familyNative, '/native/v1/manifest.json');
  assert.deepEqual(presets.references.map(row => row.id), ['nuviotr', 'turkish-nuvio', 'izlelan', 'cvnflix', 'mooncrown']);
  assert.ok(presets.references.every(row => row.autoInstall === false && new URL(row.url).protocol === 'https:'));
});

test('the same family link gains and loses an authorized provider with central configuration', async () => {
  const { request, link, providerRequests, configure } = fixture();
  const route = '/stream/movie/' + movie.imdbId + '/audioLanguage=tr.json';
  const read = async () => (await (await request(link + route)).json()).streams;
  assert.deepEqual(await read(), []);
  configure([descriptor]);
  assert.equal((await read())[0].url, api + '/label.mp4');
  assert.deepEqual(await read(), await read());
  assert.equal(providerRequests(), 1);
  assert.equal((await request('/provider/v1' + route)).status, 404);
  configure([{ ...descriptor, rightsConfirmed: false }]);
  assert.deepEqual(await read(), []);
  assert.equal(providerRequests(), 1);
});

test('CommonJS plugin release checksum and dynamic protocol match the repository', async () => {
  const file = name => readFileSync(new URL('../plugins/v1/' + name, import.meta.url), 'utf8');
  const source = file('dynamic.js');
  const release = JSON.parse(file('release.json'));
  const manifest = JSON.parse(file('manifest.json'));
  assert.equal(release.version, manifest.scrapers[0].version);
  assert.equal(createHash('sha256').update(source.replace(/\r\n/g, '\n')).digest('hex'), release.sha256);
  const urls = [];
  const module = { exports: {} };
  runInNewContext(source, { module, fetch: async url => {
    urls.push(url);
    return Response.json(url.endsWith('runtime.json') ? { schema: 1, origin: root } : { streams: [
      { url: api + '/ready.mpd', name: 'Approved' }, { url: 'magnet:?xt=urn:btih:123' }
    ] });
  } });
  const rows = await module.exports.getStreams(10378, 'tv', 2, 3);
  assert.equal(urls[1], root + '/provider/v1/stream/series/tmdb%3A10378%3A2%3A3.json');
  assert.equal(rows.length, 1);
  assert.equal(rows[0].url, api + '/ready.mpd');
  const runtime = JSON.parse(file('runtime.json'));
  assert.equal(runtime.schema, 1);
  assert.ok(runtime.origin === null || /^https:\/\/[a-z0-9-]+\.[a-z0-9-]+\.workers\.dev$/.test(runtime.origin));
});

test('Worker native repository serves only approved public sources and verifies its pinned plugin source', async () => {
  assert.equal(bundledNative.join('\n'), nativeSource);
  const privateOnly = fixture([descriptor]);
  assert.equal((await privateOnly.request(nativePath + 'manifest.json')).status, 404);
  const descriptorPublic = { ...descriptor, public: true };
  const service = fixture([descriptorPublic]);
  const manifest = await (await service.request(nativePath + 'manifest.json')).json();
  assert.equal(manifest.scrapers[0].id, 'nuviotrlns-dynamic');
  assert.equal((await service.request(nativePath + 'other.js')).status, 404);
  const script = await service.request(nativePath + manifest.scrapers[0].filename);
  assert.match(script.headers.get('content-type'), /^application\/javascript/);
  const module = { exports: {} };
  const source = await script.text();
  const release = await (await service.request(nativePath + 'release.json')).json();
  assert.equal(release.sha256, createHash('sha256').update(source).digest('hex'));
  assert.equal((await privateOnly.request(nativePath + 'release.json')).status, 404);
  runInNewContext(source, { module, fetch: url => {
    assert.equal(new URL(url).origin, root);
    return service.request(new URL(url).pathname);
  } });
  const rows = await module.exports.getStreams(10378, 'movie');
  assert.equal(rows[0].url, api + '/label.mp4');
  assert.equal((await service.request(nativePath + 'runtime.json')).status, 200);
});

import assert from 'node:assert/strict';
import { test } from 'node:test';
import { createWorker } from '../worker/index.js';
import { discoveryRequest } from '../worker/tmdb-discovery.js';
import { providerConfig, queryProvider } from '../worker/video-providers.js';

const origin = 'https://catalog.fixture.workers.dev';
const addon = '/p/' + 'a'.repeat(43) + '/addon';
const catalog = '/catalog/movie/nuviotrlns-tmdb';
const token = 'fixture-tmdb-token';
const film = { id: 42, original_title: 'Original', title: 'Kış Işığı', overview: 'Türkçe özet',
  original_language: 'sv', release_date: '2001-01-01', poster_path: '/poster.jpg' };

function fixture({ enabled = true, member = true, limit = false } = {}) {
  const calls = [], cache = new Map();
  const state = { get: async key => cache.get(key), put: async (key, value) => cache.set(key, value),
    claim: async (...gates) => !limit || !gates.some(gate => gate.scope === 'tmdb-discovery-misses') };
  const worker = createWorker({ state: () => state, fetcher: async (target, options) => {
    const url = new URL(target);
    if (url.hostname === 'fixture.supabase.co') {
      return Response.json(member ? '00000000-0000-4000-8000-000000000001' : null);
    }
    assert.equal(url.origin, 'https://api.themoviedb.org');
    assert.equal(options.headers.Authorization, 'Bearer ' + token);
    assert.equal(options.redirect, 'manual');
    assert.equal(url.searchParams.get('language'), 'tr-TR');
    calls.push(url);
    if (url.pathname.endsWith('/tv/8')) return Response.json({ id: 8, original_name: 'An Original Show',
      overview: 'Açıklama', original_language: 'ja', seasons: [{ season_number: 0 }, { season_number: 1 }, { season_number: 2 }] });
    if (url.pathname.includes('/season/')) {
      const season = Number(url.pathname.split('/').at(-1));
      return Response.json({ episodes: [{ season_number: season, episode_number: 3, name: 'Bölüm adı' },
        { season_number: 99, episode_number: 1 }] });
    }
    if (url.pathname.endsWith('/movie/42')) return Response.json(film);
    if (url.pathname.endsWith('/movie/43')) return new Response(null, { status: 503 });
    return Response.json({ results: [film, film, { ...film, id: 802, adult: true }] });
  } });
  const env = { CLOUDFLARE_WORKER_URL: origin, SUPABASE_URL: 'https://fixture.supabase.co', SUPABASE_PUBLISHABLE_KEY: 'fixture',
    TMDB_CATALOG_ENABLED: String(enabled), TMDB_READ_TOKEN: token };
  return { calls, cache, request: (path, options) => worker.fetch(new Request(origin + path, options), env) };
}

test('TMDB discovery is opt-in, private, quota-aware and remains separate from playback', async () => {
  for (const options of [{ enabled: false }, { member: false }, { limit: true }]) {
    const x = fixture(options);
    const response = await x.request(addon + catalog + '.json');
    assert.equal(response.status, options.limit ? 200 : 404);
    assert.equal(x.calls.length, 0);
  }
  const { request, calls } = fixture();
  const manifest = await (await request(addon + '/manifest.json')).json();
  assert.ok(manifest.catalogs.some(x => x.id === 'nuviotrlns-tmdb'));
  assert.ok(!manifest.resources.includes('stream'));
  assert.equal((await request('/addon' + catalog + '.json')).status, 404);
  assert.equal((await request(addon + catalog + '.json', { method: 'HEAD' })).status, 200);
  assert.equal(calls.length, 0);
  assert.equal((await request(addon + '/stream/movie/tmdb:42.json')).status, 404);
});

test('Turkish and original titles search uses a single localized query and stable TMDB metadata', async () => {
  const { request, calls, cache } = fixture();
  for (const query of ['Kış Işığı', 'Original', 'Kış Işığı']) {
    const path = addon + catalog + '/search=' + encodeURIComponent(query) + '.json';
    const response = await request(path);
    assert.equal(response.status, 200);
    const data = await response.json();
    assert.deepEqual(data.metas, [{ id: 'tmdb:42', type: 'movie', name: 'Original', description: 'Türkçe özet', language: 'sv',
      poster: 'https://image.tmdb.org/t/p/w342/poster.jpg', releaseInfo: '2001' }]);
    assert.ok(!JSON.stringify(data).includes(token));
  }
  assert.deepEqual(calls.map(x => x.searchParams.get('query')), ['Kış Işığı', 'Original']);
  assert.ok([...cache.keys()].every(key => !key.includes('Original') && !key.includes('Kış')));
  await request(addon + catalog + '/skip=20.json');
  assert.equal(calls.at(-1).searchParams.get('page'), '2');
  await request(addon + catalog + '/genre=' + encodeURIComponent('Bu hafta trend') + '.json');
  assert.equal(calls.at(-1).pathname, '/3/trending/movie/week');
  assert.equal(discoveryRequest('/addon' + catalog + '/genre=Yanlis.json'), null);
});

test('show detail uses verified episode numbers and a failed discovery request degrades quietly', async () => {
  const { request } = fixture();
  const film = (await (await request(addon + '/meta/movie/tmdb%3A42.json')).json()).meta;
  assert.equal(film.id, 'tmdb:42');
  assert.equal(film.language, 'sv');
  const show = (await (await request(addon + '/meta/series/tmdb:8.json')).json()).meta;
  assert.equal(show.language, 'ja');
  assert.deepEqual(show.videos.map(row => row.id), ['tmdb:8:1:3', 'tmdb:8:2:3']);
  assert.deepEqual(await (await request(addon + '/meta/movie/tmdb:43.json')).json(), { meta: null });
});

test('platform filters stay in Türkiye and distinguish streaming subscriptions from store listings', async () => {
  const { request, calls } = fixture();
  const filtered = async name => (await (await request(addon + catalog + '/genre=' + encodeURIComponent(name) + '.json')).json()).metas;
  const row = (await filtered('Netflix · Türkiye'))[0];
  assert.match(row.description, /JustWatch/);
  assert.equal(calls.at(-1).searchParams.get('watch_region'), 'TR');
  assert.equal(calls.at(-1).searchParams.get('with_watch_providers'), '8');
  assert.equal(calls.at(-1).searchParams.get('with_watch_monetization_types'), 'flatrate');
  await filtered('Apple TV Store · Türkiye');
  assert.equal(calls.at(-1).searchParams.get('with_watch_providers'), '2');
  assert.equal(calls.at(-1).searchParams.get('with_watch_monetization_types'), 'rent|buy');
  await filtered('Anime');
  assert.equal(calls.at(-1).searchParams.get('with_genres'), '16');
  assert.equal(calls.at(-1).searchParams.get('with_original_language'), 'ja');
  await filtered('Yeni çıkanlar');
  assert.match(calls.at(-1).searchParams.get('primary_release_date.gte'), /^\d{4}-\d{2}-\d{2}$/);
  assert.equal(calls.at(-1).searchParams.get('sort_by'), 'primary_release_date.desc');
  assert.equal(discoveryRequest('/addon/catalog/series/nuviotrlns-tmdb/genre=Apple%20TV%20Store%20%C2%B7%20T%C3%BCrkiye.json'), null);
});

test('explicit HTML publishers only expose a single matching marked JSON block', async () => {
  const host = 'https://publisher.example.org';
  const source = providerConfig({ schema: 1, providers: [{ id: 'publisher', name: 'HTML fixture', adapter: 'html-json',
    url: host + '/videos', origins: [host], rightsConfirmed: true }] })[0];
  const media = { type: 'movie', tmdbId: 42, imdbId: 'tt1111222' };
  const message = JSON.stringify({ schema: 1, rightsConfirmed: true,
    items: [{ ...media, title: 'Film', url: host + '/direct.mpd' }] });
  const block = '<script type="application/json" id="nuviotrlns-streams">' + message + '</script>';
  const serve = body => async (target, options) => {
    assert.equal(new URL(target).searchParams.get('imdbId'), media.imdbId);
    assert.equal(options.headers.Accept, 'text/html');
    assert.equal(options.redirect, 'manual');
    return new Response(body, { headers: { 'Content-Type': 'text/html; charset=utf-8' } });
  };
  const rows = await queryProvider(source, media, serve('<html><script>throw Error()</script>' + block));
  assert.deepEqual(rows.map(row => row.url), [host + '/direct.mpd']);
  await assert.rejects(queryProvider(source, media, serve('<!--' + block + '-->')));
  await assert.rejects(queryProvider(source, media, serve(block + block)));
  await assert.rejects(queryProvider(source, media, serve(block.replace('tt1111222', 'tt1111223'))));
});

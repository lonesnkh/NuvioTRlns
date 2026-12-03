import { test } from 'node:test';
import assert from 'node:assert/strict';
import { parseVideoCatalog, serializeVideoCatalog, videoStreams } from '../server/video/engine.js';
import { prepareVideoCatalog } from '../server/video/prepare.js';
import { videoIdentity } from '../server/video/identity.js';
import { sourceOrigins } from '../server/model.js';
import { createWorker } from '../worker/index.js';

const origin = 'https://video.example.org';
const alternate = 'https://backup.example.org';
const id = { type: 'movie', tmdbId: 42, imdbId: 'tt0123456' };
const item = (file, extra = {}) => ({ ...id, title: 'Fixture', source: 'Film', quality: '1080p',
  originalAudio: 'en', audio: ['tr'], subtitles: [], url: origin + '/' + file, ...extra });
const snapshot = (videos, extra = {}) => ({ schema: 1, rightsConfirmed: true, checkedAt: new Date().toISOString(),
  origins: [origin, alternate], videos, ...extra });
const checked = videos => parseVideoCatalog(serializeVideoCatalog(snapshot(videos)));

test('video ranking skips failed and duplicate URLs and keeps both languages and AutoSync hints', async () => {
  const hints = { videoHash: 'abcdef0123456789', videoSize: 5000, filename: 'Film.720p.mp4' };
  const primary = item('missing.m3u8', { quality: '2160p' });
  const backup = item('film.mp4', { quality: '720p', ...hints });
  const mirror = { ...backup, url: alternate + '/film.mp4' };
  const original = item('film.mpd', { audio: ['en'] });
  const catalog = checked([primary, backup, mirror, original, { ...backup }, item('unrelated.mp4', { tmdbId: 43 })]);
  const seen = [];
  const probe = async url => {
    seen.push(url);
    return { status: url === primary.url ? 'down' : 'ok', latencyMs: url === backup.url ? 110 : 900 };
  };
  const tracks = await videoStreams(catalog, id, { probe, preference: 'tr' });
  assert.equal(seen.length, 4);
  assert.deepEqual(tracks.map(entry => entry.url), [backup.url, original.url]);
  assert.match(tracks[0].title, /Türkçe dublaj/);
  assert.match(tracks[1].title, /DASH · Orijinal ses/);
  assert.deepEqual(tracks[0].behaviorHints, hints);
  assert.equal((await videoStreams(catalog, id, { probe, preference: 'original' }))[0].url, original.url);
});

test('catalog rejects unauthorized origin, embedded credentials, P2P and stale data', () => {
  for (const url of ['magnet:?xt=urn:btih:123', 'https://127.0.0.1/movie.mp4', 'https://unknown.example.org/movie.mp4',
    origin + '/movie.mp4?key=secret', origin + '/movie.torrent', 'https://user:pass@video.example.org/movie.mp4']) {
    assert.throws(() => serializeVideoCatalog(snapshot([item('film.mp4', { url })])));
  }
  assert.equal(parseVideoCatalog(JSON.stringify(snapshot([item('film.mp4')], { rightsConfirmed: false }))), null);
  assert.equal(parseVideoCatalog(JSON.stringify(snapshot([item('film.mp4')], { checkedAt: '2020-01-01' }))), null);
});

test('provider errors can rank a stable 1080p source above a 4K source', async () => {
  const high = item('high.mp4', { quality: '2160p', source: 'unstable' });
  const stable = item('stable.mp4', { quality: '1080p', source: 'stable' });
  const streams = await videoStreams(checked([high, stable]), id, {
    preference: 'tr', providerBias: new Map([['unstable', -60]]), probe: async () => ({ status: 'ok', latencyMs: 100 })
  });
  assert.deepEqual(streams.map(stream => stream.url), [stable.url, high.url]);
});

test('prepare reads HLS and DASH metadata and excludes broken streams and mismatched identities', async () => {
  const hls = '#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",LANGUAGE="tr"\n#EXT-X-STREAM-INF:BANDWIDTH=1234,RESOLUTION=1920x1080\n720.m3u8';
  const dash = '<MPD><Period><AdaptationSet contentType="audio" lang="en"><Representation /></AdaptationSet><Representation height="720"><BaseURL>film.mp4</BaseURL></Representation></Period></MPD>';
  const sources = [{ id: 'fixture', name: 'Fixture', kind: 'video', url: origin + '/feed.json', enabled: true, rightsConfirmed: true }];
  const request = async (url, options = {}) => {
    if (!options.probe) return { schema: 1, items: [item('film.m3u8'), item('film.mpd'), item('bad.mpd'), item('unapproved.m3u8'),
      item('missing.mp4'), item('ident.mp4', { tmdbId: 45 })] };
    if (url.endsWith('missing.mp4')) throw Object.assign(Error(), { status: 404 });
    if (url.endsWith('film.m3u8')) return { sample: hls, complete: true };
    if (url.endsWith('film.mpd')) return { sample: dash, complete: true };
    if (url.endsWith('bad.mpd')) return { sample: '<!DOCTYPE MPD [<!ENTITY e SYSTEM "file:///tmp">]><MPD>bad</MPD>', complete: true };
    if (url.endsWith('unapproved.m3u8')) return { sample: '#EXTM3U\nhttps://unknown.example.org/example.ts', complete: true };
  };
  const statuses = [];
  const opts = { env: {}, request, verify: async entry => entry.tmdbId === 42 ? entry : null, report: (_id, status) => statuses.push(status) };
  const catalog = parseVideoCatalog(await prepareVideoCatalog(sources, sourceOrigins(origin), opts));
  assert.deepEqual(statuses, ['partial', 'id-mismatch']);
  assert.deepEqual(catalog.videos.map(row => [row.quality, row.audio]), [['1080p', ['tr']], ['720p', ['en']]]);
  await assert.rejects(prepareVideoCatalog(sources, sourceOrigins(origin), { ...opts, verify: async () => null }), /Önceki/);
});

test('TMDB verifies exact season and episode and rejects conflicting IMDb mappings', async () => {
  const calls = [];
  const verify = videoIdentity({ TMDB_READ_TOKEN: 'fixture' }, async value => {
    const url = new URL(value);
    calls.push(url.pathname);
    return Response.json(url.pathname.endsWith('external_ids')
      ? { imdb_id: 'tt0123456' } : { season_number: 0, episode_number: 2 });
  });
  assert.ok(await verify({ type: 'tv', tmdbId: 42, season: 0, episode: 2 }));
  assert.equal(await verify({ type: 'tv', tmdbId: 42, season: 0, episode: 3 }), null);
  assert.equal(await verify({ type: 'tv', tmdbId: 42, season: 0, episode: 2, imdbId: 'tt0777777' }), null);
  assert.equal(calls.filter(path => path.endsWith('external_ids')).length, 1);
});

test('family Worker verifies link before video HEAD probes and returns only direct URLs', async () => {
  const base = 'https://video-test.workers.dev';
  const cache = new Map(), probes = [];
  let active = false;
  const service = createWorker({
    state: () => ({ claim: async () => true, get: async key => cache.get(key), put: async (key, value) => cache.set(key, value) }),
    fetcher: async (value, options) => {
      const url = new URL(value);
      if (url.hostname === 'fixture.supabase.co') return Response.json(active ? '00000000-0000-4000-8000-000000000001' : null);
      probes.push(url.href);
      assert.equal(options.method, 'HEAD');
      assert.equal(options.redirect, 'manual');
      return new Response(null, { status: url.pathname.includes('failed') ? 410 : 200 });
    }
  });
  const env = { CLOUDFLARE_WORKER_URL: base, SUPABASE_URL: 'https://fixture.supabase.co', SUPABASE_PUBLISHABLE_KEY: 'fake',
    VIDEO_CATALOG: serializeVideoCatalog(snapshot([item('failed.m3u8', { quality: '2160p' }), item('film.mpd')])) };
  const path = '/p/' + 'b'.repeat(43) + '/addon';
  const request = (suffix, options) => service.fetch(new Request(base + suffix, options), env);
  const route = path + '/stream/movie/tt0123456.json';
  assert.equal((await request(route)).status, 404);
  assert.equal(probes.length, 0);
  active = true;
  const manifest = await (await request(path + '/manifest.json')).json();
  assert.deepEqual(manifest.resources.slice(0, 3), ['subtitles', 'stream', 'catalog']);
  assert.equal(manifest.resources[3].name, 'meta');
  assert.equal((await request(route, { method: 'HEAD' })).status, 200);
  assert.equal(probes.length, 0);
  const response = await request(route);
  assert.match(response.headers.get('content-type'), /json/);
  assert.deepEqual((await response.json()).streams.map(row => row.url), [origin + '/film.mpd']);
  assert.equal((await request(path + '/file.mp4')).status, 404);
  assert.equal((await request('/addon/stream/movie/tt0123456.json')).status, 404);
  await request(route);
  assert.equal(probes.length, 2);
});

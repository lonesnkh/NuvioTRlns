import assert from 'node:assert/strict';
import { test } from 'node:test';
import vm from 'node:vm';
import { readFile } from 'node:fs/promises';
import { addonMatch } from '../server/addon.js';
import { refreshCatalog } from '../server/catalog.js';
import { searchSubtitles, subtitleServiceStatus } from '../server/subtitles/services.js';
import { fakeSourceRequest, origin, origins, subtitleSource, videoSource } from './fixtures.js';

const manifest = JSON.parse(await readFile('manifest.json'));
const catalog = (await refreshCatalog([videoSource, subtitleSource], undefined, origins, fakeSourceRequest)).catalog;

test('manifest içindeki JavaScript dosyası Nuvio sözleşmesiyle çalışır', async () => {
  const tvManifest = JSON.parse(await readFile('tv/manifest.json'));
  assert.equal(tvManifest.scrapers.length, manifest.length);
  for (const tvEntry of tvManifest.scrapers) {
    const { filename, ...options } = tvEntry;
    assert.deepEqual({ ...options, filename: filename.replace(/^\.\.\//, '') },
      manifest.find(item => item.id === tvEntry.id));
  }
  assert.deepEqual(manifest[0].supportedTypes, ['movie', 'tv']);
  const source = await readFile(manifest[0].filename, 'utf8');
  assert.doesNotMatch(source, /\b(?:await|async)\b|\brequire\(/);
  const module = { exports: {} };
  let calls = 0;
  vm.runInNewContext(source, { module, fetch(url) {
    calls++;
    assert.ok(url.endsWith('/catalog.json'));
    return Promise.resolve({ ok: true, json: async () => catalog });
  } });
  const { getStreams } = module.exports;
  assert.equal((await getStreams('42', 'movie')).length, 2);
  assert.match((await getStreams('42', 'movie'))[0].title, /Türkçe dublaj/);
  assert.match((await getStreams('42', 'tv', 0, 2))[0].title, /Türkçe altyazı/);
  assert.equal((await getStreams(42, 'tv', 0, 3))[0].url, origin + '/dizi-3.m3u8');
  assert.equal((await getStreams(42, 'tv', 1, 2)).length, 0);
  const checked = calls;
  assert.equal((await getStreams('42', 'tv', null, 3)).length, 0);
  assert.equal(calls, checked);
  assert.equal((await getStreams('62', 'movie')).length, 0);
});

test('HTTP eklentisi kodlanmış IMDb/TMDB kimlikleri ve harici altyazı eklerini işler', () => {
  const movie = addonMatch('/addon/subtitles/movie/tt0000042/filename=foo.mp4.json', catalog);
  assert.deepEqual(movie.subtitles.map(item => [item.url, item.lang]), [[origin + '/film.srt', 'tur']]);
  const series = addonMatch('/addon/stream/series/tt0001420%3A0%3A2.json', catalog);
  assert.equal(series.streams[0].url, origin + '/dizi.m3u8');
  assert.equal(addonMatch('/addon/stream/series/tmdb%3A42%3A0%3A3.json', catalog).streams.length, 1);
  assert.equal(addonMatch('/addon/stream/series/tmdb%3A42%3A3%3A0.json', catalog).streams.length, 0);
  assert.equal(addonMatch('/addon/subtitles/series/tt0001420:0:2.json', catalog).subtitles.length, 0);
  assert.equal(addonMatch('/addon/stream/movie/tt0000042.json', catalog, 'dublaj').streams.length, 1);
  assert.equal(addonMatch('/addon/stream/movie/tt0000042.json', catalog, 'altyazi').streams.length, 2);
});

test('SubDL araması Türkçe, TMDB ve bölüm parametrelerini kullanır, anahtarı döndürmez', async () => {
  const env = { SUBDL_API_KEY: 'test-key', OPENSUBTITLES_API_KEY: 'unused' };
  const query = new URLSearchParams({ type: 'tv', tmdbId: 42, season: 0, episode: 3 });
  const result = await searchSubtitles('subdl', query, env, async (url, options) => {
    assert.equal(url.origin, 'https://api.subdl.com');
    assert.equal(options.headers.Authorization, 'Bearer test-key');
    assert.equal(url.searchParams.get('languages'), 'tr');
    assert.equal(url.searchParams.get('tmdb_id'), '42');
    assert.equal(url.searchParams.get('season'), '0');
    assert.equal(url.searchParams.get('episode'), '3');
    assert.ok(!url.href.includes('test-key'));
    return { ok: true, json: async () => ({ subtitles: [{ n_id: 'example' }, { n_id: 'abc?secret' }] }) };
  });
  assert.deepEqual(result, [{ id: 'example' }]);
  assert.equal(await searchSubtitles('opensubtitles', query, env), null);
  assert.equal(subtitleServiceStatus(env).find(entry => entry.id === 'opensubtitles').status, 'planned');
  assert.ok(!JSON.stringify(subtitleServiceStatus(env)).includes('test-key'));
});

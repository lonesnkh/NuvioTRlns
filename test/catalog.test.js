import assert from 'node:assert/strict';
import { test } from 'node:test';
import { normalizeSources, refreshCatalog } from '../server/catalog.js';
import { EMPTY_CATALOG, InputError, mediaKey, normalizeFeed, sourceOrigins } from '../server/model.js';
import { sourceRequest } from '../server/source-request.js';
import { fakeSourceRequest, origin, origins, subtitleSource, videoSource, videos } from './fixtures.js';

test('TMDB film/dizi çakışmalarını, sezon 0 ve pozitif bölüm numarasını işler', () => {
  assert.deepEqual(mediaKey('movie', '42'), { type: 'movie', tmdbId: 42 });
  assert.deepEqual(mediaKey('tv', '42', '0', 2), { type: 'tv', tmdbId: 42, season: 0, episode: 2 });
  for (const value of ['', '1e2', '1.0', ' 42', null, true, Number.MAX_SAFE_INTEGER + 1]) {
    assert.throws(() => mediaKey('movie', value), InputError);
  }
  assert.throws(() => mediaKey('tv', 42, 0, 0), InputError);
  assert.throws(() => mediaKey('tv', 42, null, 1), InputError);
});

test('hak onayı, benzersiz kimlik, güvenli adres ve dosya biçimi gerekir', () => {
  assert.deepEqual(sourceOrigins(' ' + origin + ' , '), origins);
  assert.throws(() => sourceOrigins('https://127.0.0.1'), InputError);
  assert.throws(() => sourceOrigins(origin + '/private'), InputError);
  assert.throws(() => normalizeSources([{ ...videoSource, rightsConfirmed: false }], origins), InputError);
  assert.throws(() => normalizeSources([videoSource, videoSource], origins), InputError);
  for (const url of ['http://arsiv.example.org/feed', 'https://another.example.org/feed', origin + '/feed?secret=x', origin + '/feed#test', 'https://user:pass@arsiv.example.org/feed']) {
    assert.throws(() => normalizeSources([{ ...videoSource, url }], origins), InputError);
  }
  assert.throws(() => normalizeFeed({ schema: 1, items: [{ ...videos[0], url: origin + '/archive.zip' }] }, videoSource, origins), InputError);
});

test('Türkçe gömülü dilleri ve eşleşen harici altyazıları kataloglar', async () => {
  const probes = [];
  const result = await refreshCatalog([videoSource, subtitleSource], EMPTY_CATALOG, origins, (url, options) => {
    if (options?.probe) probes.push(url);
    return fakeSourceRequest(url, options);
  });
  assert.equal(result.ok, true);
  assert.equal(result.health.video.status, 'ok');
  assert.equal(result.catalog.videos.length, 4);
  assert.equal(result.catalog.subtitles.length, 1);
  assert.deepEqual(result.catalog.videos[0].audio, ['tr']);
  assert.equal(result.catalog.videos[1].externalTurkish, true);
  assert.deepEqual(result.catalog.videos[2].subtitles, ['tr']);
  assert.ok(probes.includes(origin + '/film.srt'));
  assert.ok(!probes.includes(origin + '/dizi.vtt'));
});

test('bozuk bağlantıda önceki katalog korunur, devre dışı kaynak atlanır', async () => {
  const knownGood = (await refreshCatalog([videoSource], EMPTY_CATALOG, origins, fakeSourceRequest)).catalog;
  const failed = await refreshCatalog([videoSource], knownGood, origins, (url, options) => {
    if (url === origin + '/film.mp4') throw new Error('Test bağlantı hatası');
    return fakeSourceRequest(url, options);
  });
  assert.equal(failed.ok, false);
  assert.equal(failed.health.video.status, 'failed');
  assert.strictEqual(failed.catalog, knownGood);
  const disabled = await refreshCatalog([{ ...videoSource, enabled: false }], knownGood, origins, () => {
    assert.fail('Devre dışı kaynağa istek gönderildi.');
  });
  assert.equal(disabled.health.video.status, 'disabled');
  assert.deepEqual(disabled.catalog, EMPTY_CATALOG);
});

test('HTTPS aracı özel IP çözümlemesine bağlanmaz', async () => {
  await assert.rejects(sourceRequest('https://localhost:4444/feed.json'), /genel IP/);
});

import assert from 'node:assert/strict';
import { once } from 'node:events';
import { test } from 'node:test';
import { crc32 } from 'node:zlib';
import { createAdminServer, createPublicServer } from '../server/http.js';
import { normalizeSources, refreshCatalog, testSource } from '../server/catalog.js';
import { createSubtitleServices, resolveImdb } from '../server/subtitles/services.js';
import { createSubtitleGateway } from '../server/subtitles/gateway.js';
import { subtitleFile } from '../server/subtitles/files.js';
import { prioritize } from '../server/subtitles/match.js';
import { EMPTY_CATALOG } from '../server/model.js';
import { origins, origin, videoSource } from './fixtures.js';

const key = { type: 'tv', tmdbId: 42, imdbId: 'tt0001420', season: 0, episode: 2 };
const track = '1\n00:00:01,000 --> 00:00:04,000\nTürkçe altyazı\n';

function archive(files) {
  const locals = [];
  const directory = [];
  let offset = 0;
  for (const [filename, body] of Object.entries(files)) {
    const name = Buffer.from(filename);
    const data = Buffer.from(body);
    const local = Buffer.alloc(30);
    const record = Buffer.alloc(46);
    local.writeUInt32LE(0x04034b50);
    record.writeUInt32LE(0x02014b50);
    local.writeUInt16LE(20, 4);
    record.writeUInt16LE(20, 6);
    local.writeUInt32LE(crc32(data), 14);
    record.writeUInt32LE(crc32(data), 16);
    for (const index of [18, 22]) local.writeUInt32LE(data.length, index);
    for (const index of [20, 24]) record.writeUInt32LE(data.length, index);
    local.writeUInt16LE(name.length, 26);
    record.writeUInt16LE(name.length, 28);
    record.writeUInt32LE(offset, 42);
    locals.push(local, name, data);
    directory.push(record, name);
    offset += local.length + name.length + data.length;
  }
  const center = Buffer.concat(directory);
  const end = Buffer.alloc(22);
  end.writeUInt32LE(0x06054b50);
  end.writeUInt16LE(directory.length / 2, 8);
  end.writeUInt16LE(directory.length / 2, 10);
  end.writeUInt32LE(center.length, 12);
  end.writeUInt32LE(offset, 16);
  return Buffer.concat([...locals, center, end]);
}

async function listen(t, server) {
  await once(server.listen(0, '127.0.0.1'), 'listening');
  t.after(() => new Promise(resolve => server.close(resolve)));
  return 'http://127.0.0.1:' + server.address().port;
}

test('OpenSubtitles dizinin üst kimliğini, doğru bölümü ve indirme oturumunu kullanır', async () => {
  const fetcher = async (url, options) => {
    if (url.pathname.endsWith('/login')) {
      assert.equal(JSON.parse(options.body).username, 'fixture-user');
      return Response.json({ token: 'fixture-session', base_url: 'api.opensubtitles.com' });
    }
    if (url.pathname.endsWith('/download')) {
      assert.equal(options.headers.Authorization, 'Bearer fixture-session');
      assert.equal(JSON.parse(options.body).file_id, 12);
      return Response.json({ link: 'https://www.opensubtitles.com/allowed.srt' });
    }
    if (url.hostname === 'www.opensubtitles.com') {
      assert.equal(options.headers['Api-Key'], undefined);
      assert.equal(options.headers.Authorization, undefined);
      return new Response(track);
    }
    assert.equal(options.headers['Api-Key'], 'fixture-key');
    assert.equal(url.searchParams.get('parent_imdb_id'), '1420');
    assert.equal(url.searchParams.get('episode_number'), '2');
    assert.equal(url.searchParams.get('moviehash'), 'abcdefabcdef1234');
    const attributes = { language: 'tr', feature_details: { parent_imdb_id: 1420, season_number: 0, episode_number: 2 },
      release: 'Dizi.S00E02.WEB', moviehash_match: true, files: [{ file_id: 12, file_name: 'Dizi.S00E02.WEB.srt' }] };
    return Response.json({ data: [{ attributes }, { attributes: { ...attributes, language: 'en' } },
      { attributes: { ...attributes, feature_details: { ...attributes.feature_details, episode_number: 3 } } }] });
  };
  const [service] = createSubtitleServices({ OPENSUBTITLES_API_KEY: 'fixture-key',
    OPENSUBTITLES_USERNAME: 'fixture-user', OPENSUBTITLES_PASSWORD: 'fixture-secret' }, fetcher);
  const results = await service.search(key, { hash: 'abcdefabcdef1234' });
  assert.equal(results.length, 1);
  assert.equal(results[0].hashMatch, true);
  assert.equal((await service.download(results[0])).data.toString(), track);
});

test('SubDL sezon paketinden yalnızca Türkçe ve doğru bölümü indirir', async () => {
  const fetcher = async (url, options) => {
    if (url.hostname === 'dl.subdl.com') {
      assert.equal(options.headers['X-API-Key'], 'fixture-subdl');
      assert.equal(url.pathname, '/subtitle/seasonPack/ep2');
      return new Response(track);
    }
    assert.equal(options.headers.Authorization, 'Bearer fixture-subdl');
    assert.equal(url.searchParams.get('unpack'), '1');
    const file = { season: 0, episode: 2, language: 'TR', name: 'Dizi.S00E02.srt', file_n_id: 'ep2' };
    return Response.json({ subtitles: [{ n_id: 'seasonPack', full_season: true, unpack_files: [
      { ...file, episode: 3 }, file, { ...file, language: 'EN' }
    ] }] });
  };
  const [service] = createSubtitleServices({ SUBDL_API_KEY: 'fixture-subdl' }, fetcher);
  const results = await service.search(key);
  assert.deepEqual(results.map(row => row.fileId), ['ep2']);
  assert.equal((await service.download(results[0])).data.toString(), track);
});

test('SubSource IMDb ve sezonu ayırır, ZIP içindeki doğru bölümün metnini verir', async () => {
  const fetcher = async (url, options) => {
    assert.equal(options.headers['X-API-Key'], 'fixture-subsource');
    if (url.pathname.endsWith('/movies/search')) {
      assert.equal(url.searchParams.get('imdb'), key.imdbId);
      assert.equal(url.searchParams.get('season'), '0');
      return Response.json({ data: [{ movieId: 12, season: 1 }, { movieId: 8, season: 0 }] });
    }
    if (url.pathname.endsWith('/download')) {
      assert.match(url.pathname, /\/15\/download$/);
      return new Response(archive({ 'Dizi.S00E03.srt': track.replace('Türkçe', 'Yanlış'), 'Dizi.S00E02.srt': track }));
    }
    assert.equal(url.searchParams.get('movieId'), '8');
    assert.equal(url.searchParams.get('language'), 'turkish');
    return Response.json({ data: [{ subtitleId: 15, language: 'Turkish', releaseInfo: ['Dizi.Season.0'] },
      { subtitleId: 21, language: 'English', releaseInfo: ['Dizi.S00E02'] },
      { subtitleId: 22, language: 'Turkish', releaseInfo: ['Dizi.S00E03'] }] });
  };
  const [service] = createSubtitleServices({ SUBSOURCE_API_KEY: 'fixture-subsource' }, fetcher);
  const results = await service.search(key);
  assert.equal(results.length, 1);
  assert.equal(results[0].requireEpisodeFile, true);
  const result = await subtitleFile(await service.download(results[0]), results[0], key);
  assert.equal(result.content, track);
  await assert.rejects(subtitleFile({ data: archive({ 'Dizi.S00E03.srt': track }) }, results[0], key),
    /archive-ambiguous/);
});

test('eşleştirme özet ve sürümü öne alır, yanlış yayın türü ve tekrarları çıkarır', () => {
  const release = 'Example.Movie.2024.1080p.WEB-DL-Group';
  const hints = { filename: release + '.mkv', fps: 23.976, hash: 'abcdefabcdef1234' };
  const rows = prioritize([
    { service: 'a', id: '4', release: 'Example.Movie.BluRay', fps: 25 },
    { service: 'a', id: '5', release: 'No metadata' },
    { service: 'a', id: '6', release },
    { service: 'b', id: '7', release },
    { service: 'b', id: '8', hashMatch: true }
  ], hints);
  assert.deepEqual(rows.map(row => row.id), ['8', '6', '5']);
});

test('özel Nuvio HTTP eklentisi arar ve altyazı seçilince indirir, anahtar yayınlamaz', async t => {
  const access = 'fixture-access-token-for-tests-only-01';
  let searched = 0;
  let downloads = 0;
  const base = 'https://nuvio.example.org';
  const gateway = createSubtitleGateway({ SUBTITLE_ONLINE_ENABLED: 'true', SUBTITLE_ACCESS_TOKEN: access }, {
    adapters: [{ id: 'example', name: 'Örnek', async search(media, hints) {
      searched++;
      assert.equal(media.imdbId, key.imdbId);
      assert.equal(media.episode, 2);
      assert.equal(hints.filename, 'Dizi.S00E02.WEB.mkv');
      return [{ id: '01', release: 'Dizi.S00E02.WEB' }];
    }, async download() {
      downloads++;
      return { data: Buffer.from(track) };
    } }, { id: 'unavailable', name: 'Sorunlu', async search() { throw new Error('fixture-secret'); } }]
  });
  const server = createPublicServer({ state: { read: () => ({ catalog: EMPTY_CATALOG }) }, providers: new Map(), gateway, baseUrl: base });
  const url = await listen(t, server);
  const resource = '/addon/subtitles/series/tt0001420%3A0%3A2/filename=Dizi.S00E02.WEB.mkv.json';
  assert.deepEqual((await (await fetch(url + resource)).json()).subtitles, []);
  assert.equal((await fetch(url + '/p/' + access + 'x' + resource)).status, 404);
  const install = await fetch(url + '/p/' + access + '/addon/manifest.json');
  assert.equal(install.status, 200);
  const results = await Promise.all([fetch(url + '/p/' + access + resource), fetch(url + '/p/' + access + resource)])
    .then(list => Promise.all(list.map(response => response.json())));
  const candidate = results[0].subtitles[1];
  assert.deepEqual(results[0], results[1]);
  assert.equal(searched, 1);
  assert.equal(downloads, 0);
  const alternate = await gateway.search({ type: 'tv', season: 0, episode: 2, imdbId: key.imdbId },
    { filename: 'Dizi.S00E02.WEB.mkv' }, 'http://192.168.50.10:4175');
  assert.equal(searched, 1);
  assert.equal(new URL(alternate[0].url).origin, 'http://192.168.50.10:4175');
  assert.equal(candidate.lang, 'tur');
  assert.match(candidate.label, /Sürüm adı/);
  assert.ok(!JSON.stringify(results).includes('fixture-secret'));
  const file = await fetch(url + new URL(candidate.url).pathname);
  assert.equal(file.headers.get('Content-Type'), 'application/x-subrip; charset=utf-8');
  assert.equal(await file.text(), track);
  await fetch(url + new URL(candidate.url).pathname);
  assert.equal(downloads, 1);
  assert.equal(gateway.health().unavailable.code, 'network');
});

test('JSON API sihirbazı, bağımsız HLS dil doğrulaması ve son başarılı katalog', async t => {
  const configured = { ...videoSource, mode: 'api', defaultType: 'movie', itemsPath: 'data.videos',
    authEnv: 'SOURCE_TOKEN_EXAMPLE', mapping: { tmdbId: 'meta.id', title: 'title', url: 'media.href', audio: 'audio', subtitles: 'subtitles' } };
  const [source] = normalizeSources([configured], origins);
  const playlist = '#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="audio",LANGUAGE="tr",NAME="Türkçe"\n#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="subs",LANGUAGE="en",NAME="English"\n';
  const url = origin + '/movie.m3u8';
  const data = { data: { videos: [{ meta: { id: '42' }, title: 'Arşiv', media: { href: url }, subtitles: 'tr' }] } };
  const request = async (url, options) => options?.probe
    ? { sample: playlist, complete: true, contentType: 'application/vnd.apple.mpegurl' }
    : data;
  let configUsed = false;
  const preview = createAdminServer({ state: { read: () => ({ sources: [] }) }, origins,
    env: { SOURCE_TOKEN_EXAMPLE: 'fixture-bearer' }, request(url, options) {
      if (!options?.probe) { assert.equal(options.bearer, 'fixture-bearer'); configUsed = true; }
      return request(url, options);
    } });
  const admin = await listen(t, preview);
  const result = await (await fetch(admin + '/api/sources/preview', { method: 'POST',
    headers: { 'Content-Type': 'application/json', 'X-Nuviotrlns-Admin': '1' }, body: JSON.stringify(configured) })).json();
  assert.equal(result.audioVerified, 1);
  assert.equal(result.subtitleVerified, 0);
  assert.ok(configUsed);
  assert.ok(!JSON.stringify(result).includes('fixture-bearer'));
  const [noAuth] = normalizeSources([{ ...configured, authEnv: '' }], origins);
  const updated = await refreshCatalog([noAuth], EMPTY_CATALOG, origins, request);
  assert.deepEqual(updated.catalog.videos[0].audio, ['tr']);
  assert.deepEqual(updated.catalog.videos[0].subtitles, []);
  assert.equal(updated.catalog.videos[0].languageEvidence.subtitles.status, 'absent');
  const failed = await refreshCatalog([noAuth], updated.catalog, origins, () => {
    throw Object.assign(new Error('Kaynak HTTP 404 döndürdü.'), { status: 404 });
  }, updated.health);
  assert.equal(failed.health[source.id].consecutiveFailures, 1);
  assert.equal(failed.health[source.id].lastOkAt, updated.health[source.id].lastOkAt);
  assert.strictEqual(failed.catalog, updated.catalog);
  assert.equal((await testSource(noAuth, origins, request)).checked, 1);
});

test('SubSource için TMDB harici IMDb kimliği çözülür', async () => {
  const input = { ...key, imdbId: undefined };
  const actual = await resolveImdb(input, { SUBSOURCE_API_KEY: 'fixture', TMDB_READ_TOKEN: 'fixture-tmdb' }, (url, options) => {
    assert.equal(url.href, 'https://api.themoviedb.org/3/tv/42/external_ids');
    assert.equal(options.headers.Authorization, 'Bearer fixture-tmdb');
    return Response.json({ imdb_id: key.imdbId });
  });
  assert.equal(actual.imdbId, key.imdbId);
});

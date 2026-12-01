import assert from 'node:assert/strict';
import { once } from 'node:events';
import { test } from 'node:test';
import { createPublicServer } from '../server/http.js';
import { EMPTY_CATALOG } from '../server/model.js';
import { automaticWebVtt, subtitleMime } from '../server/subtitles/files.js';
import { createSubtitleGateway } from '../server/subtitles/gateway.js';
import { rankCandidates, subtitleHints } from '../server/subtitles/match.js';
import { selectSubtitle } from '../server/subtitles/selection.js';

const media = { type: 'tv', season: 1, episode: 2 };
const matchingRelease = 'Dizi.S01E02.Extended.1080p.WEB-DL';
const good = '1\r\n00:00:01,000 --> 00:00:03,500\r\nTürkçe satır\r\n';

test('dosya özeti, sürüm, FPS ve bölüm ayrı kanıt olarak puanlanır', () => {
  const hints = subtitleHints('filename=' + matchingRelease + '.mkv&videoHash=0123456789abcdef&fps=24000%2F1001');
  const candidates = [
    { service: 'subdl', id: 'edition', release: 'Dizi.S01E02.Theatrical.WEB', season: 1, episode: 2 },
    { service: 'subdl', id: 'wrong', release: matchingRelease, season: 1, episode: 3, hashMatch: true },
    { service: 'opensubtitles', id: 'hash', release: 'Dizi.S01E02.BluRay', hashMatch: true, season: 1, episode: 2 },
    { service: 'subdl', id: 'release', release: matchingRelease, fps: '23.976', season: 1, episode: 2 },
    { service: 'subsource', id: 'fps', release: 'Dizi.S01E02.WEBRip', fps: '23.976', season: 1, episode: 2 },
    { service: 'subsource', id: 'approximate', release: 'Dizi.S01E02.WEBRip', fps: 24, season: 1, episode: 2 },
    { service: 'subsource', id: 'archive', release: 'Dizi.Season.1', requireEpisodeFile: true }
  ];
  const ranked = rankCandidates(candidates, hints, media);
  assert.deepEqual(ranked.map(row => row.id), ['hash', 'release', 'fps', 'approximate', 'archive']);
  assert.equal(ranked[0].evidence.hash, true);
  assert.equal(ranked[1].evidence.release, true);
  assert.equal(ranked[1].evidence.episode, true);
  assert.equal(ranked[2].evidence.fps, true);
  assert.equal(ranked[3].evidence.fps, false);
  assert.equal(ranked[4].evidence.archive, true);
  assert.equal(rankCandidates([candidates[2]], { filename: '' }, media)[0].evidence.hash, false);
});

test('oynatıcı reddi diğer adayı dener, manuel seçim iptali sırayı durdurur', async () => {
  const selected = await selectSubtitle(['downloaded-but-rejected', 'accepted', 'unused'], async candidate =>
    candidate === 'accepted' ? { ready: true } : false);
  assert.deepEqual(selected, { candidate: 'accepted', value: { ready: true }, attempted: 2 });
  assert.equal(await selectSubtitle(['a', 'b'], candidate => {
    if (candidate === 'a') throw new Error('fail');
    return true;
  }, { maxAttempts: 1 }), null);

  const controller = new AbortController();
  const visited = [];
  const choose = selectSubtitle(['first', 'second'], candidate => {
    visited.push(candidate);
    return new Promise(() => {});
  }, { signal: controller.signal });
  controller.abort(new Error('manual-selection'));
  await assert.rejects(choose, /manual-selection/);
  assert.deepEqual(visited, ['first']);
});

test('otomatik WebVTT boş ve ters zamanlı parçaları kabul etmez', () => {
  assert.deepEqual(automaticWebVtt({ type: subtitleMime('srt'), content: good }), {
    type: subtitleMime('vtt'), content: 'WEBVTT\n\n00:00:01.000 --> 00:00:03.500\nTürkçe satır\n'
  });
  for (const content of ['WEBVTT\n\n00:02.000 --> 00:01.000\nSatır', 'WEBVTT\n\n00:01.000 --> 00:02.000']) {
    assert.equal(automaticWebVtt({ type: subtitleMime('vtt'), content }), null);
  }
  assert.equal(automaticWebVtt({ type: subtitleMime('ass'), content: '[Script Info]' }), null);
});

test('Nuvio otomatik parçayı ilk alır, bozuk dosyaları atlar ve manuel parçaları korur', async t => {
  const attempts = [];
  const lang = 'tur';
  const fixture = { ...media, release: matchingRelease, filename: matchingRelease + '.srt', fps: '23.976' };
  const adapter = (id, candidate, file) => ({
    id, name: id,
    async search() { return [{ ...fixture, ...candidate }]; },
    async download() {
      attempts.push(id);
      if (file instanceof Error) throw file;
      return { data: Buffer.from(file) };
    }
  });
  const gateway = createSubtitleGateway({
    SUBTITLE_ONLINE_ENABLED: 'true', SUBTITLE_ACCESS_TOKEN: 'fixture-token-not-a-secret-for-tests'
  }, { adapters: [
    adapter('opensubtitles', { id: '1', hashMatch: true }, Object.assign(new Error('gone'), { code: 'http-404' })),
    adapter('subsource', { id: '2' }, '1\n00:00:02,000 --> 00:00:01,000\nTers zaman'),
    adapter('subdl', { id: '3' }, good)
  ] });
  const catalog = { ...EMPTY_CATALOG, subtitles: [{ ...media, tmdbId: 21, imdbId: 'tt0000021',
    url: 'https://example.org/direct.srt', title: 'Arşiv altyazısı', language: 'tr'
  }] };
  const server = createPublicServer({
    state: { read: () => ({ catalog }) }, gateway, baseUrl: 'https://example.org', providers: new Map()
  });
  await once(server.listen(0, '127.0.0.1'), 'listening');
  t.after(() => new Promise(resolve => server.close(resolve)));
  const address = 'http://127.0.0.1:' + server.address().port;
  const path = gateway.prefix + '/addon/subtitles/series/tt0000021%3A1%3A2/' +
    'filename=' + matchingRelease + '.mkv&videoHash=0123456789abcdef&fps=23.976.json';
  const { subtitles } = await (await fetch(address + path)).json();
  const [recommended, direct, manual] = subtitles;
  assert.equal(recommended.label, 'Türkçe · Otomatik');
  assert.equal(recommended.lang, lang);
  assert.equal(direct.label, 'Arşiv altyazısı');
  assert.match(manual.label, /opensubtitles/);
  assert.deepEqual(attempts, []);

  const url = address + new URL(recommended.url).pathname;
  const head = await fetch(url, { method: 'HEAD' });
  assert.equal(head.status, 200);
  assert.equal(head.headers.get('content-type'), subtitleMime('vtt'));
  assert.deepEqual(attempts, []);
  const [first, second] = await Promise.all([fetch(url), fetch(url)]);
  assert.equal(first.status, 200);
  assert.equal(second.headers.get('cache-control'), 'private, no-store');
  assert.match(await first.text(), /^WEBVTT[\s\S]+Türkçe satır/);
  assert.equal(await second.text(), 'WEBVTT\n\n00:00:01.000 --> 00:00:03.500\nTürkçe satır\n');
  assert.deepEqual(attempts, ['opensubtitles', 'subsource', 'subdl']);
  assert.equal((await fetch(url.replace(/\.vtt$/, '.srt'))).status, 404);
  assert.equal((await fetch(address + '/addon/file/' + new URL(recommended.url).pathname.split('/').at(-1))).status, 404);
});

import assert from 'node:assert/strict';
import { test } from 'node:test';
import { DatabaseSync } from 'node:sqlite';
import { videoFeedConfig, intervalMs, refreshMs } from '../worker/video-feeds.js';
import { VideoLibrary, browseVideoCatalog, catalogForMedia, catalogStatus, refreshCatalogBatch } from '../worker/video-library.js';

const rights = { schema: 1, rightsConfirmed: true };
const origin = 'https://owner.example.org';
const descriptor = { id: 'owner', name: 'Owner', url: origin + '/feed.json', origins: [origin], rightsConfirmed: true };
const config = videoFeedConfig({ schema: 1, includeSample: false, feeds: [descriptor] });
function worker(t, fetcher) {
  const db = new DatabaseSync(':memory:');
  t.after(() => db.close());
  const env = { TMDB_READ_TOKEN: 'fixture' };
  const instance = new VideoLibrary({ storage: {
    sql: { exec(sql, ...args) {
      if (/^\s*CREATE/.test(sql)) { db.exec(sql); return; }
      const statement = db.prepare(sql);
      if (sql.startsWith('SELECT')) return { toArray: () => statement.all(...args) };
      statement.run(...args);
    } },
    transactionSync(callback) {
      db.exec('BEGIN');
      try { callback(); db.exec('COMMIT'); }
      catch (error) { db.exec('ROLLBACK'); throw error; }
    },
  } }, env, fetcher);
  return { ...env, VIDEO_LIBRARY: {
    idFromName: name => name,
    get: () => ({ fetch: (url, options) => instance.fetch(new Request(url, options)) }),
  } };
}

test('scheduled SQLite catalogs exceed the secret limit, match media and keep last good data on provider failure', async t => {
  const now = intervalMs * 20;
  const media = { type: 'movie', tmdbId: 1, imdbId: 'tt1000001' };
  const entries = Array.from({ length: 20 }, (_, i) => ({ type: 'movie', tmdbId: i + 1, imdbId: 'tt' + (1000001 + i),
    title: 'Approved sample '.repeat(8) + i, release: 'Public demo '.repeat(13),
    url: origin + '/movie-' + i + '.mp4', audio: ['en'], originalAudio: 'en' }));
  assert.ok(JSON.stringify(entries).length > 4800);
  let reject = false, loads = 0, mismatch = false, withdraw = false;
  const fetcher = async value => {
    const url = new URL(value);
    if (url.origin === origin) {
      loads++;
      if (reject) return new Response('provider error', { status: 503 });
      return Response.json({ ...rights, rightsConfirmed: !withdraw, items: entries });
    }
    assert.equal(url.hostname, 'api.themoviedb.org');
    const id = Number(url.pathname.split('/')[3]);
    return Response.json({ imdb_id: mismatch ? 'tt1000100' : 'tt' + (1000000 + id) });
  };
  const env = worker(t, fetcher);
  await refreshCatalogBatch(env, config, now);
  assert.deepEqual(await catalogStatus(env, config), { configured: 1, count: 1, refreshedAt: now });
  const results = await catalogForMedia(env, config, media);
  assert.deepEqual(results.videos.map(entry => entry.url), [entries[0].url]);
  const byImdb = await catalogForMedia(env, config, { type: 'movie', imdbId: 'tt1000020' });
  assert.equal(byImdb.videos[0].tmdbId, 20);
  assert.equal((await browseVideoCatalog(env, config, { type: 'movie' })).length, 20);
  assert.equal((await browseVideoCatalog(env, config, { type: 'movie', id: byImdb.videos[0].imdbId }))[0].tmdbId, 20);
  await refreshCatalogBatch(env, config, now + intervalMs);
  assert.equal(loads, 1);
  reject = true;
  await assert.rejects(refreshCatalogBatch(env, config, now + refreshMs));
  assert.equal((await catalogStatus(env, config)).refreshedAt, now);
  assert.equal((await catalogForMedia(env, config, media)).videos.length, 1);
  reject = false;
  mismatch = true;
  await assert.rejects(refreshCatalogBatch(env, config, now + refreshMs));
  assert.equal((await catalogForMedia(env, config, media)).videos.length, 1);
  const removed = videoFeedConfig({ schema: 1, includeSample: false, feeds: [] });
  assert.equal((await catalogForMedia(env, removed, media)).videos.length, 0);
  mismatch = false;
  withdraw = true;
  await refreshCatalogBatch(env, config, now + refreshMs);
  assert.equal((await catalogForMedia(env, config, media)).videos.length, 0);
});

test('feed approval, source host allowlist and redirects are enforced', async t => {
  assert.throws(() => videoFeedConfig({ schema: 1, feeds: [{ ...descriptor, rightsConfirmed: false }] }));
  assert.throws(() => videoFeedConfig({ schema: 1, feeds: [{ ...descriptor, url: 'https://elsewhere.example.org/feed.json' }] }));
  const env = worker(t, async (_url, options) => {
    assert.equal(options.redirect, 'manual');
    return new Response(null, { status: 302, headers: { Location: 'https://elsewhere.example.org/feed.json' } });
  });
  await assert.rejects(refreshCatalogBatch(env, config, intervalMs));
  assert.deepEqual(await catalogStatus(env, config), { configured: 1, count: 0, refreshedAt: null });
});

import assert from 'node:assert/strict';
import { DatabaseSync } from 'node:sqlite';
import { test } from 'node:test';
import { createWorker } from '../worker/index.js';
import { cloudState, FamilyState } from '../worker/state.js';
import { providerDayMs, providerHealthKey, providerHealthStatus } from '../worker/provider-health.js';
import { providerConfig, resolveDynamicVideos } from '../worker/video-providers.js';

const origin = 'https://providers.fixture.workers.dev';
const endpoint = 'https://media.example.org';
const descriptor = { id: 'example', name: 'Fixture', adapter: 'json', url: endpoint + '/videos',
  origins: [endpoint], rightsConfirmed: true, public: true };
const media = { type: 'movie', tmdbId: 42, imdbId: 'tt1111222' };

function storage(t) {
  const db = new DatabaseSync(':memory:');
  t.after(() => db.close());
  const instance = new FamilyState({ storage: { sql: {
    exec(sql, ...args) {
      if (/^\s*CREATE/.test(sql)) { db.exec(sql); return; }
      const statement = db.prepare(sql);
      if (sql.startsWith('SELECT')) return { toArray: () => statement.all(...args) };
      statement.run(...args);
    }
  } } });
  const env = { FAMILY_STATE: { idFromName: name => name,
    get: () => ({ fetch: (value, options) => instance.fetch(new Request(value, options)) }) } };
  return { db, env, state: cloudState(env) };
}

test('scores real provider calls once, preserves partial results and separates scopes', async t => {
  const { state } = storage(t);
  const sources = providerConfig({ schema: 1, providers: [descriptor,
    { ...descriptor, id: 'empty', url: endpoint + '/empty', public: false },
    { ...descriptor, id: 'failed', url: endpoint + '/failed', public: false }] });
  const env = { TMDB_READ_TOKEN: 'fixture' };
  const fetcher = async value => {
    const url = new URL(value);
    if (url.hostname === 'api.themoviedb.org') return Response.json({ imdb_id: media.imdbId });
    if (url.pathname === '/failed') return new Response(null, { status: 503 });
    return Response.json({ schema: 1, rightsConfirmed: true, items: url.pathname === '/empty' ? [] :
      [{ ...media, title: 'Fixture', url: endpoint + '/file.mp4' }] });
  };
  for (let count = 0; count < 2; count++) {
    const rows = await resolveDynamicVideos(sources, media, env, state, fetcher);
    assert.deepEqual(rows.map(row => row.url), [endpoint + '/file.mp4']);
  }
  await resolveDynamicVideos([sources[0]], media, env, state, fetcher, { publicAccess: true });
  const { windowDays, providers } = await providerHealthStatus(state, sources);
  assert.equal(windowDays, 7);
  assert.deepEqual(providers.map(row => [row.family.success, row.family.empty, row.family.errors]), [[1, 0, 0], [0, 1, 0], [0, 0, 1]]);
  assert.equal(providers[0].public.success, 1);
  assert.ok(!Object.hasOwn(providers[1], 'public'));
  assert.ok(Number.isInteger(providers[0].family.averageMs));
  assert.ok(!JSON.stringify(providers).includes(endpoint));
  const resilient = { ...state, get: async () => null, recordProviderRuns: async () => { throw Error('offline'); } };
  assert.equal((await resolveDynamicVideos(sources, media, env, resilient, fetcher)).length, 1);
  const write = Promise.withResolvers();
  const slowMetrics = { ...resilient, recordProviderRuns: () => write.promise };
  let background;
  const playable = await resolveDynamicVideos(sources, media, env, slowMetrics, fetcher,
    { waitUntil: pending => { background = pending; } });
  assert.equal(playable.length, 1);
  assert.ok(background instanceof Promise);
  write.resolve(true);
  await background;
});

test('daily counter upserts preserve increments and hide expired or reconfigured sources', async t => {
  const { db, state } = storage(t);
  const [source] = providerConfig({ schema: 1, providers: [descriptor] });
  const sourceKey = await providerHealthKey(source);
  const today = Math.floor(Date.now() / providerDayMs);
  const seed = db.prepare('INSERT INTO provider_runs VALUES (?, ?, ?, ?, ?, ?, ?)');
  seed.run(sourceKey, 'family', today - 6, 0, 1, 0, 200);
  seed.run(sourceKey, 'family', today - 7, 10, 0, 0, 1000);
  await Promise.all([100, 150].map(duration =>
    state.recordProviderRuns('family', [{ source: sourceKey, result: 'success', duration }])));
  const measured = (await providerHealthStatus(state, [source])).providers[0];
  assert.deepEqual(measured.family, { success: 2, empty: 1, errors: 0, averageMs: 150 });
  assert.equal(db.prepare('SELECT count(*) AS rows FROM provider_runs WHERE day < ?').get(today - 6).rows, 0);
  const migrated = (await providerHealthStatus(state, [{ ...source, url: endpoint + '/v2' }])).providers[0];
  assert.deepEqual(migrated.family, { success: 0, empty: 0, errors: 0, averageMs: null });
});

test('video status requires membership and still returns catalog status if health storage fails', async t => {
  const { env: binding, state } = storage(t);
  const env = { ...binding, CLOUDFLARE_WORKER_URL: origin, SUPABASE_URL: 'https://fixture.supabase.co',
    SUPABASE_PUBLISHABLE_KEY: 'fixture', VIDEO_QUERY_CONFIG: JSON.stringify({ schema: 1, providers: [descriptor] }) };
  const token = 'fixture-active-token-123456';
  const makeWorker = current => createWorker({ state: () => current, fetcher: async (value, options) => {
    assert.match(new URL(value).pathname, /nuviotrlns_member_active$/);
    return Response.json(options.headers.Authorization === 'Bearer ' + token);
  } });
  const request = (target, authorization) => target.fetch(new Request(origin + '/family/video-status', {
    method: 'POST', headers: { Origin: origin, ...(authorization ? { Authorization: 'Bearer ' + authorization } : {}) }
  }), env);
  const worker = makeWorker(state);
  assert.equal((await request(worker)).status, 403);
  assert.equal((await request(worker, 'fixture-denied-token-123456')).status, 403);
  const report = await (await request(worker, token)).json();
  assert.equal(report.providerHealth.providers[0].id, 'example');
  assert.equal(report.count, 0);
  const fallback = makeWorker({ ...state, providerHealth: async () => { throw Error('offline'); } });
  assert.deepEqual(await (await request(fallback, token)).json(),
    { configured: 0, count: 0, refreshedAt: null, providerHealth: null });
});

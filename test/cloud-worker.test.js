import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { test } from 'node:test';
import { createWorker } from '../worker/index.js';

const origin = 'https://fixture.workers.dev';
const owner = '00000000-0000-4000-8000-000000000001';
const env = { CLOUDFAKE: 'not-used', CLOUDFLARE_WORKER_URL: origin,
  SUPABASE_URL: 'https://fixture.supabase.co', SUPABASE_PUBLISHABLE_KEY: 'fixture-pub',
  SUBDL_API_KEY: 'fixture-subdl' };
const vttText = '1\n00:00:01,000 --> 00:00:03,000\nDeneme';

test('private provider identity resolves both forms and verifies the exact episode', async () => {
  const suffix = '/addon/identity/series/';
  const addon = '/p/' + 'c'.repeat(43);
  let lookups = 0;
  const cache = new Map();
  const state = { claim: async () => true, get: async key => cache.get(key),
    put: async (key, value) => cache.set(key, value) };
  const worker = createWorker({ state: () => state, fetcher: async target => {
    const endpoint = new URL(target);
    if (endpoint.pathname.endsWith('nuviotrlns_verify_link')) return Response.json(owner);
    assert.equal(endpoint.hostname, 'api.themoviedb.org');
    lookups++;
    if (endpoint.pathname === '/3/find/tt0001234') return Response.json({ tv_results: [{ id: 42 }] });
    if (endpoint.pathname === '/3/tv/42/external_ids') return Response.json({ imdb_id: 'tt0001234' });
    if (endpoint.pathname === '/3/tv/42/season/0/episode/3') return Response.json({ season_number: 0, episode_number: 3 });
    return Response.json({ season_number: 1, episode_number: 2 });
  } });
  const get = path => worker.fetch(new Request(origin + path), { ...env, TMDB_READ_TOKEN: 'fixture-tmdb' });
  assert.equal((await get(suffix + 'tt0001234%3A0%3A3.json')).status, 404);
  const expected = { imdb: 'tt0001234:0:3', tmdb: 'tmdb:42:0:3' };
  const route = addon + suffix + 'tt0001234%3A0%3A3.json';
  assert.deepEqual(await (await get(route)).json(), expected);
  assert.deepEqual(await (await get(route)).json(), expected);
  assert.equal(lookups, 3);
  assert.deepEqual(await (await get(addon + suffix + 'tmdb%3A42%3A0%3A3.json')).json(), expected);
  assert.equal((await get(addon + suffix + 'tmdb%3A42%3A0%3A2.json')).status, 404);
});

test('shared family key creates separate Supabase sessions without allocating per-device addon links', async () => {
  const key = 'b'.repeat(56);
  const addonToken = 'c'.repeat(43);
  const hash = value => createHash('sha256').update(value).digest('hex');
  const settings = { ...env, FAMILY_SYNC_ENABLED: 'true', FAMILY_ACCESS_AUTH_KEY: 'fixture-admin',
    FAMILY_ACCESS_CONFIG: JSON.stringify({ keyHash: hash(key), account: owner, addonToken }) };
  let sessions = 0;
  let ready = true;
  let member = true;
  const worker = createWorker({
    state: () => ({ claim: async () => true }),
    fetcher: async (target, options) => {
      const path = new URL(target).pathname;
      const admin = path.startsWith('/auth/v1/admin/');
      assert.equal(options.headers.apikey, admin ? 'fixture-admin' : 'fixture-pub');
      if (path === '/auth/v1/admin/users/' + owner) {
        return Response.json({ id: owner, email: 'member@example.org', email_confirmed_at: '2026-01-01' });
      }
      if (path === '/auth/v1/admin/generate_link') {
        assert.deepEqual(JSON.parse(options.body), { type: 'magiclink', email: 'member@example.org' });
        return Response.json({ id: owner, hashed_token: 'd'.repeat(56) });
      }
      if (path === '/auth/v1/verify' || path === '/auth/v1/token') {
        if (path.endsWith('/verify')) assert.deepEqual(JSON.parse(options.body), { type: 'email', token_hash: 'd'.repeat(56) });
        if (path.endsWith('/token')) assert.equal(JSON.parse(options.body).refresh_token, 'fixture-refresh-1');
        sessions++;
        return Response.json({ user: { id: owner }, access_token: 'fixture-access-token-' + sessions,
          refresh_token: 'fixture-refresh-' + sessions });
      }
      if (path === '/auth/v1/user') return Response.json({ id: owner });
      if (path.endsWith('/nuviotrlns_member_active')) return Response.json(member);
      if (path.endsWith('/nuviotrlns_verify_link')) {
        assert.equal(JSON.parse(options.body).sha256, hash(addonToken));
        return Response.json(ready ? owner : null);
      }
      assert.fail('Unexpected request: ' + path);
    }
  });
  const request = (body, { requester = origin, path = '/family/session', token, config = settings } = {}) =>
    worker.fetch(new Request(origin + path, {
      method: 'POST', headers: { Origin: requester, 'Content-Type': 'application/json',
        ...(token ? { Authorization: 'Bearer ' + token } : {}) }, body: JSON.stringify(body)
    }), config);
  assert.equal((await request({ familyKey: 'f'.repeat(56) })).status, 403);
  assert.equal((await request({ familyKey: key, password: 'legacy' })).status, 403);
  assert.equal((await request({ familyKey: key }, { requester: 'https://other.example' })).status, 403);
  assert.equal((await request({ familyKey: key }, { config: { ...settings, FAMILY_ACCESS_CONFIG: '{}' } })).status, 403);
  assert.equal(sessions, 0);
  const linked = await request({ familyKey: key.toUpperCase() });
  assert.equal(linked.status, 200);
  assert.match(linked.headers.get('cache-control'), /no-store/);
  const phone = await linked.json();
  const tv = await (await request({ pairingCode: key, sync: true })).json();
  assert.equal(phone.account, owner);
  assert.equal(tv.account, owner);
  assert.notEqual(phone.sync.refresh, tv.sync.refresh);
  assert.equal(phone.addonUrl, tv.addonUrl);
  const legacy = await request({}, { path: '/family/addon-link', token: tv.token });
  assert.equal((await legacy.json()).url, tv.addonUrl);
  const restarted = await request({ refresh: phone.sync.refresh }, { path: '/family/sync/refresh' });
  assert.equal((await restarted.json()).sync.account, owner);
  ready = false;
  assert.equal((await request({ familyKey: key })).status, 503);
  ready = true;
  member = false;
  assert.equal((await request({ familyKey: key })).status, 503);
});

function fixture() {
  const cache = new Map();
  const links = new Set();
  let searchCount = 0, fileCount = 0;
  let denied = false;
  let blockedScope;
  const state = {
    claim: async (...gates) => !denied && !gates.some(gate => blockedScope && gate.scope.startsWith(blockedScope)),
    get: async key => cache.get(key),
    put: async (key, value) => { cache.set(key, value); return true; }
  };
  const worker = createWorker({ state: () => state, fetcher: async (value, options) => {
    const url = new URL(value);
    if (url.hostname === 'fixture.supabase.co') assert.equal(options.redirect, 'manual');
    if (url.pathname.endsWith('/token')) return Response.json({ access_token: 'synthetic-user-access-0123456789abc' });
    if (url.pathname.endsWith('/nuviotrlns_member_active')) return Response.json(true);
    if (url.pathname.endsWith('/nuviotrlns_issue_link')) {
      const { sha256 } = JSON.parse(options.body);
      assert.match(sha256, /^[a-f0-9]{64}$/);
      links.add(sha256);
      return Response.json('2027-01-01T00:00:00Z');
    }
    if (url.pathname.endsWith('/nuviotrlns_verify_link')) return Response.json(links.has(JSON.parse(options.body).sha256) ? owner : null);
    if (url.pathname.endsWith('/nuviotrlns_revoke_links')) { links.clear(); return new Response(null, { status: 204 }); }
    if (url.pathname.endsWith('/search')) {
      searchCount++;
      assert.equal(url.searchParams.get('languages'), 'tr');
      return Response.json({ subtitles: [{ n_id: 'valid', language: 'tr', name: 'Film.srt' }] });
    }
    if (url.pathname.endsWith('/download')) { fileCount++; return new Response(vttText); }
    assert.fail('Unexpected origin in Worker');
  } });
  const request = (path, options) => worker.fetch(new Request(origin + path, options), env);
  return { request, counts: () => [searchCount, fileCount], deny: () => { denied = true; },
    blockScope: prefix => { blockedScope = prefix; } };
}

test('private cloud Worker issues and revokes HTTPS addon links and caches subtitle files', async () => {
  const { request, counts, deny, blockScope } = fixture();
  const secret = '/p/' + 'b'.repeat(43) + '/addon/manifest.json';
  assert.equal((await request(secret)).status, 404);
  assert.equal((await request('/manifest.json')).status, 404);
  assert.equal((await request('/family/signup', { method: 'POST' })).status, 404);
  assert.equal((await request('/family/session',{ method: 'POST' })).status, 403);
  const page = await request('/family');
  assert.match(await page.text(), /Aile hesabınızla giriş/);
  assert.equal(page.headers.get('referrer-policy'), 'no-referrer');
  const entered = await request('/family/session', {
    method: 'POST', headers: { Origin: origin, 'Content-Type': 'application/json' },
    body: JSON.stringify({ email: 'test@example.org', password: 'fixture-password' })
  });
  const { token } = await entered.json();
  const headers = { Authorization: 'Bearer ' + token, Origin: origin };
  const issue = await request('/family/addon-link', { method: 'POST', headers });
  assert.equal(issue.status, 200);
  const { url } = await issue.json();
  const path = new URL(url).pathname;
  const manifest = await request(path);
  assert.deepEqual((await manifest.json()).resources, ['subtitles']);
  const base = path.replace(/\/manifest\.json$/, '');
  blockScope('member:subtitles:');
  assert.equal((await request(path)).status, 200);
  assert.equal((await request(base + '/subtitles/movie/tmdb%3A42.json')).status, 429);
  blockScope(null);
  assert.equal((await request(base + '/stream/movie/tmdb%3A42.json')).status, 404);
  const first = await request(base + '/subtitles/movie/tmdb%3A42.json');
  const rows = (await first.json()).subtitles;
  assert.equal(rows[0].label, 'Türkçe · Otomatik');
  const file = new URL(rows[0].url).pathname;
  assert.equal((await request(file, { method: 'HEAD' })).status, 200);
  assert.deepEqual(counts(), [1, 0]);
  const text = await (await request(file)).text();
  assert.match(text, /^WEBVTT[\s\S]+Deneme/);
  assert.equal(await (await request(file)).text(), text);
  await request(base + '/subtitles/movie/tmdb%3A42.json');
  assert.deepEqual(counts(), [1, 1]);
  await request('/family/addon-link', { method: 'DELETE', headers });
  assert.equal((await request(path)).status, 404);
  deny();
  assert.equal((await request(path)).status, 429);
});

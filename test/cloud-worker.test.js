import assert from 'node:assert/strict';
import { test } from 'node:test';
import { createWorker } from '../worker/index.js';

const origin = 'https://fixture.workers.dev';
const owner = '00000000-0000-4000-8000-000000000001';
const env = { CLOUDFAKE: 'not-used', CLOUDFLARE_WORKER_URL: origin,
  SUPABASE_URL: 'https://fixture.supabase.co', SUPABASE_PUBLISHABLE_KEY: 'fixture-pub',
  SUBDL_API_KEY: 'fixture-subdl' };
const vttText = '1\n00:00:01,000 --> 00:00:03,000\nDeneme';

test('family pairing requires a one-time code and an active member', async () => {
  const code = 'b'.repeat(56);
  let exchanges = 0;
  let active = true;
  const worker = createWorker({
    state: () => ({ claim: async () => true }),
    fetcher: async (target, options) => {
      const path = new URL(target).pathname;
      if (path === '/auth/v1/verify') {
        assert.deepEqual(JSON.parse(options.body), { type: 'email', token_hash: code });
        if (++exchanges === 2) return new Response(null, { status: 403 });
        return Response.json({ user: { id: owner }, access_token: 'fixture-access', refresh_token: 'fixture-refresh' });
      }
      assert.equal(path, '/rest/v1/rpc/nuviotrlns_member_active');
      return Response.json(active);
    }
  });
  const request = (body, requester = origin) => worker.fetch(new Request(origin + '/family/session', {
    method: 'POST', headers: { Origin: requester, 'Content-Type': 'application/json' }, body: JSON.stringify(body)
  }), { ...env, FAMILY_SYNC_ENABLED: 'true' });
  assert.equal((await request({ pairingCode: 'invalid' })).status, 403);
  assert.equal((await request({ pairingCode: code, password: 'legacy' })).status, 403);
  assert.equal((await request({ pairingCode: code }, 'https://other.example')).status, 403);
  assert.equal(exchanges, 0);
  const linked = await request({ pairingCode: code.toUpperCase(), sync: true });
  assert.equal(linked.status, 200);
  assert.match(linked.headers.get('cache-control'), /no-store/);
  const { account, sync } = await linked.json();
  assert.equal(account, owner);
  assert.deepEqual(sync, { account: owner, refresh: 'fixture-refresh' });
  assert.equal((await request({ pairingCode: code, sync: true })).status, 403);
  active = false;
  assert.equal((await request({ pairingCode: code, sync: true })).status, 403);
});

function fixture() {
  const cache = new Map();
  const links = new Set();
  let searchCount = 0, fileCount = 0;
  let denied = false;
  const state = {
    claim: async () => !denied,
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
  return { request, counts: () => [searchCount, fileCount], deny: () => { denied = true; } };
}

test('private cloud Worker issues and revokes HTTPS addon links and caches subtitle files', async () => {
  const { request, counts, deny } = fixture();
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

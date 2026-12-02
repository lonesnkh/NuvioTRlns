import assert from 'node:assert/strict';
import { once } from 'node:events';
import { test } from 'node:test';
import { createAdminServer, createPublicServer } from '../server/http.js';
import { lanBinding } from '../server/lan.js';
import { EMPTY_CATALOG } from '../server/model.js';
import { createSubtitleGateway } from '../server/subtitles/gateway.js';

const testAccess = 'fixture-personal-setup-token-value01';
const baseUrl = 'http://192.168.50.15:4175';
const state = { read: () => ({ sources: [], health: {}, catalog: EMPTY_CATALOG }) };
const gateway = createSubtitleGateway({
  SUBTITLE_ONLINE_ENABLED: 'true', SUBTITLE_ACCESS_TOKEN: testAccess
}, { adapters: [] });

async function start(t, server) {
  await once(server.listen(0, '127.0.0.1'), 'listening');
  t.after(() => new Promise(resolve => server.close(resolve)));
  return 'http://127.0.0.1:' + server.address().port;
}

test('LAN yalnızca belirtilen özel IPv4 aralığını kabul eder', () => {
  const lan = lanBinding('192.168.50.15', '192.168.50.0/24');
  assert.equal(lan.host, '192.168.50.15');
  assert.equal(lan.allows('192.168.50.80'), true);
  assert.equal(lan.allows('::ffff:192.168.50.80'), true);
  for (const peer of ['192.168.51.80', '10.0.0.3', '127.0.0.1', '::1', '1.1.1.1', 'not-ip']) {
    assert.equal(lan.allows(peer), false);
  }
  assert.throws(() => lanBinding('0.0.0.0', '192.168.50.0/24'));
  assert.throws(() => lanBinding('192.168.50.15', '192.168.0.0/16'));
  assert.throws(() => lanBinding('192.168.51.15', '192.168.50.0/24'));
});

test('Wi-Fi portu sadece doğru kişisel URL ile altyazı kaynaklarını açar', async t => {
  const startPublic = allows => createPublicServer({ state, gateway, baseUrl, lan: { allows }, providers: new Map() });
  const allowed = await start(t, startPublic(peer => peer === '127.0.0.1'));
  const blocked = await start(t, startPublic(() => false));
  const manifestPath = gateway.prefix + '/addon/manifest.json';
  const manifest = await fetch(allowed + manifestPath);
  assert.equal(manifest.status, 200);
  assert.equal(manifest.headers.get('referrer-policy'), 'no-referrer');
  assert.deepEqual((await manifest.json()).resources, ['subtitles']);
  const noAccess = await fetch(allowed + '/addon/manifest.json');
  assert.equal(noAccess.status, 404);
  assert.equal((await fetch(allowed + '/p/' + 'a'.repeat(36) + '/addon/manifest.json')).status, 404);
  assert.equal((await fetch(allowed + '/api/state')).status, 404);
  assert.equal((await fetch(allowed + '/addon-kurulum')).status, 404);
  assert.equal((await fetch(allowed + gateway.prefix + '/addon/stream/movie/tt0137523.json')).status, 404);
  assert.equal((await fetch(blocked + manifestPath, { headers: { 'X-Forwarded-For': '192.168.50.80' } })).status, 403);
});

test('kişisel bağlantı ve QR yalnızca yerel kurulum sayfasında görünür', async t => {
  const admin = await start(t, createAdminServer({ state, env: {}, origins: new Set(), gateway, lanBaseUrl: () => baseUrl }));
  const statePage = await fetch(admin + '/api/state');
  const overview = await statePage.text();
  assert.equal(JSON.parse(overview).lanSetup, true);
  assert.ok(!overview.includes(testAccess));
  const route = admin + '/addon-kurulum';
  const page = await fetch(route);
  assert.equal(page.status, 200);
  assert.equal(page.headers.get('cache-control'), 'no-store');
  assert.equal(page.headers.get('cross-origin-resource-policy'), 'same-origin');
  const html = await page.text();
  assert.ok(html.includes(baseUrl + gateway.prefix + '/addon/manifest.json'));
  assert.match(html, /data:image\/gif;base64,/);
  assert.equal((await fetch(route, { headers: { Origin: 'https://not-the-panel.example.org' } })).status, 403);
});

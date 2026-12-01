import assert from 'node:assert/strict';
import { test } from 'node:test';
import { execFile } from 'node:child_process';
import { once } from 'node:events';
import { get } from 'node:http';
import { mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { tmpdir } from 'node:os';
import { promisify } from 'node:util';
import { createAdminServer, createPublicServer } from '../server/http.js';
import { openState } from '../server/state.js';
import { fakeSourceRequest, origin, origins, videoSource, subtitleSource } from './fixtures.js';

async function serve(t, server) {
  await once(server.listen(0, '127.0.0.1'), 'listening');
  t.after(() => new Promise(resolve => server.close(resolve)));
  return 'http://127.0.0.1:' + server.address().port;
}

test('panel CRUD, kaynak testi, yayın ve başarısız kontrolde disk geri dönüşü', async t => {
  const folder = await mkdtemp(join(tmpdir(), 'nuvio-http-'));
  t.after(() => rm(folder, { recursive: true, force: true }));
  const path = join(folder, 'state.json');
  const state = await openState(path);
  let down = false;
  const env = { SUBDL_API_KEY: 'private-key' };
  const request = (url, options) => {
    if (down && url === videoSource.url) throw new Error('Kaynak kapalı');
    return fakeSourceRequest(url, options);
  };
  const admin = await serve(t, createAdminServer({ state, env, origins, request }));
  const manifest = JSON.parse(await readFile('manifest.json'));
  const tvManifest = JSON.parse(await readFile('tv/manifest.json'));
  const providers = new Map([['/' + manifest[0].filename, await readFile(manifest[0].filename, 'utf8')]]);
  const publicUrl = await serve(t, createPublicServer({ state, manifest, tvManifest, providers, baseUrl: 'https://nuvio.example.org' }));
  const headers = { 'X-Nuviotrlns-Admin': '1', 'Content-Type': 'application/json' };
  const mutate = (route, method, data) => fetch(admin + '/api/' + route, { method, headers, body: JSON.stringify(data) });
  assert.equal((await fetch(admin + '/api/refresh', { method: 'POST' })).status, 403);
  assert.equal((await fetch(admin + '/api/state', { headers: { Origin: 'https://other.example.org' } })).status, 403);
  const forgedHostStatus = await new Promise((resolve, reject) => {
    get(admin + '/api/state', { headers: { Host: 'elsewhere.example.org' } }, response => {
      response.resume();
      resolve(response.statusCode);
    }).on('error', reject);
  });
  assert.equal(forgedHostStatus, 403);
  assert.equal((await mutate('sources', 'POST', videoSource)).status, 200);
  assert.equal((await mutate('sources', 'POST', subtitleSource)).status, 200);
  assert.equal((await mutate('sources', 'POST', videoSource)).status, 400);
  const modified = { ...videoSource, name: 'Güncellenen arşiv' };
  assert.equal((await mutate('sources/video', 'PUT', modified)).status, 200);
  const tested = await (await mutate('sources/video/test', 'POST')).json();
  assert.equal(tested.result.status, 'ok');
  assert.equal(tested.videos, 0);
  const refresh = await (await mutate('refresh', 'POST')).json();
  assert.equal(refresh.ok, true);
  assert.equal(refresh.videos, 4);
  assert.equal(refresh.subtitles, 1);
  const catalogResponse = await fetch(publicUrl + '/catalog.json');
  assert.equal(catalogResponse.headers.get('Access-Control-Allow-Origin'), '*');
  const catalog = await catalogResponse.json();
  assert.equal(catalog.videos[0].source, modified.name);
  assert.equal((await fetch(publicUrl + '/api/state')).status, 404);
  assert.equal((await fetch(publicUrl + '/addon/manifest.json')).status, 200);
  assert.equal((await fetch(publicUrl + '/manifest.json')).status, 200);
  const tvUrl = publicUrl + '/tv/manifest.json';
  assert.deepEqual(await (await fetch(tvUrl)).json(), tvManifest);
  const tvProviderUrl = new URL(tvManifest.scrapers[0].filename, tvUrl);
  const tvHead = await fetch(tvProviderUrl, { method: 'HEAD' });
  assert.equal(tvHead.status, 200);
  assert.ok(Number(tvHead.headers.get('Content-Length')) > 0);
  assert.match(await (await fetch(publicUrl + '/' + manifest[0].filename)).text(), /https:\/\/nuvio.example.org\/catalog.json/);
  assert.equal((await (await fetch(publicUrl + '/addon/subtitles/movie/tt0000042.json')).json()).subtitles[0].url, origin + '/film.srt');

  down = true;
  const failed = await (await mutate('refresh', 'POST')).json();
  assert.equal(failed.ok, false);
  assert.equal(failed.health.video.status, 'failed');
  assert.equal(failed.refreshedAt, refresh.refreshedAt);
  assert.deepEqual((await openState(path)).read().catalog, catalog);
  assert.ok(!(await readFile(path, 'utf8')).includes(env.SUBDL_API_KEY));
  assert.ok(!(await (await fetch(admin + '/api/state')).text()).includes(env.SUBDL_API_KEY));

  assert.equal((await mutate('sources/video', 'DELETE')).status, 200);
  const exported = await (await fetch(admin + '/api/export')).json();
  assert.deepEqual(exported.map(item => item.id), ['subtitle']);
  const withoutVideos = await (await mutate('refresh', 'POST')).json();
  assert.equal(withoutVideos.videos, 0);
  assert.equal(withoutVideos.subtitles, 1);
});

test('yayımlama komutu hatalı konfigurasyonda önceki dosyayı değiştirmez', async t => {
  const folder = await mkdtemp(join(tmpdir(), 'nuvio-cli-'));
  t.after(() => rm(folder, { recursive: true, force: true }));
  const sourcesPath = join(folder, 'sources.json');
  const catalogPath = join(folder, 'catalog.json');
  const before = '{"schema":1,"videos":[],"subtitles":[]}\n';
  await writeFile(sourcesPath, JSON.stringify([{ ...videoSource, rightsConfirmed: false }]));
  await writeFile(catalogPath, before);
  const env = { ...process.env, CATALOG_SOURCES_FILE: sourcesPath, CATALOG_FILE: catalogPath, SOURCE_ORIGINS: origin };
  const run = () => promisify(execFile)(process.execPath, ['server/update.js'], { env });
  await assert.rejects(run(), error => error.code === 1);
  assert.equal(await readFile(catalogPath, 'utf8'), before);
  await writeFile(sourcesPath, '[]');
  await run();
  assert.equal(await readFile(catalogPath, 'utf8'), before);
});

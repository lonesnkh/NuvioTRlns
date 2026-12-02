import { readFile } from 'node:fs/promises';
import { once } from 'node:events';
import { sourceOrigins } from './model.js';
import { openState, readJson } from './state.js';
import { createAdminServer, createPublicServer } from './http.js';
import { checkAndPublish } from './catalog.js';
import { createSubtitleServices } from './subtitles/services.js';
import { createSubtitleGateway } from './subtitles/gateway.js';
import { lanBinding } from './lan.js';

const env = process.env;

function port(value, fallback) {
  const number = Number(value ?? fallback);
  if (!Number.isInteger(number) || number < 1 || number > 65535) throw new Error('Port 1–65535 aralığında olmalı.');
  return number;
}

async function start() {
  const adminPort = port(env.ADMIN_PORT, 4173);
  const publicPort = port(env.PUBLIC_PORT, 4174);
  const host = env.PUBLIC_HOST || '127.0.0.1';
  const url = new URL(env.PUBLIC_BASE_URL || 'http://127.0.0.1:' + publicPort);
  if (!['http:', 'https:'].includes(url.protocol) || url.username || url.password || url.search || url.hash) {
    throw new Error('PUBLIC_BASE_URL sorgusuz bir HTTP(S) adresi olmalı.');
  }
  const baseUrl = url.href.replace(/\/+$/, '');
  const [state, manifest, tvManifest] = await Promise.all([
    openState(env.STATE_FILE || 'data/state.json'),
    readJson('manifest.json'),
    readJson('tv/manifest.json')
  ]);
  const providers = new Map(await Promise.all(manifest.map(async entry => {
    if (!/^providers\/[a-zA-Z0-9_.-]+\.js$/.test(entry.filename)) throw new Error('Provider dosya yolu geçersiz.');
    return ['/' + entry.filename, await readFile(entry.filename, 'utf8')];
  })));
  const origins = sourceOrigins(env.SOURCE_ORIGINS);
  const interval = Number(env.REFRESH_INTERVAL_MINUTES || 0);
  if (!Number.isInteger(interval) || interval < 0 || interval > 1440 || (interval > 0 && interval < 15)) {
    throw new Error('REFRESH_INTERVAL_MINUTES 0 veya 15–1440 arasında olmalı.');
  }
  const adapters = createSubtitleServices(env);
  const gateway = createSubtitleGateway(env, { adapters });
  let activeLanUrl;
  const admin = createAdminServer({ state, env, origins, gateway, adapters, lanBaseUrl: () => activeLanUrl });
  const publicServer = createPublicServer({ state, manifest, tvManifest, providers, baseUrl, gateway });
  await Promise.all([
    once(admin.listen(adminPort, '127.0.0.1'), 'listening'),
    once(publicServer.listen(publicPort, host), 'listening')
  ]);
  console.log('Yönetim paneli: http://127.0.0.1:' + adminPort);
  console.log('Nuvio eklentisi: ' + baseUrl + '/addon/manifest.json');
  if (env.PUBLIC_LAN_HOST || env.PUBLIC_LAN_CIDR) {
    try {
      if (!gateway) throw new Error('Önce otomatik altyazıyı etkinleştirin.');
      const lan = lanBinding(env.PUBLIC_LAN_HOST, env.PUBLIC_LAN_CIDR);
      const lanPort = port(env.PUBLIC_LAN_PORT, 4175);
      const lanUrl = 'http://' + lan.host + ':' + lanPort;
      const lanServer = createPublicServer({ state, providers: new Map(), baseUrl: lanUrl, gateway, lan });
      await once(lanServer.listen(lanPort, lan.host), 'listening');
      activeLanUrl = lanUrl;
      console.log('Yerel ağ kurulum sayfası: http://127.0.0.1:' + adminPort + '/addon-kurulum');
    } catch (error) {
      console.error('Yerel ağ eklentisi başlatılamadı: ' + (error.code || error.message));
    }
  }
  if (interval) {
    async function refreshLater() {
      try {
        const { sources, catalog } = state.read();
        if (sources.length || catalog.videos.length || catalog.subtitles.length) {
          const { ok } = await checkAndPublish(state, origins);
          console.log(ok ? 'Otomatik katalog kontrolü başarılı.' : 'Otomatik kontrol başarısız. Önceki katalog korundu.');
        }
      } catch {
        console.error('Otomatik kontrol yapılandırması veya durum dosyası okunamadı/yazılamadı.');
      } finally {
        setTimeout(refreshLater, interval * 60_000).unref();
      }
    }
    setTimeout(refreshLater, interval * 60_000).unref();
  }
}

start().catch(error => {
  console.error('Sunucu başlatılamadı: ' + (error.code || error.message));
  process.exit(1);
});

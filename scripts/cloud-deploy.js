import fs from 'node:fs';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { parseEnv } from 'node:util';
import { videoFeedConfig } from '../worker/video-feeds.js';
import { providerConfig } from '../worker/video-providers.js';

const env = parseEnv(fs.readFileSync('.env', 'utf8'));
const mediaKeys = ['SUBDL_API_KEY', 'SUBSOURCE_API_KEY', 'OPENSUBTITLES_API_KEY',
  'OPENSUBTITLES_USERNAME', 'OPENSUBTITLES_PASSWORD', 'TMDB_READ_TOKEN'];
const allow = [...mediaKeys, 'SUPABASE_URL', 'SUPABASE_PUBLISHABLE_KEY', 'CLOUDFLARE_WORKER_URL'];
const secret = Object.fromEntries(allow.map(key => [key, env[key]]));
let temporary;
let staging;
try {
  for (const key of allow) if (!secret[key]) throw new Error('Eksik ayar ' + key);
  const database = new URL(secret.SUPABASE_URL);
  const address = secret.CLOUDFLARE_WORKER_URL.trim();
  const origin = new URL(/^[a-z0-9.-]+(?:\/)?$/i.test(address) ? "https://" + address : address);
  if (!/^https:\/\/[a-z0-9]+\.supabase\.co(?:\/rest\/v1)?\/?$/.test(database.href)) throw new Error('Supabase adresi geçersiz.');
  if (!/^[a-z0-9]{32}$/.test(env.CLOUDFLARE_ACCOUNT_ID) ||
      !/^[a-z0-9][a-z0-9-]{0,62}$/.test(env.CLOUDFLARE_WORKER_NAME) ||
      !origin.href.startsWith('https://' + env.CLOUDFLARE_WORKER_NAME + '.') ||
      !origin.hostname.endsWith('.workers.dev') || origin.pathname !== '/' || origin.search || origin.hash) {
    throw new Error('Worker adı, hesabı veya adresi geçersiz.');
  }
  secret.SUPABASE_URL = database.origin;
  secret.CLOUDFLARE_WORKER_URL = origin.origin;
  if (env.VIDEO_CATALOG_ENABLED === 'true') {
    const raw = env.VIDEO_FEEDS_FILE
      ? JSON.parse(fs.readFileSync(env.VIDEO_FEEDS_FILE, 'utf8')) : { schema: 1, feeds: [] };
    if (env.VIDEO_PREFERRED_AUDIO) raw.selectedAudio = env.VIDEO_PREFERRED_AUDIO;
    const config = videoFeedConfig(raw);
    if (!config.feeds.length) throw Error('Worker için etkin video kaynağı yok.');
    secret.VIDEO_FEED_CONFIG = JSON.stringify({ schema: 1, includeSample: config.includeSample, selectedAudio: config.selectedAudio,
      feeds: config.feeds.filter(feed => feed.url).map(({ key, ...feed }) => feed) });
    if (Buffer.byteLength(secret.VIDEO_FEED_CONFIG) > 4800) throw Error('Worker video kaynak ayarları çok büyük.');
    secret.VIDEO_CATALOG = 'disabled';
  } else if (env.VIDEO_CATALOG_ENABLED === 'false') {
    secret.VIDEO_FEED_CONFIG = 'disabled';
    secret.VIDEO_CATALOG = 'disabled';
    secret.VIDEO_QUERY_CONFIG = 'disabled';
  }
  if (env.VIDEO_QUERY_CONFIG_FILE && env.VIDEO_CATALOG_ENABLED !== 'false') {
    const providers = providerConfig(JSON.parse(fs.readFileSync(env.VIDEO_QUERY_CONFIG_FILE, 'utf8')));
    secret.VIDEO_QUERY_CONFIG = JSON.stringify({ schema: 1, providers });
    if (Buffer.byteLength(secret.VIDEO_QUERY_CONFIG) > 4800) throw Error('Worker sağlayıcı ayarları çok büyük.');
  }
  if (['true', 'false'].includes(env.TMDB_CATALOG_ENABLED)) secret.TMDB_CATALOG_ENABLED = env.TMDB_CATALOG_ENABLED;
  if (['true', 'false'].includes(env.FAMILY_SYNC_ENABLED)) secret.FAMILY_SYNC_ENABLED = env.FAMILY_SYNC_ENABLED;

  fs.mkdirSync('.wrangler', { recursive: true });
  staging = path.resolve(fs.mkdtempSync(path.join('.wrangler', 'deploy-')));
  const child = { ...process.env,
    CLOUDFLARE_ACCOUNT_ID: env.CLOUDFLARE_ACCOUNT_ID, CLOUDFLARE_LOAD_DEV_VARS_FROM_DOT_ENV: 'false',
    WRANGLER_SEND_METRICS: 'false', WRANGLER_LOG: 'log', WRANGLER_LOG_PATH: path.join(staging, 'publish.log'),
    FORCE_COLOR: '0' };
  delete child.CLOUDFLARE_API_TOKEN;
  const wrangler = (...args) => spawnSync(process.execPath, ['node_modules/wrangler/bin/wrangler.js', ...args],
    { env: child, encoding: 'utf8', maxBuffer: 1024 * 1024, timeout: 100000, windowsHide: true });
  const who = wrangler('whoami');
  if (who.status !== 0 || !who.stdout.includes(env.CLOUDFLARE_ACCOUNT_ID)) {
    throw new Error('Wrangler hesabı doğrulanamadı.');
  }
  if (process.argv.includes('--verify')) {
    for (const [route, expected] of [['/healthz', 200], ['/family', 200], ['/manifest.json', 404]]) {
      const response = await fetch(origin.origin + route, { redirect: 'error', signal: AbortSignal.timeout(15000) });
      await response.body?.cancel();
      console.log(route + ' HTTP ' + response.status);
      if (response.status !== expected) process.exitCode = 1;
    }
  } else {
    temporary = path.join(staging, 'secrets.json');
    fs.writeFileSync(temporary, JSON.stringify(secret), { mode: 0o600, flag: 'wx' });
    const publish = wrangler('deploy', '--name', env.CLOUDFLARE_WORKER_NAME, '--keep-vars', '--secrets-file', temporary);
    if (publish.status !== 0) {
      const output = publish.stdout + publish.stderr;
      const codes = [...new Set([...output.matchAll(/\[code: (\d+)\]/g)].map(match => match[1]))];
      const hint = /authentication error/i.test(output) ? ' Cloudflare yetkisi yetersiz.' : '';
      throw new Error('Worker yayını başarısız.' + hint + (codes.length ? ' Cloudflare kodu ' + codes.join(',') : ''));
    }
    const status = { true: 'etkin', false: 'kapalı' }[env.VIDEO_CATALOG_ENABLED] ?? 'değiştirilmedi';
    console.log('Worker HTTPS yayını tamamlandı. Aile video kataloğu: ' + status);
  }
} catch (error) {
  const safe = error.message;
  console.error(/^(?:Eksik ayar |Cloudflare |Worker |Wrangler |Supabase )/u.test(safe) ? safe : 'Worker işlemi başarısız.');
  process.exitCode = 1;
} finally {
  if (temporary && fs.existsSync(temporary)) fs.unlinkSync(temporary);
  const log = staging && path.join(staging, 'publish.log');
  if (log && fs.existsSync(log)) fs.unlinkSync(log);
  if (staging) fs.rmdirSync(staging);
}

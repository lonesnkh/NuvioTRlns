import { Buffer } from 'node:buffer';
import { timingSafeEqual } from 'node:crypto';
import { addonRequest } from '../server/addon.js';
import { subtitleHints } from '../server/subtitles/match.js';
import { bytes } from '../server/subtitles/transport.js';
import { cloudState, FamilyState } from './state.js';
import { cloudSubtitles, dayGate, digest, gate } from './subtitles.js';
import { supabaseApi } from './supabase.js';
import { page, client } from './page.js';
import { cloudVideoCatalog, playbackStreams } from './video.js';
import { configuredVideoFeeds } from './video-feeds.js';
import { VideoLibrary, browseVideoCatalog, catalogForMedia, catalogStatus, refreshCatalogBatch } from './video-library.js';
import { familyCatalogs, familyCatalogRequest, familyCatalogResponse } from './family-catalog.js';
import { configuredProviders, resolveDynamicVideos, resolveMedia } from './video-providers.js';
import { providerHealthBias, providerHealthStatus } from './provider-health.js';
import { nativeAsset, nativeRepository } from './native-repository.js';
import { discoveryCatalogs, discoveryRequest, discoveryResponse } from './tmdb-discovery.js';
import { syncArguments } from './family-sync.js';
import { manageProfiles, profileSync } from './profiles.js';

export { FamilyState, VideoLibrary };

const defaultHeaders = { 'Cache-Control': 'private, no-store', 'Referrer-Policy': 'no-referrer',
  'X-Content-Type-Options': 'nosniff' };
const addonHeaders = { ...defaultHeaders, 'Access-Control-Allow-Origin': '*' };
const json = (body, status = 200, headers = defaultHeaders) => Response.json(body, { status, headers });
const limited = () => json({ error: 'İstek sınırı doldu. Daha sonra tekrar deneyin.' }, 429, { ...defaultHeaders, 'Retry-After': '60' });
const denied = () => json({ error: 'Erişim izni gerekli.' }, 403);
const missing = () => json({ error: 'Bulunamadı.' }, 404);
const familyUnavailable = () => json({ error: 'Aile bağlantısı geçici olarak kullanılamıyor.' }, 503);

function sharedFamily(value) {
  try {
    const config = JSON.parse(value);
    if (/^[a-f0-9]{64}$/.test(config.keyHash) &&
        /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(config.account) &&
        /^[A-Za-z0-9_-]{43}$/.test(config.addonToken)) return config;
  } catch { }
  return null;
}

const manifest = { id: 'org.nuviotrlns.family', version: '0.2.0', name: 'NuvioTRlns Aile',
  description: 'Davetli aile üyeleri için Türkçe altyazılar.', resources: ['subtitles'],
  types: ['movie', 'series'], idPrefixes: ['tt', 'tmdb:'], catalogs: [] };

async function credentials(request, max = 4096) {
  if (!request.headers.get('Content-Type')?.startsWith('application/json')) return null;
  try { return JSON.parse((await bytes(request, max)).toString('utf8')); }
  catch { return null; }
}

export function createWorker(deps = {}) {
  const fetcher = deps.fetcher ?? fetch;
  const stateFactory = deps.state ?? cloudState;
  return {
    scheduled(controller, env, context) {
      context.waitUntil(refreshCatalogBatch(env, configuredVideoFeeds(env.VIDEO_FEED_CONFIG), controller.scheduledTime)
        .catch(() => console.warn('Video kataloğu güncellenemedi; önceki kayıtlar korundu.')));
    },
    async fetch(request, env, context) {
      try {
        const url = new URL(request.url);
        const path = url.pathname;
        const method = request.method;
        if (path === '/healthz' && method === 'GET') return json({ status: 'ok', runtime: 'workers' });
        if (path === '/family' && method === 'GET') return new Response(page, { headers: {
          ...defaultHeaders, 'Content-Type': 'text/html; charset=utf-8', 'Cross-Origin-Resource-Policy': 'same-origin',
          'Content-Security-Policy': "default-src 'none'; script-src 'self'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'"
        } });
        if (path === '/family-client.js' && method === 'GET') return new Response(client, { headers: {
          ...defaultHeaders, 'Content-Type': 'text/javascript; charset=utf-8'
        } });
        const privateAddon = /^\/p\/([a-zA-Z0-9_-]{43})(\/addon\/.*)$/.exec(path);
        const familyApi = /^\/family\/(session|password|addon-link|video-status)$/.test(path);
        const syncEnabled = env.FAMILY_SYNC_ENABLED === 'true';
        const profilesEnabled = syncEnabled && env.FAMILY_PROFILES_ENABLED === 'true';
        const profileRoute = profilesEnabled && path === '/family/profiles';
        const syncRoute = syncEnabled && /^\/family\/sync\/(read|write|refresh)$/.exec(path)?.[1];
        const publicStream = path.startsWith('/provider/v1/stream/') && method === 'GET'
          ? addonRequest('/addon' + path.slice('/provider/v1'.length)) : null;
        const sources = configuredProviders(env.VIDEO_QUERY_CONFIG);
        const publicSources = sources.filter(source => source.public);
        const publicNative = method === 'GET' && nativeAsset(path);
        if (!privateAddon && !familyApi && !syncRoute && !profileRoute && !((publicStream || publicNative) && publicSources.length)) return missing();
        const origin = new URL(env.CLOUDFLARE_WORKER_URL);
        if (origin.protocol !== 'https:' || origin.origin !== url.origin) return missing();
        if (publicNative) return await nativeRepository(path, origin.origin);
        const ip = request.headers.get('CF-Connecting-IP') || 'unknown';
        const ipKey = (await digest(ip)).slice(0, 24);
        const state = stateFactory(env);
        const waitUntil = context?.waitUntil.bind(context);
        const feedConfig = configuredVideoFeeds(env.VIDEO_FEED_CONFIG);
        if (publicStream) {
          if (!publicStream.key) return json(publicStream.empty, 200, addonHeaders);
          if (!await state.claim(gate('public-video:' + ipKey, 6), dayGate('public-video-requests', 160))) return limited();
          const [videos, bias] = await Promise.all([
            resolveDynamicVideos(publicSources, publicStream.key, env, state, fetcher, { publicAccess: true, waitUntil }),
            providerHealthBias(state, publicSources, 'public')
          ]);
          return json({ streams: await playbackStreams({ videos }, publicStream, state, fetcher, true, bias) }, 200, addonHeaders);
        }
        const db = supabaseApi(env, fetcher);
        const bearer = () => /^Bearer ([a-zA-Z0-9._-]{20,4096})$/.exec(request.headers.get('Authorization') ?? '')?.[1];

        if (profileRoute) {
          if (method !== 'POST' || request.headers.get('Origin') !== origin.origin || !bearer()) return denied();
          if (!await state.claim(gate('profile:' + ipKey, 25), dayGate('profile-requests', 300))) return limited();
          const result = await manageProfiles(db, state, env.FAMILY_ACCESS_AUTH_KEY, bearer(), await credentials(request));
          return json(result.data, result.status);
        }

        if (syncRoute) {
          if (method !== 'POST' || request.headers.get('Origin') !== origin.origin) return denied();
          const access = bearer();
          if (syncRoute !== 'refresh' && !access) return denied();
          if (!await state.claim(gate('sync:' + ipKey, 45), dayGate('sync-requests', 3500))) return limited();
          const data = await credentials(request, 10 * 1024);
          if (syncRoute === 'refresh') {
            if (typeof data?.refresh !== 'string' || !/^[A-Za-z0-9._~-]{8,2048}$/.test(data.refresh)) return denied();
            const result = await db.refreshSync(data.refresh);
            return result?.sync ? json(result) : denied();
          }
          const args = syncArguments(syncRoute, data);
          if (!args) return json({ error: 'Senkronizasyon isteği geçersiz.' }, 400);
          if (Object.hasOwn(data, 'profileTicket')) {
            if (!profilesEnabled) return denied();
            const result = await profileSync(db, env.FAMILY_ACCESS_AUTH_KEY, access, syncRoute, args, data.profileTicket);
            return json(result.data, result.status);
          }
          const result = await db.sync(syncRoute, args, access);
          if (result.ok) return json(syncRoute === 'read' ? { items: result.data } : result.data);
          if (result.status === 400) return json({ error: 'Senkronizasyon verisi geçersiz.' }, 400);
          if ([401, 403].includes(result.status)) return denied();
          return json({ error: 'Senkronizasyon geçici olarak kullanılamıyor.' }, 503);
        }

        if (familyApi) {
          if (!['POST', 'DELETE'].includes(method) || request.headers.get('Origin') !== origin.origin) return denied();
          if (!await state.claim(gate('account:' + ipKey, 15), dayGate('account-requests', 400))) return limited();
          const access = bearer();
          const shared = sharedFamily(env.FAMILY_ACCESS_CONFIG);
          const sharedManifest = shared ? origin.origin + '/p/' + shared.addonToken + '/addon/manifest.json' : null;
          const sharedReady = async () => await db.ownerForLink(await digest(shared.addonToken)) === shared.account;
          if (path === '/family/session' && method === 'POST') {
            const body = await credentials(request);
            if (body && (Object.hasOwn(body, 'familyKey') || Object.hasOwn(body, 'pairingCode'))) {
              const key = body.familyKey ?? body.pairingCode;
              if (!shared || typeof key !== 'string' || !/^[a-f0-9]{56}$/i.test(key) ||
                  Object.hasOwn(body, 'email') || Object.hasOwn(body, 'password') ||
                  (Object.hasOwn(body, 'familyKey') && Object.hasOwn(body, 'pairingCode'))) return denied();
              const keyHash = await digest(key.toLowerCase());
              if (!timingSafeEqual(Buffer.from(keyHash, 'hex'), Buffer.from(shared.keyHash, 'hex'))) return denied();
              if (!syncEnabled || !await sharedReady()) return familyUnavailable();
              if (!await state.claim(dayGate('shared-family-activation', 24))) return limited();
              const session = await db.openFamilySession(shared.account);
              return session ? json({ ...session, addonUrl: sharedManifest }) : familyUnavailable();
            }
            if (typeof body?.email !== 'string' || body.email.length > 256 ||
                typeof body.password !== 'string' || body.password.length < 1 || body.password.length > 200) return denied();
            const session = await db.login(body.email.trim(), body.password, syncEnabled && body.sync === true);
            return session ? json(session) : denied();
          }
          if (!access) return denied();
          if (path === '/family/video-status' && method === 'POST') {
            if (!await db.memberActive(access)) return denied();
            const [catalog, health] = await Promise.all([catalogStatus(env, feedConfig),
              providerHealthStatus(state, sources).catch(() => null)]);
            return json({ ...catalog, providerHealth: health });
          }
          if (path === '/family/password' && method === 'POST') {
            const body = await credentials(request);
            return typeof body?.password === 'string' && body.password.length >= 12 && body.password.length <= 200 &&
              await db.setPassword(access, body.password) ? json({ ok: true }) : denied();
          }
          if (path !== '/family/addon-link') return missing();
          if (method === 'DELETE') return await db.revokeLinks(access) ? json({ ok: true }) : denied();
          if (shared) {
            const body = await credentials(request);
            if (body && typeof body === 'object' && !Array.isArray(body) && Object.keys(body).length === 0 &&
                await db.accountForToken(access) === shared.account) {
              return await sharedReady() ? json({ url: sharedManifest }) : familyUnavailable();
            }
          }
          const secret = Buffer.from(crypto.getRandomValues(new Uint8Array(32))).toString('base64url');
          const expiry = await db.issueLink(access, await digest(secret));
          return expiry ? json({ url: origin.origin + '/p/' + secret + '/addon/manifest.json', expiry }) : denied();
        }

        if (!['GET', 'HEAD'].includes(method)) return missing();
        const addonPath = privateAddon[2];
        const identityPath = addonPath.startsWith('/addon/identity/');
        const identity = identityPath ? addonRequest(addonPath.replace('/addon/identity/', '/addon/stream/'))?.key : null;
        const file = /^\/addon\/file\/([0-9a-f]{64})\/(auto|0|[1-9]\d?)\.(vtt|srt|ass|ssa)$/.exec(addonPath);
        const route = addonRequest(addonPath);
        const videos = cloudVideoCatalog(env.VIDEO_CATALOG);
        const hasCatalog = !!feedConfig?.feeds.length || !!videos;
        const videoEnabled = !!feedConfig || hasCatalog || sources.length > 0;
        const videoRoute = videoEnabled && route?.resource === 'stream';
        const catalogRoute = hasCatalog && familyCatalogRequest(addonPath);
        const discoveryEnabled = env.TMDB_CATALOG_ENABLED === 'true' && !!env.TMDB_READ_TOKEN;
        const discoveryRoute = discoveryEnabled && discoveryRequest(addonPath);
        if ((!route?.key || route.resource !== 'subtitles') && !videoRoute && !catalogRoute && !discoveryRoute && !file &&
            addonPath !== '/addon/manifest.json' && !identity) return missing();
        const isManifest = addonPath === '/addon/manifest.json';
        if (!await (isManifest ? state.claim(gate('manifest:' + ipKey, 20), dayGate('manifest-requests', 300))
          : state.claim(gate('edge:' + ipKey, 60), dayGate('link-verifications', 2500)))) return limited();
        const owner = await db.ownerForLink(await digest(privateAddon[1]));
        if (!owner) return missing();
        if (identity) {
          if (!env.TMDB_READ_TOKEN) return familyUnavailable();
          const key = 'identity:' + JSON.stringify(identity);
          const cached = await state.get(key);
          if (cached) return json(cached);
          if (!await state.claim(gate('identity:' + owner, 16), dayGate('identity-misses', 160))) return limited();
          const match = await resolveMedia(identity, env, fetcher, 6000);
          if (!match) return missing();
          const suffix = match.type === 'tv' ? ':' + match.season + ':' + match.episode : '';
          const result = { imdb: match.imdbId + suffix, tmdb: 'tmdb:' + match.tmdbId + suffix };
          await state.put(key, result, 24 * 60 * 60_000);
          return json(result);
        }
        if (isManifest) return json(videoEnabled || discoveryEnabled ? {
          ...manifest, version: discoveryEnabled ? '0.6.0' : '0.5.0',
          resources: ['subtitles', ...(videoEnabled ? ['stream'] : []), ...(hasCatalog || discoveryEnabled ?
            ['catalog', { name: 'meta', types: manifest.types,
              idPrefixes: [...(hasCatalog ? ['tt'] : []), ...(discoveryEnabled ? ['tmdb:'] : [])] }] : [])],
          catalogs: [...(hasCatalog ? familyCatalogs : []), ...(discoveryEnabled ? discoveryCatalogs : [])]
        } : manifest, 200, addonHeaders);
        const workload = discoveryRoute || catalogRoute ? 'catalog' : videoRoute ? 'video' : 'subtitles';
        const memberBudget = 'member:' + workload + ':' + owner;
        if (!await state.claim(gate(memberBudget, 36), dayGate(memberBudget, 180))) return limited();
        if (discoveryRoute) {
          if (method === 'HEAD') return new Response(null, { headers: addonHeaders });
          const result = await discoveryResponse(discoveryRoute, env, state, fetcher, owner);
          return json(result, 200, addonHeaders);
        }
        if (catalogRoute) {
          if (method === 'HEAD') return new Response(null, { headers: addonHeaders });
          const rows = await browseVideoCatalog(env, feedConfig, catalogRoute, videos);
          return json(familyCatalogResponse(rows, catalogRoute), 200, addonHeaders);
        }
        if (videoRoute) {
          if (method === 'HEAD') return new Response(null, { headers: addonHeaders });
          if (!route.key) return json(route.empty, 200, addonHeaders);
          if (!await state.claim(gate('video-member:' + owner, 12), dayGate('video-queries', 350))) return limited();
          const [catalog, dynamic, bias] = await Promise.all([
            catalogForMedia(env, feedConfig, route.key, videos),
            resolveDynamicVideos(sources, route.key, env, state, fetcher, { waitUntil }).catch(() => []),
            providerHealthBias(state, sources)
          ]);
          return json({ streams: await playbackStreams({ ...catalog, videos: [...(catalog?.videos ?? []), ...dynamic] },
            route, state, fetcher, false, bias) }, 200, addonHeaders);
        }
        const subtitles = cloudSubtitles(env, state, fetcher);
        if (file) {
          const track = await subtitles.file(owner, file[1], file[2], file[3], method === 'HEAD');
          if (track === false) return limited();
          if (!track) return missing();
          return new Response(method === 'HEAD' ? null : track.content, { headers: { ...addonHeaders, 'Content-Type': track.type } });
        }
        if (method === 'HEAD') return new Response(null, { headers: addonHeaders });
        const base = origin.origin + '/p/' + privateAddon[1] + '/addon';
        const tracks = await subtitles.search(owner, route.key, subtitleHints(route.extras), base);
        return tracks ? json({ subtitles: tracks }, 200, addonHeaders) : limited();
      } catch (error) {
        if (error instanceof URIError) return missing();
        return json({ error: 'Hizmet şu anda erişilebilir değil.' }, 503);
      }
    }
  };
}

export default createWorker();

import { cleanUrl, normalizeFeed, sourceOrigins } from '../server/model.js';
import { bytes, getJson } from '../server/subtitles/transport.js';
import { videoIdentity } from '../server/video/identity.js';
import { dayGate, digest } from './subtitles.js';
import { providerHealthKey } from './provider-health.js';

const imdb = /^tt\d{7,12}$/;
const minute = 60_000;

export function providerConfig(value) {
  if (value?.schema !== 1 || !Array.isArray(value.providers) || value.providers.length > 4) {
    throw Error('Video sağlayıcı yapılandırması geçersiz.');
  }
  const seen = new Set();
  return value.providers.map(source => {
    if (!source || typeof source.id !== 'string' || !/^[a-z0-9][a-z0-9-]{0,39}$/.test(source.id) || seen.has(source.id) ||
        !['json', 'stremio', 'html-json'].includes(source.adapter) || source.rightsConfirmed !== true ||
        typeof source.name !== 'string' || !source.name.trim() || source.name.length > 80 ||
        /[\u0000-\u001f\u007f]/.test(source.name) ||
        (source.public !== undefined && typeof source.public !== 'boolean') ||
        !Array.isArray(source.origins) || !source.origins.length || source.origins.length > 8 ||
        source.origins.some(origin => typeof origin !== 'string' || origin.includes(','))) {
      throw Error('Video sağlayıcı yapılandırması geçersiz.');
    }
    seen.add(source.id);
    const origins = [...sourceOrigins(source.origins.join(','))].sort();
    const url = cleanUrl(source.url, new Set(origins));
    if (source.adapter === 'stremio' && !url.endsWith('/manifest.json')) throw Error('Stremio manifest adresi geçersiz.');
    return { id: source.id, name: source.name.trim(), adapter: source.adapter, url, origins,
      rightsConfirmed: true, public: source.public === true };
  });
}

let previous;
let configured = [];
export function configuredProviders(raw) {
  if (raw !== previous) {
    previous = raw;
    try { configured = providerConfig(JSON.parse(raw)); }
    catch { configured = []; }
  }
  return configured;
}

export async function resolveMedia(media, env, fetcher, timeout = 1600) {
  const signal = AbortSignal.timeout(timeout);
  let tmdbId = media.tmdbId;
  if (!tmdbId && imdb.test(media.imdbId ?? '')) {
    const url = 'https://api.themoviedb.org/3/find/' + media.imdbId + '?external_source=imdb_id';
    const result = await getJson(fetcher, url, { headers: { Authorization: 'Bearer ' + env.TMDB_READ_TOKEN }, signal });
    const matches = result[media.type === 'movie' ? 'movie_results' : 'tv_results'];
    if (!Array.isArray(matches) || matches.length !== 1 ||
        !Number.isSafeInteger(matches[0].id) || matches[0].id < 1) return null;
    tmdbId = matches[0].id;
  }
  return tmdbId ? videoIdentity(env, fetcher, signal)({ ...media, tmdbId }) : null;
}

async function providerData(fetcher, url, signal, html = false) {
  const contentType = html ? /^text\/html(?:[; ]|$)/i : /^application\/(?:json|[a-z0-9.+-]+\+json)(?:[; ]|$)/i;
  const response = await fetcher(url, { redirect: 'manual', signal,
    headers: { Accept: html ? 'text/html' : 'application/json' } });
  if (response.status === 404 || response.status === 410) {
    await response.body?.cancel();
    return null;
  }
  if (!response.ok || !contentType.test(response.headers.get('content-type') ?? '')) {
    await response.body?.cancel();
    throw Error('provider-http');
  }
  const body = (await bytes(response, 32 * 1024)).toString('utf8');
  if (!html) return JSON.parse(body);
  const withoutComments = body.replace(/<!--[\s\S]*?(?:-->|$)/g, '');
  const pattern = /<script\s+type="application\/json"\s+id="nuviotrlns-streams"\s*>([\s\S]*?)<\/script>/gi;
  const records = [...withoutComments.matchAll(pattern)];
  if (records.length !== 1) throw Error('provider-html-data');
  return JSON.parse(records[0][1]);
}

export async function queryProvider(source, media, fetcher) {
  const signal = AbortSignal.timeout(1700);
  let entries;
  if (source.adapter === 'json' || source.adapter === 'html-json') {
    const url = new URL(source.url);
    for (const [key, value] of Object.entries(media)) url.searchParams.set(key, value);
    const data = await providerData(fetcher, url, signal, source.adapter === 'html-json');
    if (!data || (data.schema === 1 && data.rightsConfirmed === false)) return [];
    if (data.schema !== 1 || data.rightsConfirmed !== true || !Array.isArray(data.items) || data.items.length > 12 ||
        data.items.some(item => !item || item.imdbId !== media.imdbId ||
          Object.entries(media).some(([key, value]) => item[key] !== value))) throw Error('provider-media');
    entries = data.items;
  } else {
    const isSeries = media.type === 'tv';
    const type = isSeries ? 'series' : 'movie';
    const id = media.imdbId + (isSeries ? ':' + media.season + ':' + media.episode : '');
    const manifest = await providerData(fetcher, source.url, signal);
    const supports = (list, value) => list === undefined ||
      (Array.isArray(list) && list.some(entry => typeof entry === 'string' && value.startsWith(entry)));
    if (!manifest || !Array.isArray(manifest.types) || !manifest.types.includes(type) ||
        !Array.isArray(manifest.resources) || !manifest.resources.some(resource => resource === 'stream' ||
          (resource?.name === 'stream' && (resource.types === undefined ||
            (Array.isArray(resource.types) && resource.types.includes(type))) && supports(resource.idPrefixes, id))) ||
        !supports(manifest.idPrefixes, id)) return [];
    const url = source.url.slice(0, -'manifest.json'.length) + 'stream/' + type + '/' + id + '.json';
    const data = await providerData(fetcher, url, signal);
    if (!data) return [];
    if (!Array.isArray(data.streams) || data.streams.length > 40) throw Error('provider-streams');
    entries = data.streams.filter(row => row?.url && !row.infoHash && !row.ytId && !row.externalUrl &&
      !row.behaviorHints?.proxyHeaders).slice(0, 12).map(row => ({
      ...media, title: String(row.title || row.name || source.name).split(/\r?\n/)[0].slice(0, 160),
      quality: /\b(?:4320|2160|1440|1080|720|576|540|480|360|240)p\b/i.exec(row.title ?? '')?.[0],
      url: row.url, filename: row.behaviorHints?.filename,
      videoHash: row.behaviorHints?.videoHash, videoSize: row.behaviorHints?.videoSize
    }));
  }
  const origins = new Set(source.origins);
  return entries.flatMap(item => {
    try { return normalizeFeed({ schema: 1, items: [item] }, { kind: 'video', name: source.name }, origins); }
    catch { return []; }
  });
}

export async function resolveDynamicVideos(sources, media, env, state, fetcher, { publicAccess = false, waitUntil } = {}) {
  if (!sources.length || !env.TMDB_READ_TOKEN) return [];
  const scope = await digest(JSON.stringify(sources));
  const key = 'video:queries:v1:' + scope + ':' + await digest(JSON.stringify(media));
  const cached = await state.get(key);
  if (cached) return cached;
  if (!await state.claim(publicAccess ? dayGate('public-provider-cache-misses', 80) :
    dayGate('video-provider-cache-misses', 240))) return [];
  const identity = await resolveMedia(media, env, fetcher).catch(() => null);
  if (!identity) {
    await state.put(key, [], minute);
    return [];
  }
  const replies = await Promise.all(sources.map(async source => {
    const start = performance.now();
    const videos = await queryProvider(source, identity, fetcher).catch(() => null);
    return { videos, duration: Math.round(performance.now() - start) };
  }));
  const results = replies.flatMap(reply => reply.videos ?? []);
  const partial = replies.some(reply => reply.videos === null);
  await state.put(key, results, (partial || !results.length ? 2 : 10) * minute);
  if (state.recordProviderRuns) {
    const metrics = Promise.all(replies.map(async ({ videos, duration }, index) => ({
      source: await providerHealthKey(sources[index]),
      result: videos === null ? 'error' : videos.length ? 'success' : 'empty', duration
    }))).then(runs => state.recordProviderRuns(publicAccess ? 'public' : 'family', runs)).catch(() => null);
    if (waitUntil) waitUntil(metrics);
    else await metrics;
  }
  return results;
}

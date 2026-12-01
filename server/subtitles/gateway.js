import { randomUUID, timingSafeEqual } from 'node:crypto';
import { extension, subtitleFile } from './files.js';
import { prioritize } from './match.js';
import { createSubtitleServices, resolveImdb } from './services.js';

const TRACK_TTL = 20 * 60_000;

function save(map, key, value, max) {
  if (!map.has(key) && map.size >= max) map.delete(map.keys().next().value);
  map.set(key, value);
}

export function createSubtitleGateway(env, { adapters = createSubtitleServices(env), fetcher } = {}) {
  if (env.SUBTITLE_ONLINE_ENABLED !== 'true') return null;
  const token = env.SUBTITLE_ACCESS_TOKEN;
  if (!/^[a-zA-Z0-9_-]{32,128}$/.test(token ?? '')) throw new Error('SUBTITLE_ACCESS_TOKEN 32–128 karakter olmalı.');
  const prefix = '/p/' + token;
  const cache = new Map();
  const tracks = new Map();
  const downloads = new Map();
  const paused = new Map();
  const health = new Map();
  const searchBudget = new Map();
  let downloadBudget = [];
  let activeSearches = 0;
  let activeDownloads = 0;

  function note(provider, error) {
    const code = typeof error?.code === 'string' && /^[a-z0-9-]{1,35}$/.test(error.code) ? error.code : error ? 'network' : 'ok';
    health.set(provider, { code, checkedAt: new Date().toISOString() });
    if (['http-401', 'http-403', 'http-429'].includes(code)) paused.set(provider, Date.now() + 60_000);
  }

  return {
    prefix,
    identify(path) {
      const match = /^\/p\/([a-zA-Z0-9_-]{32,128})(\/addon\/.*)$/.exec(path);
      if (!match || match[1].length !== token.length || !timingSafeEqual(Buffer.from(match[1]), Buffer.from(token))) return null;
      return match[2];
    },
    health: () => Object.fromEntries(health),
    async search(media, hints, baseUrl) {
      const key = JSON.stringify([media, hints]);
      const date = Date.now();
      const addBase = promise => promise.then(rows => rows.map(row => ({ ...row, url: baseUrl + row.url })));
      const previous = cache.get(key);
      if (previous?.until > date) return addBase(previous.promise);
      if (activeSearches >= 4) return [];
      activeSearches++;
      const entry = { until: date + 30_000 };
      const promise = Promise.allSettled(adapters.map(async service => {
        const window = (searchBudget.get(service.id) ?? []).filter(time => date - time < 60_000);
        if (paused.get(service.id) > date || window.length >= 12) return [];
        searchBudget.set(service.id, [...window, date]);
        try {
          const target = service.id === 'subsource' ? await resolveImdb(media, env, fetcher) : media;
          const candidates = await service.search(target, hints);
          note(service.id);
          return candidates.slice(0, 40).map(candidate => ({ ...candidate, service: service.id, serviceName: service.name }));
        } catch (error) {
          note(service.id, error);
          throw error;
        }
      })).then(results => {
        const ranked = prioritize(results.flatMap(result => result.status === 'fulfilled' ? result.value : []), hints).slice(0, 10);
        entry.until = Date.now() + (results.some(result => result.status === 'rejected') ? 60_000 : 10 * 60_000);
        return ranked.map(candidate => {
          const id = randomUUID();
          save(tracks, id, { candidate, media, until: Date.now() + TRACK_TTL }, 1000);
          const ext = extension(candidate.filename) ?? 'srt';
          return { id, lang: 'tur', label: candidate.serviceName + ' · ' + candidate.match,
            url: prefix + '/addon/file/' + id + '.' + ext };
        });
      }).finally(() => { activeSearches--; });
      entry.promise = promise;
      save(cache, key, entry, 100);
      return addBase(promise);
    },
    async download(id) {
      const track = tracks.get(id);
      if (!track || track.until <= Date.now()) return null;
      if (downloads.has(id)) return downloads.get(id);
      const service = adapters.find(entry => entry.id === track.candidate.service);
      const date = Date.now();
      downloadBudget = downloadBudget.filter(time => date - time < 60_000);
      if (!service || paused.get(service.id) > date || activeDownloads >= 4 || downloadBudget.length >= 12) return null;
      downloadBudget.push(date);
      activeDownloads++;
      const promise = (async () => {
        try {
          const file = await subtitleFile(await service.download(track.candidate), track.candidate, track.media);
          return file;
        } catch (error) {
          note(service.id, error);
          downloads.delete(id);
          return null;
        } finally { activeDownloads--; }
      })();
      // At most 32 validated files of 2 MiB each, released on eviction or process restart.
      save(downloads, id, promise, 32);
      return promise;
    }
  };
}

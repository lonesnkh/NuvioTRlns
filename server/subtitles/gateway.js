import { randomUUID, timingSafeEqual } from 'node:crypto';
import { automaticWebVtt, extension, subtitleFile, subtitleMime } from './files.js';
import { manualOptions, rankCandidates } from './match.js';
import { selectSubtitle, untilAborted } from './selection.js';
import { createSubtitleServices, resolveImdb } from './services.js';

const TRACK_TTL = 20 * 60_000;
const AUTOMATIC_ATTEMPTS = 3;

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

  function addTrack(track, label) {
    const id = randomUUID();
    save(tracks, id, { ...track, until: Date.now() + TRACK_TTL }, 1600);
    return {
      id: track.alternatives ? 'auto-' + id : id, lang: 'tur', label,
      url: prefix + '/addon/file/' + id + '.' + track.ext
    };
  }

  function lookup(id) {
    const track = tracks.get(id);
    return track?.until > Date.now() ? track : null;
  }

  function downloadCandidate(id, track, signal) {
    if (downloads.has(id)) return downloads.get(id);
    const service = adapters.find(entry => entry.id === track.candidate.service);
    const date = Date.now();
    downloadBudget = downloadBudget.filter(time => date - time < 60_000);
    if (!service || paused.get(service.id) > date || activeDownloads >= 4 || downloadBudget.length >= 12) return null;
    downloadBudget.push(date);
    activeDownloads++;
    const promise = Promise.resolve().then(async () => {
      try {
        return await subtitleFile(await service.download(track.candidate, { signal }), track.candidate, track.media);
      } catch (error) {
        if (!signal?.aborted) note(service.id, error);
        downloads.delete(id);
        return null;
      } finally { activeDownloads--; }
    });
    save(downloads, id, promise, 32);
    return promise;
  }

  function downloadAutomatic(id, track) {
    if (downloads.has(id)) return downloads.get(id);
    if (track.retryAfter > Date.now()) return null;
    const budget = AbortSignal.timeout(14_000);
    const promise = selectSubtitle(track.alternatives, async candidate => {
      const entry = lookup(candidate);
      if (!entry) return null;
      const signal = AbortSignal.any([budget, AbortSignal.timeout(4400)]);
      const file = await untilAborted(downloadCandidate(candidate, entry, signal), signal);
      return file && automaticWebVtt(file);
    }, { signal: budget, maxAttempts: AUTOMATIC_ATTEMPTS }).then(result => result?.value ?? null)
      .catch(() => null).then(file => {
        if (!file) {
          track.retryAfter = Date.now() + 30_000;
          downloads.delete(id);
        }
        return file;
      });
    save(downloads, id, promise, 32);
    return promise;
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
        const ranked = rankCandidates(results.flatMap(result => result.status === 'fulfilled' ? result.value : []), hints, media);
        const format = candidate => candidate.playbackFormat ?? extension(candidate.filename) ?? 'srt';
        const playable = ranked.filter(candidate => ['srt', 'vtt'].includes(format(candidate)));
        const bestByService = new Map();
        for (const candidate of playable) {
          if (!bestByService.has(candidate.service)) bestByService.set(candidate.service, candidate);
        }
        const automatic = [...new Set([...bestByService.values(), ...playable])].slice(0, AUTOMATIC_ATTEMPTS);
        const manual = manualOptions(ranked).slice(0, 10);
        const rows = new Map([...new Set([...automatic, ...manual])].map(candidate => [
          candidate, addTrack({ candidate, media, ext: format(candidate) }, candidate.serviceName + ' · ' + candidate.match)
        ]));
        entry.until = Date.now() + (results.some(result => result.status === 'rejected') ? 60_000 : 10 * 60_000);
        const manualRows = manual.map(candidate => rows.get(candidate));
        if (!automatic.length) return manualRows;
        const alternatives = automatic.map(candidate => rows.get(candidate).id);
        return [addTrack({ alternatives, ext: 'vtt' }, 'Türkçe · Otomatik'), ...manualRows];
      }).finally(() => { activeSearches--; });
      entry.promise = promise;
      save(cache, key, entry, 100);
      return addBase(promise);
    },
    fileType(id, ext) {
      return lookup(id)?.ext === ext ? subtitleMime(ext) : null;
    },
    async download(id) {
      const track = lookup(id);
      if (!track) return null;
      return track.alternatives ? downloadAutomatic(id, track) : downloadCandidate(id, track);
    }
  };
}

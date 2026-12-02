import { createSubtitleServices, resolveImdb } from '../server/subtitles/services.js';
import { manualOptions, rankCandidates } from '../server/subtitles/match.js';
import { automaticWebVtt, extension, subtitleFile } from '../server/subtitles/files.js';
import { selectSubtitle } from '../server/subtitles/selection.js';

const MINUTE = 60_000;
const DAY = 1440 * MINUTE;
const LIMIT = 384 * 1024;
const searchLimits = { opensubtitles: 150, subdl: 150, subsource: 100 };
const downloadLimits = { opensubtitles: 8, subdl: 80, subsource: 80 };
const upstreamHosts = new Set(['api.opensubtitles.com', 'vip-api.opensubtitles.com', 'www.opensubtitles.com',
  'dl.opensubtitles.com', 's9.opensubtitles.com', 'api.subdl.com', 'dl.subdl.com', 'api.subsource.net',
  'dl.subsource.net', 'cdn.subsource.net', 'api.themoviedb.org']);

export const gate = (scope, limit, period = MINUTE) => ({ scope, limit, period });
export const dayGate = (scope, limit) => gate(scope, limit, DAY);

export async function digest(value) {
  const bytes = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(value));
  return [...new Uint8Array(bytes)].map(byte => byte.toString(16).padStart(2, '0')).join('');
}

function cloudFetch(fetcher, budget) {
  return async (value, options) => {
    const url = new URL(value);
    if (url.protocol !== 'https:' || !upstreamHosts.has(url.hostname)) throw Error('upstream');
    const signal = options.signal ? AbortSignal.any([options.signal, budget]) : budget;
    const response = await fetcher(url, { ...options, signal, redirect: 'manual' });
    if (!response.ok || !response.body) return response;
    if (Number(response.headers.get('content-length')) > LIMIT) {
      await response.body.cancel();
      return new Response(null, { status: 413 });
    }
    let size = 0;
    const body = response.body.pipeThrough(new TransformStream({
      transform(chunk, controller) {
        size += chunk.byteLength;
        if (size > LIMIT) controller.error(Error('upstream-size'));
        else controller.enqueue(chunk);
      }
    }));
    return new Response(body, { status: response.status, headers: response.headers });
  };
}

export function cloudSubtitles(env, state, underlyingFetch) {
  const format = candidate => candidate.playbackFormat ?? extension(candidate.filename) ?? 'srt';
  return {
    async search(owner, media, hints, base) {
      const group = await digest(JSON.stringify([media, hints]));
      const key = 'search:' + group;
      let data = await state.get(key);
      if (!data) {
        if (!await state.claim(gate('same-search:' + group, 1, 20_000), dayGate('searches', 220),
          dayGate('searches:' + owner, 60))) return null;
        const budget = AbortSignal.timeout(7600);
        const fetcher = cloudFetch(underlyingFetch, budget);
        const services = createSubtitleServices(env, fetcher);
        const results = await Promise.allSettled(services.map(async service => {
          if (!await state.claim(dayGate('search:' + service.id, searchLimits[service.id]))) return [];
          const key = service.id === 'subsource' ? await resolveImdb(media, env, fetcher) : media;
          return (await service.search(key, hints)).slice(0, 30)
            .map(row => ({ ...row, service: service.id, serviceName: service.name }));
        }));
        const ranked = rankCandidates(results.flatMap(result => result.status === 'fulfilled' ? result.value : []), hints, media);
        const playable = ranked.filter(row => ['srt', 'vtt'].includes(format(row)));
        const preferred = [...new Set(playable.map(row => row.service))].map(service => playable.find(row => row.service === service));
        const auto = [...new Set([...preferred, ...playable])].slice(0, 3);
        const manual = manualOptions(ranked).slice(0, 10);
        const candidates = [...new Set([...auto, ...manual])];
        data = { media, candidates, auto: auto.map(row => candidates.indexOf(row)), manual: manual.map(row => candidates.indexOf(row)) };
        if (!await state.put(key, data, ranked.length ? 120 * MINUTE : MINUTE)) return null;
      }
      const list = data.manual.map(index => {
        const row = data.candidates[index];
        return { id: group + '-' + index, lang: 'tur', label: row.serviceName + ' · ' + row.match,
          url: base + '/file/' + group + '/' + index + '.' + format(row) };
      });
      if (data.auto.length) list.unshift({ id: group + '-auto', lang: 'tur', label: 'Türkçe · Otomatik',
        url: base + '/file/' + group + '/auto.vtt' });
      return list;
    },

    async file(owner, group, choice, ext, head) {
      const data = await state.get('search:' + group);
      const auto = choice === 'auto';
      const row = data?.candidates[Number(choice)];
      if (!data || (auto ? (ext !== 'vtt' || !data.auto.length) :
          (!data.manual.includes(Number(choice)) || !row || format(row) !== ext))) return null;
      const cached = await state.get('file:' + group + ':' + choice);
      if (cached) return cached;
      if (head) {
        const type = { srt: 'application/x-subrip', vtt: 'text/vtt', ass: 'text/x-ass', ssa: 'text/x-ssa' };
        return { type: type[ext] + '; charset=utf-8', content: null };
      }
      if (!await state.claim(gate('same-file:' + group + ':' + choice, 1, 18_000), dayGate('downloads', 160),
        dayGate('downloads:' + owner, 40))) return false;
      const budget = AbortSignal.timeout(13_500);
      const services = createSubtitleServices(env, cloudFetch(underlyingFetch, budget));
      const load = async index => {
        const item = data.candidates[index];
        const service = services.find(entry => entry.id === item.service);
        if (!service || !await state.claim(dayGate('download:' + service.id, downloadLimits[service.id]))) return null;
        const signal = AbortSignal.any([budget, AbortSignal.timeout(4300)]);
        const downloaded = await service.download(item, { signal });
        const file = await subtitleFile(downloaded, item, data.media, { fileLimit: LIMIT, maxEntries: 60 });
        return auto ? automaticWebVtt(file) : file;
      };
      let file;
      try {
        file = auto ? (await selectSubtitle(data.auto, load, { signal: budget }))?.value : await load(Number(choice));
      } catch { return null; }
      if (!file) return null;
      await state.put('file:' + group + ':' + choice, file, 120 * MINUTE);
      return file;
    }
  };
}

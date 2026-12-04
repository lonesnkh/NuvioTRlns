import { getJson } from '../server/subtitles/transport.js';
import { dayGate, digest, gate } from './subtitles.js';

const catalogId = 'nuviotrlns-tmdb';
const trending = 'Bu hafta trend';
const types = ['movie', 'series'];
const maxPageSize = 20;
const categories = new Map([
  ['Popüler', {}], [trending, {}], ['Yeni çıkanlar', {}],
  ['Anime', { with_genres: 16, with_original_language: 'ja' }],
  ['Aksiyon', { movie: { with_genres: 28 }, tv: { with_genres: 10759 } }],
  ['Komedi', { with_genres: 35 }], ['Dram', { with_genres: 18 }], ['Belgesel', { with_genres: 99 }],
  ['Bilim kurgu', { movie: { with_genres: 878 }, tv: { with_genres: 10765 } }],
  ...[['Netflix', 8], ['Disney+', 337], ['Prime Video', 119], ['HBO Max', 1899], ['Apple TV', 350],
    ['MUBI', 11], ['tabii', 2235]].map(([name, id]) =>
    [name + ' · Türkiye', { watch_region: 'TR', with_watch_providers: id, with_watch_monetization_types: 'flatrate' }]),
  ['Apple TV Store · Türkiye', { movie: { watch_region: 'TR', with_watch_providers: 2, with_watch_monetization_types: 'rent|buy' } }]
]);
export const discoveryCatalogs = types.map(type => ({
  type, id: catalogId, name: 'NuvioTRlns · TMDB Keşif',
  extra: [{ name: 'search', isRequired: false }, { name: 'skip', isRequired: false },
    { name: 'genre', isRequired: false, options: [...categories.keys()].filter(name =>
      type === 'movie' || name !== 'Apple TV Store · Türkiye') }]
}));

export function discoveryRequest(path) {
  const list = /^\/addon\/catalog\/(movie|series)\/nuviotrlns-tmdb(?:\/([^/]{1,850}))?\.json$/.exec(path);
  if (list) {
    const extra = new URLSearchParams(list[2]);
    const search = (extra.get('search') ?? '').normalize('NFC').trim();
    const skip = extra.get('skip') ?? '0';
    const genre = extra.get('genre') ?? 'Popüler';
    if (search.length > 100 || /[\p{Cc}\ufffd]/u.test(search) || !/^\d{1,4}$/.test(skip) ||
        Number(skip) >= 500 * maxPageSize || !categories.has(genre) ||
        (list[1] === 'series' && genre === 'Apple TV Store · Türkiye')) return null;
    return { resource: 'catalog', type: list[1], search, skip: Number(skip), mode: search ? 'Popüler' : genre };
  }
  const detail = /^\/addon\/meta\/(movie|series)\/([^/]{1,32})\.json$/.exec(path);
  if (!detail) return null;
  const id = /^tmdb:([1-9]\d{0,9})$/.exec(decodeURIComponent(detail[2]));
  return id ? { resource: 'meta', type: detail[1], id: Number(id[1]) } : null;
}

const image = (path, size) => typeof path === 'string' && /^\/[a-z0-9_]+\.(jpg|png|webp)$/i.test(path)
  ? 'https://image.tmdb.org/t/p/' + size + path : undefined;

function toMeta(item, type) {
  const name = type === 'movie' ? item?.original_title || item?.title : item?.original_name || item?.name;
  if (!Number.isSafeInteger(item?.id) || item.id < 1 || item.adult || typeof name !== 'string' || !name.trim()) return null;
  const release = String(item.release_date ?? item.first_air_date ?? '');
  return { id: 'tmdb:' + item.id, type, name: name.slice(0, 200),
    description: typeof item.overview === 'string' ? item.overview.slice(0, 1800) : undefined,
    language: typeof item.original_language === 'string' && /^[a-z]{2,3}$/.test(item.original_language)
      ? item.original_language : undefined,
    poster: image(item.poster_path, 'w342'), background: image(item.backdrop_path, 'w780'),
    releaseInfo: /^\d{4}-/.test(release) ? release.slice(0, 4) : undefined };
}

export function tmdbMetadata(env, fetcher) {
  return async (path, params = {}, signal = AbortSignal.timeout(2400)) => {
    const url = new URL('https://api.themoviedb.org/3/' + path);
    url.searchParams.set('language', 'tr-TR');
    for (const [key, value] of Object.entries(params)) url.searchParams.set(key, value);
    return getJson(fetcher, url, { headers: { Authorization: 'Bearer ' + env.TMDB_READ_TOKEN }, signal });
  };
}

async function listMetadata(route, lookup) {
  const type = route.type === 'series' ? 'tv' : 'movie';
  const page = Math.floor(route.skip / maxPageSize) + 1;
  const path = route.search ? 'search/' + type : route.mode === trending ? 'trending/' + type + '/week' : 'discover/' + type;
  const params = { page, include_adult: 'false' };
  if (route.search) params.query = route.search;
  else if (route.mode !== trending) {
    const category = categories.get(route.mode);
    Object.assign(params, category[type] ?? category, { sort_by: 'popularity.desc' });
    if (route.mode === 'Yeni çıkanlar') {
      const dateField = type === 'movie' ? 'primary_release_date' : 'first_air_date';
      const now = Date.now();
      params[dateField + '.gte'] = new Date(now - 90 * 86_400_000).toISOString().slice(0, 10);
      params[dateField + '.lte'] = new Date(now).toISOString().slice(0, 10);
      params.sort_by = dateField + '.desc';
    }
  }
  const data = await lookup(path, params);
  if (!Array.isArray(data?.results)) throw Error('tmdb-results');
  const seen = new Set();
  const platform = params.watch_region === 'TR';
  const metas = data.results.slice(route.skip % maxPageSize, maxPageSize).flatMap(item => {
    const row = toMeta(item, route.type);
    if (!row || seen.has(row.id)) return [];
    seen.add(row.id);
    if (platform) row.description = [row.description, 'Türkiye platform verisi: JustWatch.'].filter(Boolean).join('\n\n');
    return [row];
  });
  return { metas };
}

async function detailMetadata(route, lookup, claimSeasons) {
  const show = route.type === 'series';
  const type = show ? 'tv' : 'movie';
  const data = await lookup(type + '/' + route.id);
  const meta = data?.id === route.id ? toMeta(data, route.type) : null;
  if (!show || !meta) return { meta };
  const seasons = [...new Set((Array.isArray(data.seasons) ? data.seasons : [])
    .map(row => row?.season_number).filter(n => Number.isInteger(n) && n > 0 && n <= 999))]
    .sort((a, b) => a - b).slice(0, 4);
  const allowed = seasons.length && await claimSeasons();
  const replies = allowed ? await Promise.allSettled(seasons.map(number =>
    lookup('tv/' + route.id + '/season/' + number))) : [];
  meta.videos = replies.flatMap((reply, index) => {
    if (reply.status !== 'fulfilled' || !Array.isArray(reply.value?.episodes)) return [];
    const season = seasons[index];
    return reply.value.episodes.flatMap(episode => {
      if (episode?.season_number !== season || !Number.isInteger(episode.episode_number) ||
          episode.episode_number < 1 || episode.episode_number > 9999) return [];
      const number = episode.episode_number;
      return [{ id: meta.id + ':' + season + ':' + number, season, episode: number,
        title: typeof episode.name === 'string' && episode.name.trim() ? episode.name.slice(0, 200) : 'Bölüm ' + number,
        thumbnail: image(episode.still_path, 'w342') }];
    });
  }).slice(0, 120);
  return { meta, partial: !allowed && !!seasons.length || replies.some(reply => reply.status === 'rejected') };
}

export async function discoveryResponse(route, env, state, fetcher, owner) {
  const empty = route.resource === 'catalog' ? { metas: [] } : { meta: null };
  const key = 'tmdb:discovery:v3:' + await digest(JSON.stringify(route));
  const cached = await state.get(key);
  if (cached) return cached;
  if (!await state.claim(gate('tmdb-discovery-member:' + owner, 12), dayGate('tmdb-discovery-misses', 180))) return empty;
  const lookup = tmdbMetadata(env, fetcher);
  try {
    const { partial, ...result } = route.resource === 'catalog' ? await listMetadata(route, lookup) :
      await detailMetadata(route, lookup, () => state.claim(dayGate('tmdb-discovery-season-batches', 36)));
    const ttl = partial ? 60_000 : route.search ? 15 * 60_000 : 6 * 3_600_000;
    await state.put(key, result, ttl);
    return result;
  } catch {
    return empty;
  }
}

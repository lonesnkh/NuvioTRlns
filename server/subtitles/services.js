import { mediaKey } from '../model.js';
import { openSubtitles } from './opensubtitles.js';
import { subdl } from './subdl.js';
import { subsource } from './subsource.js';
import { getJson } from './transport.js';

const services = [
  { id: 'subdl', name: 'SubDL', keyEnv: 'SUBDL_API_KEY', create: subdl },
  { id: 'opensubtitles', name: 'OpenSubtitles', keyEnv: 'OPENSUBTITLES_API_KEY', create: openSubtitles },
  { id: 'subsource', name: 'SubSource', keyEnv: 'SUBSOURCE_API_KEY', create: subsource }
];

export function subtitleServiceStatus(env) {
  return services.map(({ id, name, keyEnv }) => ({ id, name, keyEnv, status: env[keyEnv] ? 'configured' : 'needs-key' }));
}

export function createSubtitleServices(env, fetcher = fetch) {
  return services.filter(service => env[service.keyEnv])
    .map(({ id, name, create }) => ({ id, name, ...create(env, fetcher) }));
}

export async function resolveImdb(media, env, fetcher = fetch) {
  if (media.imdbId || !media.tmdbId || !env.TMDB_READ_TOKEN || !env.SUBSOURCE_API_KEY) return media;
  const url = 'https://api.themoviedb.org/3/' + media.type + '/' + media.tmdbId + '/external_ids';
  const data = await getJson(fetcher, url, { headers: { Authorization: 'Bearer ' + env.TMDB_READ_TOKEN } });
  return /^tt\d{7,12}$/.test(data?.imdb_id ?? '') ? { ...media, imdbId: data.imdb_id } : media;
}

export async function searchSubtitles(id, params, env, fetcher, adapters = createSubtitleServices(env, fetcher)) {
  const service = adapters.find(entry => entry.id === id);
  if (!service) return null;
  const imdb = params.get('imdbId');
  const media = mediaKey(params.get('type'), params.get('tmdbId') || (imdb ? 1 : null), params.get('season'), params.get('episode'));
  if (imdb) {
    if (!/^tt\d{7,12}$/.test(imdb)) return [];
    media.imdbId = imdb;
    if (!params.get('tmdbId')) delete media.tmdbId;
  }
  const key = id === 'subsource' ? await resolveImdb(media, env, fetcher) : media;
  const rows = await service.search(key, {});
  return rows.slice(0, 30).map(({ id, release }) => ({ id, ...(typeof release === 'string' ? { release: release.slice(0, 160) } : {}) }));
}

import { getJson } from '../subtitles/transport.js';

const pattern = /^tt\d{7,12}$/;

export function videoIdentity(env, fetcher = fetch, signal) {
  if (!env.TMDB_READ_TOKEN) throw Error('TMDB_READ_TOKEN gerekli.');
  const base = 'https://api.themoviedb.org/3/';
  const headers = { Authorization: 'Bearer ' + env.TMDB_READ_TOKEN };
  const cache = new Map();
  let calls = 0;
  function lookup(path) {
    if (!cache.has(path)) {
      if (++calls > 120) throw Error('TMDB doğrulama sınırı doldu.');
      cache.set(path, getJson(fetcher, base + path, { headers, signal }));
    }
    return cache.get(path);
  }
  return async function verify(item) {
    const stem = item.type + '/' + item.tmdbId;
    const { imdb_id: imdbId } = await lookup(stem + '/external_ids');
    if (!pattern.test(imdbId ?? '') || (item.imdbId && item.imdbId !== imdbId)) return null;
    if (item.type === 'tv') {
      const episode = await lookup(stem + '/season/' + item.season + '/episode/' + item.episode);
      if (episode?.season_number !== item.season || episode?.episode_number !== item.episode) return null;
    }
    return { ...item, imdbId };
  };
}

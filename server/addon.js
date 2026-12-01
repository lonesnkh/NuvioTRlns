import { mediaKey, InputError } from './model.js';
import { prioritize, subtitleHints } from './subtitles/match.js';

export const addonManifest = {
  id: 'com.lonesnkh.nuviotrlns', version: '0.1.0', name: 'NuvioTRlns',
  description: 'İzinli Türkçe video ve harici altyazı kaynakları.',
  types: ['movie', 'series'], idPrefixes: ['tt', 'tmdb:'],
  resources: ['stream', 'subtitles'], catalogs: []
};

export function addonRequest(path) {
  const route = /^\/addon\/(stream|subtitles)\/(movie|series)\/([^/]+?)(?:\/([^/]+))?\.json$/.exec(path);
  if (!route) return null;
  const [, resource, mediaType, encodedId, extras] = route;
  const id = decodeURIComponent(encodedId);
  const type = mediaType === 'series' ? 'tv' : 'movie';
  const movieId = /^(tt\d{7,12}|tmdb:\d+)$/;
  const seriesId = /^(tt\d{7,12}|tmdb:\d+):(\d+):(\d+)$/;
  const match = (type === 'movie' ? movieId : seriesId).exec(id);
  const empty = { [resource === 'stream' ? 'streams' : 'subtitles']: [] };
  if (!match) return { resource, empty };
  const [, showId, season, episode] = match;
  const imdb = showId.startsWith('tt');
  let key;
  try { key = mediaKey(type, imdb ? 1 : showId.slice(5), season, episode); }
  catch (error) {
    if (!(error instanceof InputError)) throw error;
    return { resource, empty };
  }
  if (imdb) { delete key.tmdbId; key.imdbId = showId; }
  return { resource, key, extras, empty };
}

export function matchMedia(item, key) {
  return item.type === key.type && (key.imdbId ? item.imdbId === key.imdbId : item.tmdbId === key.tmdbId) &&
    (key.type === 'movie' || (key.season === item.season && key.episode === item.episode));
}

export function addonMatch(path, catalog, language, hints = undefined) {
  const route = addonRequest(path);
  if (!route) return null;
  const { resource, key, empty } = route;
  if (!key) return empty;
  const filter = item => matchMedia(item, key);
  if (resource === 'subtitles') {
    const tracks = catalog.subtitles.filter(filter);
    const ranked = prioritize(tracks.map((item, index) => ({ ...item, id: String(index), service: 'direct' })),
      hints ?? subtitleHints(route.extras));
    return { subtitles: ranked.map(item =>
      ({ id: 'nuviotrlns-' + item.id, url: item.url, lang: 'tur', label: item.title })) };
  }
  return { streams: catalog.videos.filter(item => {
    if (!filter(item)) return false;
    if (language === 'dublaj') return item.audio.includes('tr');
    if (language === 'altyazi') return item.subtitles.includes('tr') || item.externalTurkish;
    return true;
  }).map(item => ({
    name: item.source, url: item.url,
    ...(item.filename || item.videoHash || item.videoSize ? { behaviorHints: {
      filename: item.filename, videoHash: item.videoHash, videoSize: item.videoSize
    } } : {}),
    title: [item.title, item.quality, item.audio.includes('tr') && 'Türkçe dublaj',
      item.subtitles.includes('tr') && 'Türkçe altyazı', item.externalTurkish && 'Harici Türkçe altyazı'].filter(Boolean).join(' · ')
  })) };
}

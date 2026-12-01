import { bytes, call, endpoint, exactEpisode, getJson, id, list, SubtitleError, turkish } from './transport.js';

import { untilAborted } from './selection.js';

const api = 'https://api.opensubtitles.com/api/v1';
const serviceHosts = ['api.opensubtitles.com', 'vip-api.opensubtitles.com'];
const downloadHosts = [...serviceHosts, 'www.opensubtitles.com', 'dl.opensubtitles.com', 's9.opensubtitles.com'];
const userAgent = 'NuvioTRlns v0.2.0';
const imdbNumber = id => id?.replace(/^tt0*/, '');
const headers = key => ({ 'Api-Key': key, 'User-Agent': userAgent, Accept: 'application/json' });

export function openSubtitles(env, fetcher) {
  const key = env.OPENSUBTITLES_API_KEY;
  let loginPromise;
  let session;
  async function login() {
    if (!env.OPENSUBTITLES_USERNAME || !env.OPENSUBTITLES_PASSWORD) return { root: api };
    if (session?.until > Date.now()) return session;
    if (!loginPromise) loginPromise = getJson(fetcher, api + '/login', {
      method: 'POST', headers: { ...headers(key), 'Content-Type': 'application/json' },
      body: JSON.stringify({ username: env.OPENSUBTITLES_USERNAME, password: env.OPENSUBTITLES_PASSWORD })
    }).then(data => {
      if (typeof data.token !== 'string' || !data.token) throw new SubtitleError('login');
      const host = data.base_url ? new URL('https://' + data.base_url).hostname : serviceHosts[0];
      if (!serviceHosts.includes(host)) throw new SubtitleError('login-host');
      session = { root: 'https://' + host + '/api/v1', token: data.token, until: Date.now() + 12 * 3600000 };
      return session;
    }).finally(() => { loginPromise = null; });
    return loginPromise;
  }

  return {
    async search(media, hints) {
      const tv = media.type === 'tv';
      const lookup = media.imdbId
        ? { [tv ? 'parent_imdb_id' : 'imdb_id']: imdbNumber(media.imdbId) }
        : { [tv ? 'parent_tmdb_id' : 'tmdb_id']: media.tmdbId };
      const data = await getJson(fetcher, endpoint(api, '/subtitles', { ...lookup, languages: 'tr',
        type: tv ? 'episode' : 'movie', season_number: media.season, episode_number: media.episode,
        moviehash: hints.hash }), { headers: headers(key) });
      return list(data.data).flatMap(entry => {
        const value = entry?.attributes;
        const feature = value?.feature_details;
        if (!turkish(value?.language) || !exactEpisode(media, feature?.season_number, feature?.episode_number)) return [];
        const expected = media.imdbId ? imdbNumber(media.imdbId) : media.tmdbId;
        const actual = media.imdbId ? feature?.[tv ? 'parent_imdb_id' : 'imdb_id'] : feature?.[tv ? 'parent_tmdb_id' : 'tmdb_id'];
        if (actual != null && Number(expected) !== Number(actual)) return [];
        const files = Array.isArray(value.files) ? value.files : [];
        if (files.length !== 1) return []; // Separate CD files cannot be played as a single track.
        const file = files[0];
        const fileId = id(file?.file_id);
        return fileId && /^\d+$/.test(fileId) ? [{ id: fileId, release: value.release,
          filename: file.file_name, fps: value.fps, playbackFormat: 'srt', hashMatch: !!hints.hash && value.moviehash_match === true,
          ...(tv ? { season: media.season, episode: media.episode } : {}) }] : [];
      });
    },
    async download(candidate, { signal } = {}) {
      let auth = await untilAborted(login(), signal);
      const resolve = () => getJson(fetcher, auth.root + '/download', {
        signal, method: 'POST', headers: { ...headers(key), 'Content-Type': 'application/json',
          ...(auth.token ? { Authorization: 'Bearer ' + auth.token } : {}) },
        body: JSON.stringify({ file_id: Number(candidate.id), sub_format: 'srt' })
      });
      let data;
      try { data = await resolve(); }
      catch (error) {
        if (error.code !== 'http-401' || !auth.token) throw error;
        session = null;
        auth = await untilAborted(login(), signal);
        data = await resolve();
      }
      const url = new URL(data.link);
      if (!downloadHosts.includes(url.hostname)) throw new SubtitleError('download-origin');
      return { data: await bytes(await call(fetcher, url, { headers: { 'User-Agent': userAgent }, signal }, downloadHosts)),
        filename: data.file_name || candidate.filename };
    }
  };
}

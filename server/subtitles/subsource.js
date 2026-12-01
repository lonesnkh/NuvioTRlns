import { bytes, call, endpoint, exactEpisode, getJson, hasEpisode, id, list, turkish } from './transport.js';

const api = 'https://api.subsource.net/api/v1';

export function subsource(env, fetcher) {
  const headers = { 'X-API-Key': env.SUBSOURCE_API_KEY };
  return {
    async search(media) {
      if (!media.imdbId) return [];
      const titles = await getJson(fetcher, endpoint(api, '/movies/search', {
        searchType: 'imdb', imdb: media.imdbId, season: media.season
      }), { headers });
      const matches = list(titles.data).filter(row => {
        if (!id(row.movieId) || (row.imdbId && row.imdbId !== media.imdbId)) return false;
        const season = row.season ?? row.seasonNumber ?? /\bseason\s+(\d+)\b/i.exec(row.title ?? '')?.[1];
        return media.type === 'tv' ? Number(season) === media.season && season != null : season == null;
      });
      const unmarked = list(titles.data).filter(row => id(row.movieId) && (!row.imdbId || row.imdbId === media.imdbId));
      // The exact IMDb + season request may return a single record with no season field.
      const movieId = matches[0]?.movieId ?? (media.type === 'tv' && unmarked.length === 1 &&
        unmarked[0].season == null && unmarked[0].seasonNumber == null && !/\bseason\s+\d+/i.test(unmarked[0].title ?? '')
        ? unmarked[0].movieId : null);
      if (!movieId) return [];
      const data = await getJson(fetcher, endpoint(api, '/subtitles', {
        movieId, language: 'turkish', seasonNumber: media.season, episodeNumber: media.episode, limit: 50
      }), { headers });
      return list(data.data).flatMap(row => {
        const subtitleId = id(row?.subtitleId);
        if (!subtitleId || !turkish(row.language)) return [];
        const releases = (Array.isArray(row.releaseInfo) ? row.releaseInfo : [row.releaseInfo])
          .filter(value => typeof value === 'string');
        const exactRelease = releases.find(release => hasEpisode(release, media));
        const seasonInfo = row.seasonNumber ?? row.season;
        const episodeInfo = row.episodeNumber ?? row.episode;
        const knownSeason = /^\d+$/.test(seasonInfo ?? '');
        const positiveEpisode = episodeInfo != null && Number(episodeInfo) > 0;
        if (media.type === 'tv' && ((knownSeason && Number(seasonInfo) !== media.season) ||
            (positiveEpisode && Number(episodeInfo) !== media.episode))) return [];
        const explicitEpisode = exactEpisode(media, seasonInfo, episodeInfo);
        const seasonPack = media.type === 'tv' && releases.some(release => {
          const season = /\b(?:season[ ._-]*|s)(\d+)(?!\d|[ ._-]*e\d)/i.exec(release)?.[1];
          return season != null && Number(season) === media.season;
        });
        if (media.type === 'tv' && !explicitEpisode && !exactRelease && !seasonPack) return [];
        return [{ id: subtitleId, release: exactRelease ?? releases[0], fps: row.fps,
          requireEpisodeFile: media.type === 'tv' && !explicitEpisode && !exactRelease,
          ...(media.type === 'tv' && (explicitEpisode || exactRelease) ? { season: media.season, episode: media.episode } : {}) }];
      });
    },
    async download(candidate, { signal } = {}) {
      const url = endpoint(api, '/subtitles/' + candidate.id + '/download');
      return { data: await bytes(await call(fetcher, url, { headers, signal }, ['dl.subsource.net', 'cdn.subsource.net'])),
        filename: 'subtitle.srt', srtOnly: true };
    }
  };
}

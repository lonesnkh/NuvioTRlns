import { bytes, call, endpoint, exactEpisode, getJson, id, list, turkish } from './transport.js';

const api = 'https://api.subdl.com/api/v2';
const hosts = ['api.subdl.com', 'dl.subdl.com'];

export function subdl(env, fetcher) {
  const headers = { Authorization: 'Bearer ' + env.SUBDL_API_KEY };
  return {
    async search(media) {
      const identity = media.tmdbId ? { tmdb_id: media.tmdbId } : { imdb_id: media.imdbId };
      const data = await getJson(fetcher, endpoint(api, '/subtitles/search', {
        ...identity, type: media.type, languages: 'tr', season: media.season, episode: media.episode, unpack: 1
      }), { headers });
      const episodeKey = media.type === 'tv' ? { season: media.season, episode: media.episode } : {};
      return list(data.status === false ? null : data.subtitles).flatMap(row => {
        const archiveId = id(row?.n_id);
        if (!archiveId || (row.lang != null && !turkish(row.lang)) || (row.language != null && !turkish(row.language))) return [];
        if (Array.isArray(row.unpack_files) && row.unpack_files.length) {
          return row.unpack_files.flatMap(file => {
            const fileId = id(file?.file_n_id);
            if (!fileId || !exactEpisode(media, file.season ?? row.season, file.episode ?? (row.full_season ? null : row.episode)) ||
                (file.language != null && !turkish(file.language)) ||
                !/\.(srt|vtt|ass|ssa)$/i.test(file.name ?? '')) return [];
            return [{ id: archiveId, fileId, filename: file.name, release: file.release_name || row.release_name, fps: file.fps ?? row.fps, ...episodeKey }];
          });
        }
        if (row.full_season || !exactEpisode(media, row.season, row.episode) ||
            (row.episode_from != null && row.episode_end != null && Number(row.episode_from) !== Number(row.episode_end))) return [];
        return [{ id: archiveId, filename: row.name, release: row.release_name, fps: row.fps, ...episodeKey }];
      });
    },
    async download(candidate, { signal } = {}) {
      const url = candidate.fileId
        ? new URL('https://dl.subdl.com/subtitle/' + candidate.id + '/' + candidate.fileId)
        : endpoint(api, '/subtitles/' + candidate.id + '/download', { format: 'file' });
      const auth = candidate.fileId ? { 'X-API-Key': env.SUBDL_API_KEY } : headers;
      return { data: await bytes(await call(fetcher, url, { headers: auth, signal }, hosts)), filename: candidate.filename };
    }
  };
}

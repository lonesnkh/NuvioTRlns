import { mediaKey } from '../model.js';

export const subtitleServices = [
  { id: 'subdl', name: 'SubDL', keyEnv: 'SUBDL_API_KEY', search: searchSubDL },
  { id: 'opensubtitles', name: 'OpenSubtitles', keyEnv: 'OPENSUBTITLES_API_KEY' },
  { id: 'subsource', name: 'SubSource', keyEnv: 'SUBSOURCE_API_KEY' }
];

export function subtitleServiceStatus(env) {
  return subtitleServices.map(({ id, name, keyEnv, search }) =>
    ({ id, name, keyEnv, status: !search ? 'planned' : env[keyEnv] ? 'configured' : 'needs-key' }));
}

export async function searchSubDL(key, token, fetcher = fetch) {
  const url = new URL('https://api.subdl.com/api/v2/subtitles/search');
  url.search = new URLSearchParams({ tmdb_id: String(key.tmdbId), type: key.type, languages: 'tr', unpack: '0' });
  if (key.type === 'tv') {
    url.searchParams.set('season', key.season);
    url.searchParams.set('episode', key.episode);
  }
  const response = await fetcher(url, {
    headers: { Authorization: 'Bearer ' + token, Accept: 'application/json' },
    redirect: 'error', signal: AbortSignal.timeout(8000)
  });
  if (!response.ok) throw new Error('SubDL araması başarısız.');
  const data = await response.json();
  if (data?.status === false || !Array.isArray(data?.subtitles)) throw new Error('SubDL yanıtı doğrulanamadı.');
  return data.subtitles.slice(0, 30).flatMap(item =>
    typeof item?.n_id === 'string' && /^[a-z0-9_-]{1,100}$/i.test(item.n_id)
      ? [{ id: item.n_id }] : []);
}

export async function searchSubtitles(id, params, env, fetcher) {
  const service = subtitleServices.find(entry => entry.id === id && entry.search);
  if (!service || !env[service.keyEnv]) return null;
  const key = mediaKey(params.get('type'), params.get('tmdbId'), params.get('season'), params.get('episode'));
  return service.search(key, env[service.keyEnv], fetcher);
}

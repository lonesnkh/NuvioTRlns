import { Buffer } from 'node:buffer';

export const FILE_LIMIT = 2 * 1024 * 1024;
export class SubtitleError extends Error {
  constructor(code) {
    super('Altyazı servisi: ' + code);
    this.code = code;
  }
}

export function endpoint(base, path, params = {}) {
  const url = new URL(base + path);
  for (const [name, value] of Object.entries(params)) {
    if (value !== undefined && value !== null && value !== '') url.searchParams.set(name, value);
  }
  url.searchParams.sort();
  return url;
}

export async function bytes(response, limit = FILE_LIMIT) {
  if (!response.body || Number(response.headers.get('content-length')) > limit) {
    await response.body?.cancel();
    throw new SubtitleError('response-size');
  }
  const chunks = [];
  const reader = response.body.getReader();
  let size = 0;
  try {
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      size += value.byteLength;
      if (size > limit) {
        await reader.cancel();
        throw new SubtitleError('response-size');
      }
      chunks.push(value);
    }
  } finally {
    reader.releaseLock();
  }
  return Buffer.concat(chunks, size);
}

export async function call(fetcher, value, options = {}, hosts = []) {
  let url = new URL(value);
  const original = url.origin;
  const deadline = AbortSignal.timeout(6500);
  const signal = options.signal ? AbortSignal.any([options.signal, deadline]) : deadline;
  for (let round = 0; round < 3; round++) {
    if (url.protocol !== 'https:' || url.port || url.username || url.password ||
        (url.origin !== original && !hosts.includes(url.hostname))) throw new SubtitleError('download-origin');
    const response = await fetcher(url, {
      ...(url.origin === original ? options : {}), redirect: 'manual', signal
    });
    if (![301, 302, 303, 307, 308].includes(response.status)) {
      if (response.ok) return response;
      await response.body?.cancel();
      throw new SubtitleError('http-' + response.status);
    }
    await response.body?.cancel();
    const target = response.headers.get('location');
    if (!target || (options.method && options.method !== 'GET')) throw new SubtitleError('redirect');
    url = new URL(target, url);
  }
  throw new SubtitleError('redirect');
}

export async function getJson(fetcher, url, options) {
  const response = await call(fetcher, url, options);
  try { return JSON.parse((await bytes(response)).toString('utf8')); }
  catch (error) {
    if (error instanceof SubtitleError || options?.signal?.aborted) throw error;
    throw new SubtitleError('response-format');
  }
}

export function list(value) {
  if (!Array.isArray(value)) throw new SubtitleError('response-format');
  return value;
}

export function id(value) {
  return ['string', 'number'].includes(typeof value) && /^[a-z0-9_-]{1,100}$/i.test(String(value)) ? String(value) : null;
}

export function turkish(value) {
  return ['tr', 'tur', 'tr-tr', 'turkish', 'türkçe'].includes(String(value).toLocaleLowerCase('en'));
}

export function exactEpisode(key, season, episode) {
  return key.type !== 'tv' || (season != null && episode != null && season !== '' && episode !== '' &&
    Number(season) === key.season && Number(episode) === key.episode);
}

export function hasEpisode(value, key) {
  if (key.type !== 'tv') return false;
  const match = /(?:^|[^a-z0-9])(?:s(\d{1,3})[ ._-]*e(\d{1,4})|(\d{1,3})x(\d{1,4}))(?!\d|[ ._-]*e\d|[ -]+\d)/i.exec(String(value));
  return !!match && exactEpisode(key, match[1] ?? match[3], match[2] ?? match[4]);
}

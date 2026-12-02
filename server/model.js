import { isIP } from 'node:net';
import { normalizeFeedConfig } from './feed.js';
import { InputError } from './errors.js';

export const MAX_SOURCES = 30;
export const MAX_ITEMS = 250;
export const EMPTY_CATALOG = { schema: 1, videos: [], subtitles: [] };

export { InputError };

function requireInput(condition, message) {
  if (!condition) throw new InputError(message);
}

function integer(value, minimum) {
  const number = typeof value === 'string' && /^\d+$/.test(value) ? Number(value) : value;
  requireInput(Number.isSafeInteger(number) && number >= minimum, 'TMDB, sezon veya bölüm numarası geçersiz.');
  return number;
}

export function mediaKey(type, tmdbId, season, episode) {
  requireInput(type === 'movie' || type === 'tv', 'İçerik türü movie veya tv olmalı.');
  const key = { type, tmdbId: integer(tmdbId, 1) };
  if (type === 'tv') Object.assign(key, { season: integer(season, 0), episode: integer(episode, 1) });
  return key;
}

export function cleanUrl(value, allowedOrigins) {
  let url;
  try { url = new URL(value); } catch { throw new InputError('HTTPS adresi geçersiz.'); }
  requireInput(typeof value === 'string' && value.length <= 2048 && url.protocol === 'https:' &&
    !url.username && !url.password && !url.search && !url.hash, 'Sorgusuz, kimlik bilgisiz bir HTTPS adresi gerekli.');
  const host = url.hostname;
  requireInput(host.includes('.') && !host.endsWith('.') && !host.endsWith('.local') &&
    !isIP(host.replace(/^\[|\]$/g, '')), 'Kaynak adresinde genel bir alan adı gerekli.');
  requireInput(allowedOrigins.has(url.origin), 'Adres SOURCE_ORIGINS listesinde yok.');
  return url.href;
}

export function sourceOrigins(value = '') {
  return new Set(value.split(',').map(item => item.trim()).filter(Boolean).map(item => {
    let parsed;
    try { parsed = new URL(item); } catch { throw new InputError('SOURCE_ORIGINS geçersiz.'); }
    const origins = new Set([parsed.origin]);
    requireInput(cleanUrl(item, origins) === parsed.origin + '/', 'SOURCE_ORIGINS yalnızca HTTPS kökenleri içerebilir.');
    return parsed.origin;
  }));
}

function label(value, max) {
  requireInput(typeof value === 'string' && value.trim().length > 0 && value.length <= max &&
    !/[\u0000-\u001f\u007f]/.test(value), 'Metin alanı geçersiz.');
  return value.trim();
}

export function normalizeSource(source, origins) {
  requireInput(source && typeof source.id === 'string' && /^[a-z0-9][a-z0-9-]{0,63}$/.test(source.id), 'Kaynak kimliği geçersiz.');
  requireInput(source.kind === 'video' || source.kind === 'subtitle', 'Kaynak türü geçersiz.');
  requireInput(typeof source.enabled === 'boolean' && source.rightsConfirmed === true, 'Kaynak için kullanım izni onayı gerekli.');
  return {
    id: source.id, name: label(source.name, 80), kind: source.kind,
    url: cleanUrl(source.url, origins), enabled: source.enabled, rightsConfirmed: true, ...normalizeFeedConfig(source)
  };
}

function languages(values = []) {
  requireInput(Array.isArray(values) && values.length <= 30, 'Dil alanı bir ISO kodu listesi olmalı.');
  return [...new Set(values.map(value => {
    requireInput(typeof value === 'string' && /^[a-z]{2,3}(-[a-z]{2})?$/i.test(value), 'Dil kodu geçersiz.');
    const code = value.toLowerCase();
    return ['tr', 'tur', 'tr-tr'].includes(code) ? 'tr' : code;
  }))];
}

export function normalizeFeed(data, source, origins) {
  requireInput(data?.schema === 1 && Array.isArray(data.items) && data.items.length <= MAX_ITEMS, 'Kaynak şeması veya kayıt sayısı geçersiz.');
  return data.items.map(item => {
    requireInput(item && typeof item === 'object', 'Kaynak kaydı geçersiz.');
    const key = mediaKey(item.type, item.tmdbId, item.season, item.episode);
    const url = cleanUrl(item.url, origins);
    const title = label(item.title, 160);
    const imdbId = item.imdbId;
    requireInput(imdbId === undefined || (typeof imdbId === 'string' && /^tt\d{7,12}$/.test(imdbId)), 'IMDb kimliği geçersiz.');
    const entry = { ...key, url, title, source: source.name, ...(imdbId ? { imdbId } : {}) };
    if (source.kind === 'subtitle') {
      requireInput(/\.(srt|vtt|ass|ssa)$/i.test(new URL(url).pathname), 'Altyazı SRT, VTT, ASS veya SSA olmalı.');
      const language = languages([item.language])[0];
      return { ...entry, language, ...versionFields(item) };
    }
    requireInput(/\.(mp4|mkv|m3u8|mpd)$/i.test(new URL(url).pathname), 'Video MP4, MKV, HLS veya DASH olmalı.');
    const video = { ...entry, quality: item.quality === undefined || item.quality === '' ? '' : label(item.quality, 30),
      audio: languages(item.audio), subtitles: languages(item.subtitles) };
    if (item.catalogTitle != null) video.catalogTitle = label(item.catalogTitle, 160);
    if (item.catalogDescription != null) video.catalogDescription = label(item.catalogDescription, 600);
    if (item.catalogAliases != null) {
      requireInput(Array.isArray(item.catalogAliases) && item.catalogAliases.length <= 8, 'Katalog diğer adları geçersiz.');
      video.catalogAliases = [...new Set(item.catalogAliases.map(alias => label(alias, 160)))];
    }
    if (item.originalAudio) video.originalAudio = languages([item.originalAudio])[0];
    if (item.priority != null && item.priority !== '') {
      const priority = integer(item.priority, 0);
      requireInput(priority <= 30, 'Kaynak önceliği 0 ile 30 arasında olmalı.');
      video.priority = priority;
    }
    Object.assign(video, versionFields(item));
    if (item.videoHash != null && item.videoHash !== '') {
      requireInput(typeof item.videoHash === 'string' && /^[a-f0-9]{16}$/i.test(item.videoHash), 'Video dosya özeti geçersiz.');
      video.videoHash = item.videoHash.toLowerCase();
    }
    if (item.videoSize != null && item.videoSize !== '') video.videoSize = integer(item.videoSize, 1);
    return video;
  });
}

function versionFields(item) {
  const fields = {};
  for (const field of ['filename', 'release']) {
    if (item[field] != null && item[field] !== '') fields[field] = label(item[field], 220);
  }
  if (item.fps != null && item.fps !== '') {
    const fps = Number(item.fps);
    requireInput(Number.isFinite(fps) && fps >= 10 && fps <= 240, 'Kare hızı geçersiz.');
    fields.fps = fps;
  }
  return fields;
}

export function isTurkishVideo(entry) {
  return entry.audio.includes('tr') || entry.subtitles.includes('tr');
}

import { InputError } from './errors.js';

const mappedFields = ['type', 'tmdbId', 'imdbId', 'season', 'episode', 'title', 'url',
  'quality', 'audio', 'subtitles', 'language', 'release', 'filename', 'fps', 'videoHash', 'videoSize', 'originalAudio', 'priority'];
const pathPattern = /^[a-z0-9_-]+(?:\.[a-z0-9_-]+){0,7}$/i;
const badKeys = new Set(['__proto__', 'prototype', 'constructor']);

function path(value) {
  if (typeof value !== 'string' || value.length > 120 || !pathPattern.test(value) ||
      value.split('.').some(part => badKeys.has(part))) throw new InputError('JSON alan yolu geçersiz.');
  return value;
}

export function normalizeFeedConfig(source) {
  if (source.mode == null || source.mode === 'json') return {};
  if (source.mode !== 'api') throw new InputError('Kaynak bağlantı biçimi geçersiz.');
  if (!source.mapping || typeof source.mapping !== 'object' || !source.mapping.tmdbId ||
      !source.mapping.title || !source.mapping.url || (source.kind === 'subtitle' && !source.mapping.language)) {
    throw new InputError('TMDB, başlık, bağlantı ve altyazı için dil alanlarını eşleştirin.');
  }
  const mapping = Object.fromEntries(mappedFields.flatMap(field => source.mapping[field]
    ? [[field, path(source.mapping[field])]] : []));
  const itemsPath = source.itemsPath ? path(source.itemsPath) : '';
  const defaultType = source.defaultType || 'movie';
  if (!['movie', 'tv'].includes(defaultType)) throw new InputError('Varsayılan içerik türü geçersiz.');
  const authEnv = source.authEnv || '';
  if (typeof authEnv !== 'string' || (authEnv && !/^SOURCE_TOKEN_[A-Z0-9_]{1,55}$/.test(authEnv))) {
    throw new InputError('Anahtar değeri yerine SOURCE_TOKEN_ ile başlayan ortam değişkeninin adını yazın.');
  }
  return { mode: 'api', itemsPath, defaultType, mapping, ...(authEnv ? { authEnv } : {}) };
}

function read(row, field) {
  return field.split('.').reduce((value, key) => value && typeof value === 'object' && Object.hasOwn(value, key) ? value[key] : undefined, row);
}

export function adaptFeed(data, source, maxItems) {
  if (source.mode !== 'api') return data;
  const rows = source.itemsPath ? read(data, source.itemsPath) : data;
  if (!Array.isArray(rows) || rows.length > maxItems) throw new InputError('JSON liste yolu veya kayıt sayısı geçersiz.');
  return { schema: 1, items: rows.map(row => {
    const mapped = Object.fromEntries(Object.entries(source.mapping).map(([field, key]) => [field, read(row, key)]));
    for (const field of ['audio', 'subtitles']) {
      if (typeof mapped[field] === 'string') mapped[field] = mapped[field].split(',').map(part => part.trim()).filter(Boolean);
    }
    const type = mapped.type || source.defaultType;
    return { ...mapped, type: type === 'series' ? 'tv' : type };
  }) };
}

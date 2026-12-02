import { bundledVideos, loadVideoFeed, intervalMs, refreshMs, sampleKey } from './video-feeds.js';

export class VideoLibrary {
  constructor(state, env, fetcher = fetch) {
    this.storage = state.storage;
    this.sql = state.storage.sql;
    this.env = env;
    this.fetcher = fetcher;
    this.sql.exec(`
      CREATE TABLE IF NOT EXISTS feeds (id TEXT PRIMARY KEY, refreshed INTEGER NOT NULL);
      CREATE TABLE IF NOT EXISTS entries (
        feed TEXT NOT NULL, kind TEXT NOT NULL, imdb TEXT NOT NULL, tmdb INTEGER NOT NULL,
        season INTEGER NOT NULL, episode INTEGER NOT NULL, body TEXT NOT NULL
      );
      CREATE INDEX IF NOT EXISTS video_imdb ON entries(kind, imdb, season, episode, feed);
      CREATE INDEX IF NOT EXISTS video_tmdb ON entries(kind, tmdb, season, episode, feed);
      CREATE INDEX IF NOT EXISTS video_feed ON entries(feed);
    `);
  }

  async fetch(request) {
    const input = await request.json();
    if (input.action === 'refresh') {
      const { source, at } = input;
      const feed = source.key;
      const current = () => this.sql.exec('SELECT refreshed FROM feeds WHERE id = ?', feed).toArray()[0]?.refreshed;
      const last = current();
      if (last !== undefined && at - last < refreshMs) return Response.json(true);
      const items = await loadVideoFeed(source, this.env, this.fetcher);
      this.storage.transactionSync(() => {
        if (current() >= at) return;
        this.sql.exec('DELETE FROM entries WHERE feed = ?', feed);
        for (const item of items) {
          this.sql.exec('INSERT INTO entries VALUES (?, ?, ?, ?, ?, ?, ?)', feed, item.type, item.imdbId, item.tmdbId,
            item.season ?? -1, item.episode ?? -1, JSON.stringify(item));
        }
        this.sql.exec('INSERT OR REPLACE INTO feeds VALUES (?, ?)', feed, at);
      });
      return Response.json(true);
    }
    const { feeds } = input;
    if (input.action === 'browse') {
      if (!feeds.length) return Response.json({ videos: [], ready: [] });
      const slots = feeds.map(() => '?').join(',');
      const ready = this.sql.exec('SELECT id FROM feeds WHERE id IN (' + slots + ')', ...feeds).toArray();
      const args = [input.kind, ...feeds];
      if (input.imdbId) args.push(input.imdbId);
      const rows = this.sql.exec('SELECT body FROM entries WHERE kind = ? AND feed IN (' + slots + ')' +
        (input.imdbId ? ' AND imdb = ?' : '') + ' ORDER BY imdb, feed, season, episode, rowid LIMIT 340', ...args).toArray();
      return Response.json({ videos: rows.map(row => JSON.parse(row.body)), ready: ready.map(row => row.id) });
    }
    if (!feeds.length) return Response.json(input.action === 'lookup' ? { videos: [], ready: [] } : { count: 0, refreshedAt: null });
    const placeholders = feeds.map(() => '?').join(',');
    const ready = this.sql.exec('SELECT id, refreshed FROM feeds WHERE id IN (' + placeholders + ')', ...feeds).toArray();
    if (input.action === 'status') {
      return Response.json({ count: ready.length, refreshedAt: Math.max(0, ...ready.map(row => row.refreshed)) || null });
    }
    if (input.action === 'lookup') {
      const { media } = input;
      const column = media.imdbId ? 'imdb' : 'tmdb';
      const rows = this.sql.exec('SELECT body FROM entries WHERE kind = ? AND ' + column +
        ' = ? AND season = ? AND episode = ? AND feed IN (' + placeholders + ') LIMIT 64',
        media.type, media.imdbId || media.tmdbId, media.season ?? -1, media.episode ?? -1, ...feeds).toArray();
      return Response.json({ videos: rows.map(row => JSON.parse(row.body)), ready: ready.map(row => row.id) });
    }
    return new Response(null, { status: 400 });
  }
}

function library(env) {
  const binding = env.VIDEO_LIBRARY;
  const stub = binding.get(binding.idFromName('family-video-v1'));
  return async body => {
    const result = await stub.fetch('https://video-library.invalid/', { method: 'POST', body: JSON.stringify(body) });
    if (!result.ok) throw Error('video-library-unavailable');
    return result.json();
  };
}

export async function catalogForMedia(env, config, media, legacy) {
  if (!config) return legacy;
  const keys = config.feeds.map(feed => feed.key);
  try {
    const { videos, ready } = await library(env)({ action: 'lookup', feeds: keys, media });
    const useSample = config.includeSample && !ready.includes(sampleKey);
    return { videos: useSample ? [...videos, ...bundledVideos()] : videos, selectedAudio: config.selectedAudio };
  } catch {
    return { videos: config.includeSample ? bundledVideos() : [], selectedAudio: config.selectedAudio };
  }
}

export async function catalogStatus(env, config) {
  if (!config) return { configured: 0, count: 0, refreshedAt: null };
  const keys = config.feeds.map(feed => feed.key);
  return { configured: keys.length, ...await library(env)({ action: 'status', feeds: keys }) };
}

export async function browseVideoCatalog(env, config, route, legacy) {
  if (!config) return legacy?.videos ?? [];
  try {
    const { videos, ready } = await library(env)({ action: 'browse', feeds: config.feeds.map(feed => feed.key),
      kind: route.type === 'series' ? 'tv' : 'movie', imdbId: route.id });
    return config.includeSample && !ready.includes(sampleKey) ? [...bundledVideos(), ...videos] : videos;
  } catch {
    return config.includeSample ? bundledVideos() : [];
  }
}

export async function refreshCatalogBatch(env, config, timestamp) {
  if (!config?.feeds.length) return;
  const feed = config.feeds[Math.floor(timestamp / intervalMs) % config.feeds.length];
  await library(env)({ action: 'refresh', source: feed, at: timestamp });
}

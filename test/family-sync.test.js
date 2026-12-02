import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { test } from 'node:test';
import { PGlite } from '@electric-sql/pglite';
import { syncArguments } from '../worker/family-sync.js';

const alice = '00000000-0000-4000-8000-000000000001';
const bob = '00000000-0000-4000-8000-000000000002';
const movie = 'movie/tmdb:129';
const episode = 'series/tmdb:70523:1:2';
const op = n => '12345678-1234-4000-8000-' + String(n).padStart(12, '0');

test('sync RPC preserves existing RLS and rejects stale and replayed mutations', async t => {
  const db = new PGlite();
  t.after(() => db.close());
  await db.exec("create schema auth; create role anon; create role authenticated; create role service_role;");
  await db.exec("create table auth.users(id uuid primary key, email text not null);" +
    "create function auth.uid() returns uuid language sql stable as $$ " +
    "select nullif(current_setting('request.jwt.claim.sub', true), '')::uuid; $$;" +
    'grant usage on schema auth to anon, authenticated, service_role;');
  await db.query('insert into auth.users values ($1,$2),($3,$4)', [alice, 'a@example.org', bob, 'b@example.org']);
  for (const name of ['20261202015803_family.sql', '20261203000100_family_sync.sql']) {
    await db.exec(await readFile('supabase/migrations/' + name, 'utf8'));
  }
  const use = (who, role = 'authenticated') => db.exec("reset role; set request.jwt.claim.sub='" + who + "'; set role " + role);
  const write = async (scope, key, base, id, value) =>
    (await db.query('select public.nuviotrlns_sync_write($1,$2,$3,$4,$5) as result',
      [scope, key, base, id, value === null ? null : JSON.stringify(value)])).rows[0].result;
  const read = async (scope, after = '', item = null) =>
    (await db.query('select * from public.nuviotrlns_sync_read($1,$2,$3)', [scope, after, item])).rows;
  await use(alice);
  await assert.rejects(read('progress'), { code: '42501' });
  await db.exec("reset role; select public.nuviotrlns_activate_member('a@example.org'); select public.nuviotrlns_activate_member('b@example.org');");
  await use(alice);
  const first = { positionMs: 120_000, durationMs: 500_000 };
  assert.deepEqual(await write('progress', movie, -1, op(1), first), { status: 'applied', revision: 1 });
  assert.deepEqual(await write('progress', movie, -1, op(1), first), { status: 'duplicate', revision: 1 });
  assert.deepEqual(await write('progress', movie, 0, op(2), { positionMs: 4 }), { status: 'conflict', revision: 1 });
  assert.equal((await read('continue', '', movie))[0].value.positionMs, first.positionMs);
  await write('progress', episode, 0, op(3), { positionMs: 490_000, durationMs: 500_000 });
  assert.equal((await read('continue')).length, 1);
  assert.equal((await read('progress', movie))[0].item_key, episode);
  const watched = { mediaType: 'series', mediaId: 'tmdb:70523:1:2' };
  await write('history', op(4), 0, op(4), watched);
  await write('history', op(4), 0, op(4), watched);
  assert.equal((await read('history')).length, 1);
  await write('favorites', movie, 0, op(5), {});
  await write('favorites', movie, 1, op(6), null);
  assert.deepEqual(await write('favorites', movie, 1, op(7), {}), { status: 'conflict', revision: 2 });
  assert.equal((await read('favorites'))[0].removed, true);
  await write('preferences', 'default', 0, op(8),
    { subtitleLanguage: 'tr', audioLanguage: null, autoSubtitles: true, autoNextEpisode: false });
  assert.equal((await read('preferences'))[0].value.autoNextEpisode, false);
  await write('lists', 'weekend', 0, op(9), { name: 'Hafta sonu', ids: ['tmdb:129'] });
  await write('addons', 'default', 0, op(10), { ids: ['approved'], privateLink: 'fixture-private' });
  await write('catalogs', 'default', 0, op(11), { ids: ['nuviotrlns-tmdb'] });
  assert.deepEqual((await read('addons'))[0].value, { ids: ['approved'] });
  await assert.rejects(write('addons', 'direct', 0, op(12), { ids: ['https://example.org/private'] }), { code: '22023' });
  await use(bob);
  for (const scope of ['progress', 'continue', 'history', 'favorites', 'preferences', 'lists', 'addons', 'catalogs'])
    assert.deepEqual(await read(scope), [], scope);
  await db.query("insert into public.nuviotrlns_watch_progress(media_type,media_id,position_ms) values('movie','tmdb:129',24)");
  assert.deepEqual(await write('progress', movie, -1, op(13), { positionMs: 4 }), { status: 'conflict', revision: 0 });
  assert.deepEqual(await write('progress', movie, 0, op(14), { positionMs: 25 }), { status: 'applied', revision: 1 });
  await use(alice);
  assert.equal((await read('progress', '', movie))[0].value.positionMs, first.positionMs);
  await use('', 'anon');
  await assert.rejects(read('progress'), { code: '42501' });
});

test('sync request boundary accepts typed revisions and never forwards client user identifiers', () => {
  assert.deepEqual(syncArguments('write', { scope: 'progress', item: movie, base: 0, operation: op(1),
    value: { positionMs: 1 }, user_id: bob }), { p_scope: 'progress', p_item: movie, p_base: 0, p_operation: op(1),
    p_value: { positionMs: 1 } });
  assert.equal(syncArguments('write', { scope: 'favorites', item: movie, base: -1, operation: op(1), value: {} }), null);
  assert.equal(syncArguments('read', { scope: 'progress', after: 'contains space' }), null);
});

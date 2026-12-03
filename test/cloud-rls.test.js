import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { test } from 'node:test';
import { PGlite } from '@electric-sql/pglite';

test('Postgres RLS isolates members, prevents self-enrollment and honors link revocation', async t => {
  const db = new PGlite();
  t.after(() => db.close());
  const alice = '00000000-0000-4000-8000-000000000001';
  const bob = '00000000-0000-4000-8000-000000000002';
  const guest = '00000000-0000-4000-8000-000000000003';
  await db.exec(`
    create schema auth;
    create role anon; create role authenticated; create role service_role;
    create table auth.users(id uuid primary key, email text not null);
    create function auth.uid() returns uuid language sql stable as $$
      select nullif(current_setting('request.jwt.claim.sub', true), '')::uuid;
    $$;
    grant usage on schema auth to anon, authenticated, service_role;
    insert into auth.users values ('${alice}', 'a@example.org'), ('${bob}', 'b@example.org'), ('${guest}', 'g@example.org');
  `);
  const migration = await readFile('supabase/migrations/20261202015803_family.sql', 'utf8');
  await db.exec(migration);
  const switchTo = async (who, role = 'authenticated') => db.exec(`
    reset role;
    set request.jwt.claim.sub = '${who}';
    set role ${role};
  `);

  await switchTo(guest);
  assert.equal((await db.query('select public.nuviotrlns_member_active() as member')).rows[0].member, false);
  await assert.rejects(db.query("select public.nuviotrlns_activate_member('g@example.org')"), { code: '42501' });
  await assert.rejects(db.query("insert into public.nuviotrlns_profiles (display_name) values ('Guest')"), { code: '42501' });
  await db.exec("reset role; select public.nuviotrlns_activate_member('a@example.org'); select public.nuviotrlns_activate_member('b@example.org');");
  await switchTo(alice);
  const statements = {
    profiles: "(display_name) values ('Alice')",
    watch_history: "(media_type, media_id) values ('movie','tt0000001')",
    watch_progress: "(media_type, media_id, position_ms) values ('movie','tt0000001',25)",
    favorites: "(media_type, media_id) values ('movie','tt0000001')",
    playback_preferences: "default values"
  };
  for (const [table, data] of Object.entries(statements)) {
    await db.exec('insert into public.nuviotrlns_' + table + ' ' + data);
  }
  const hash = 'c'.repeat(64);
  assert.ok((await db.query('select public.nuviotrlns_issue_link($1) as deadline', [hash])).rows[0].deadline);
  for (const ch of ['d', 'e', 'f']) {
    assert.ok((await db.query('select public.nuviotrlns_issue_link($1) as deadline', [ch.repeat(64)])).rows[0].deadline);
  }
  assert.equal((await db.query('select public.nuviotrlns_issue_link($1) as deadline', ['0'.repeat(64)])).rows[0].deadline, null);

  const shared = '1'.repeat(64);
  await db.exec('reset role');
  await db.exec(await readFile('supabase/migrations/20261203000300_family_shared_addon.sql', 'utf8'));
  await db.query('insert into public.nuviotrlns_family_shared_addons (user_id, token_hash) values ($1, $2)', [alice, shared]);
  await switchTo(bob);
  for (const name of Object.keys(statements)) {
    const table = 'public.nuviotrlns_' + name;
    assert.equal((await db.query('select user_id from ' + table)).rows.length, 0, name);
    assert.equal((await db.query('delete from ' + table + ' returning user_id')).rows.length, 0, name);
  }
  await assert.rejects(db.query("insert into public.nuviotrlns_favorites(user_id,media_type,media_id) values ($1,'movie','tt0000002')", [alice]), { code: '42501' });
  await assert.rejects(db.query('select * from public.nuviotrlns_addon_links'), { code: '42501' });
  await assert.rejects(db.query('select * from public.nuviotrlns_family_shared_addons'), { code: '42501' });
  await db.query('select public.nuviotrlns_revoke_links()');
  await switchTo('', 'anon');
  assert.equal((await db.query('select public.nuviotrlns_verify_link($1) as owner', [hash])).rows[0].owner, alice);
  assert.equal((await db.query('select public.nuviotrlns_verify_link($1) as owner', [shared])).rows[0].owner, alice);
  await assert.rejects(db.query('select * from public.nuviotrlns_profiles'), { code: '42501' });
  await db.exec("reset role; update public.nuviotrlns_family_members set active=false where user_id='" + alice + "'");
  await switchTo('', 'anon');
  assert.equal((await db.query('select public.nuviotrlns_verify_link($1) as owner', [hash])).rows[0].owner, null);
  assert.equal((await db.query('select public.nuviotrlns_verify_link($1) as owner', [shared])).rows[0].owner, null);
});

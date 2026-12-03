import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { test } from 'node:test';
import { PGlite } from '@electric-sql/pglite';
import { manageProfiles, profileSync } from '../worker/profiles.js';

const owner = '00000000-0000-4000-8000-000000000001';
const outsider = '00000000-0000-4000-8000-000000000002';
const operation = '00000000-0000-4000-8000-000000000009';
const key = 'fixture-only-secret';

test('PIN access, versioned data and household isolation are enforced across Worker and database', async t => {
  const db = new PGlite();
  t.after(() => db.close());
  await db.exec(`create role anon; create role authenticated; create role service_role;
    create table public.nuviotrlns_family_members (user_id uuid primary key, active boolean not null);
    insert into public.nuviotrlns_family_members values ('${owner}', true), ('${outsider}', true);`);
  await db.exec(await readFile('supabase/migrations/20261204000100_household_profiles.sql', 'utf8'));
  await db.exec('set role authenticated');
  await assert.rejects(db.query('select * from public.nuviotrlns_household_profiles'), {code: '42501'});
  await assert.rejects(db.query(`select public.nuviotrlns_household_profile('${owner}','list')`), {code: '42501'});
  await db.exec('set role service_role');
  const rpc = {
    accountForToken: async token => token,
    memberActive: async () => true,
    profile: async (account, action, profileId, data = {}) => {
      try {
        const result = await db.query('select public.nuviotrlns_household_profile($1,$2,$3,$4) as data',
          [account, action, profileId, JSON.stringify(data)]);
        return { ok: true, data: result.rows[0].data };
      } catch (error) { return { ok: false, status: error.code === '42501' ? 403 : 400 }; }
    }
  };
  let remaining = 5;
  const limits = { claim: async () => remaining-- > 0 };
  const manage = (body, account = owner) => manageProfiles(rpc, limits, key, account, body);
  assert.equal((await manageProfiles({ ...rpc, memberActive: async () => false },
    limits, key, owner, {action:'list'})).status, 401);
  const setup = await manage({action: 'create', name: 'Birinci', avatar: 'blue', pin: '1234'});
  const id = setup.data.id;
  const list = await manage({action: 'list'});
  assert.deepEqual(list.data.profiles, [{id, name: 'Birinci', avatar: 'blue', locked: true}]);
  assert.deepEqual((await manage({action: 'list'}, outsider)).data.profiles, []);
  assert.equal((await manage({action: 'open', id, pin: '0000'})).status, 403);
  assert.equal((await manage({action: 'open', id, pin: '1234'}, outsider)).status, 403);
  const opened = await manage({action: 'open', id, pin: '1234'});
  const ticket = opened.data.ticket;
  const write = {p_scope: 'progress', p_item: 'movie/tmdb:42', p_base: -1, p_operation: operation, p_value: {positionMs: 6000}};
  assert.equal((await profileSync(rpc, key, outsider, 'write', write, ticket)).status, 403);
  assert.equal((await profileSync(rpc, key, owner, 'write', {...write, p_scope: 'addons'}, ticket)).status, 403);
  assert.deepEqual((await profileSync(rpc,key,owner,'write',write,ticket)).data,{status:'applied',revision:0});
  assert.deepEqual((await profileSync(rpc,key,owner,'write',write,ticket)).data,{status:'duplicate',revision:0});
  const history = await profileSync(rpc,key,owner,'read',{p_scope:'continue'},ticket);
  assert.equal(history.data.items[0].value.positionMs,6000);
  await manage({action:'update',id,ticket,name:'Birinci',avatar:'blue',pin:'5678'});
  assert.equal((await profileSync(rpc,key,owner,'read',{p_scope:'continue'},ticket)).status,403);
  for (let i = 0; i < 3; i++) assert.equal((await manage({action:'open',id,pin:'1111'})).status,403);
  assert.equal((await manage({action:'open',id,pin:'5678'})).status,429);
});

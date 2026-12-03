create table if not exists public.nuviotrlns_household_profiles (
  owner_id uuid not null references public.nuviotrlns_family_members(user_id) on delete cascade,
  id uuid not null,
  name text not null check (char_length(name) between 1 and 40),
  avatar text not null check (avatar in ('blue','green','gold','pink','violet','gray')),
  salt uuid,
  pin_hash text check (pin_hash is null or pin_hash ~ '^[0-9a-f]{64}$'),
  version integer not null default 1,
  primary key (owner_id, id),
  check ((salt is null) = (pin_hash is null))
);

create table if not exists public.nuviotrlns_household_profile_data (
  owner_id uuid not null,
  profile_id uuid not null,
  scope text not null check (scope in ('progress','history','favorites','lists','catalogs','preferences')),
  item text not null check (char_length(item) between 1 and 96),
  value jsonb,
  revision integer not null,
  operation uuid not null,
  changed_at timestamptz not null default now(),
  primary key(owner_id, profile_id, scope, item),
  foreign key(owner_id, profile_id) references public.nuviotrlns_household_profiles(owner_id, id) on delete cascade
);
alter table public.nuviotrlns_household_profiles enable row level security;
alter table public.nuviotrlns_household_profile_data enable row level security;
revoke all on public.nuviotrlns_household_profiles, public.nuviotrlns_household_profile_data from public, anon, authenticated;

create or replace function public.nuviotrlns_household_profile(
  p_owner uuid, p_action text, p_profile uuid default null, p_data jsonb default '{}'::jsonb
) returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  profile public.nuviotrlns_household_profiles%rowtype;
  saved public.nuviotrlns_household_profile_data%rowtype;
  v_scope text := p_data->>'scope';
  v_item text := p_data->>'item';
  v_base integer;
  v_operation uuid;
  v_revision integer;
  v_value jsonb;
begin
  if p_owner is null or not exists (select 1 from public.nuviotrlns_family_members where user_id = p_owner and active) then
    raise exception 'inactive household' using errcode = '42501';
  end if;
  if p_action = 'list' then
    return coalesce((select jsonb_agg(jsonb_build_object('id',id,'name',name,'avatar',avatar,'locked',pin_hash is not null)
      order by name,id) from public.nuviotrlns_household_profiles where owner_id=p_owner),'[]'::jsonb);
  end if;
  if p_action = 'create' then
    perform pg_advisory_xact_lock(hashtextextended('profiles:' || p_owner::text,0));
    if (select count(*) from public.nuviotrlns_household_profiles where owner_id=p_owner) >= 8 then
      raise exception 'profile limit' using errcode = '22023';
    end if;
    insert into public.nuviotrlns_household_profiles(owner_id,id,name,avatar,salt,pin_hash)
      values(p_owner,p_profile,p_data->>'name',p_data->>'avatar',(p_data->>'salt')::uuid,p_data->>'digest');
    return jsonb_build_object('id',p_profile);
  end if;

  select * into profile from public.nuviotrlns_household_profiles
    where owner_id=p_owner and id=p_profile for update;
  if not found then return null; end if;
  if p_action = 'inspect' then
    return jsonb_build_object('version',profile.version,'salt',profile.salt,'digest',profile.pin_hash);
  end if;
  if profile.version is distinct from (p_data->>'version')::integer then
    raise exception 'profile session invalidated' using errcode = '42501';
  end if;
  if p_action = 'update' then
    update public.nuviotrlns_household_profiles set name=p_data->>'name', avatar=p_data->>'avatar',
      salt=case when p_data ? 'digest' then (p_data->>'salt')::uuid else profile.salt end,
      pin_hash=case when p_data ? 'digest' then p_data->>'digest' else profile.pin_hash end,
      version=profile.version + case when p_data ? 'digest' then 1 else 0 end
      where owner_id=p_owner and id=p_profile;
    return jsonb_build_object('id',p_profile);
  elsif p_action = 'remove' then
    delete from public.nuviotrlns_household_profiles where owner_id=p_owner and id=p_profile;
    return jsonb_build_object('ok',true);
  end if;
  if v_scope is null or v_scope not in ('progress','history','continue','favorites','lists','catalogs','preferences')
      or (v_scope='catalogs' and v_item is distinct from 'playback-controls')
      or (v_scope='preferences' and v_item is distinct from 'default') then
    raise exception 'profile scope invalid' using errcode = '22023';
  end if;
  if p_action = 'read' then
    return (select coalesce(jsonb_agg(row), '[]'::jsonb) from (
      select item as item_key, value, revision, changed_at as updated_at from public.nuviotrlns_household_profile_data
       where owner_id=p_owner and profile_id=p_profile
        and scope=case when v_scope='continue' then 'progress' else v_scope end
        and (v_item is null or item=v_item) and item>coalesce(p_data->>'after','')
        and (value is not null or v_item is not null)
        and (v_scope<>'continue' or ((value->>'positionMs')::numeric>0 and
          ((value->>'durationMs') is null or (value->>'positionMs')::numeric<(value->>'durationMs')::numeric*0.95)))
        order by case when v_scope='continue' then changed_at end desc nulls last, item limit 24
    ) row);
  end if;
  if p_action <> 'write' or v_scope='continue' or v_item is null or v_item !~ '^[a-zA-Z0-9][a-zA-Z0-9._:/-]{0,95}$' then
    raise exception 'profile action invalid' using errcode = '22023';
  end if;
  v_base := (p_data->>'base')::integer;
  v_operation := (p_data->>'operation')::uuid;
  v_value := nullif(p_data->'value','null'::jsonb);
  if v_base is null or v_operation is null or (v_value is not null and
      (jsonb_typeof(v_value)<>'object' or octet_length(v_value::text)>4096)) then
    raise exception 'profile value invalid' using errcode = '22023';
  end if;
  if v_scope='progress' and v_value is not null and (
      coalesce(v_value->>'positionMs','') !~ '^\d{1,8}$' or (v_value->>'positionMs')::numeric > 86400000 or
      (v_value ? 'durationMs' and (coalesce(v_value->>'durationMs','') !~ '^\d{1,8}$' or
       (v_value->>'durationMs')::numeric < (v_value->>'positionMs')::numeric))) then
    raise exception 'profile position invalid' using errcode = '22023';
  end if;
  select * into saved from public.nuviotrlns_household_profile_data
    where owner_id=p_owner and profile_id=p_profile and scope=v_scope and item=v_item;
  if saved.operation = v_operation then return jsonb_build_object('status','duplicate','revision',saved.revision); end if;
  v_revision := coalesce(saved.revision, case when v_scope='progress' then -1 else 0 end);
  if v_revision <> v_base then return jsonb_build_object('status','conflict','revision',v_revision); end if;
  v_revision := v_revision+1;
  insert into public.nuviotrlns_household_profile_data(owner_id,profile_id,scope,item,value,revision,operation)
    values(p_owner,p_profile,v_scope,v_item,v_value,v_revision,v_operation)
    on conflict(owner_id,profile_id,scope,item) do update
    set value=excluded.value, revision=excluded.revision, operation=excluded.operation, changed_at=now();
  return jsonb_build_object('status','applied','revision',v_revision);
end;
$$;
revoke all on function public.nuviotrlns_household_profile(uuid,text,uuid,jsonb) from public, anon, authenticated;
grant execute on function public.nuviotrlns_household_profile(uuid,text,uuid,jsonb) to service_role;

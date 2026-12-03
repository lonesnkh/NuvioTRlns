begin;
alter function public.nuviotrlns_sync_write(text,text,integer,uuid,jsonb) rename to nuviotrlns_sync_write_v1;

create function public.nuviotrlns_sync_write(p_scope text, p_item text, p_base integer, p_operation uuid, p_value jsonb)
returns jsonb language plpgsql security invoker set search_path = '' as $$
declare
  owner_id uuid := auth.uid();
  previous public.nuviotrlns_sync_revisions%rowtype;
  revision integer;
  invalid boolean;
begin
  if p_scope is distinct from 'addons' or p_item is distinct from 'native-repositories' then
    return public.nuviotrlns_sync_write_v1(p_scope, p_item, p_base, p_operation, p_value);
  end if;
  if owner_id is null or not public.nuviotrlns_member_active() then
    raise exception 'membership required' using errcode = '42501';
  end if;
  if p_base is null or p_base < 0 or p_operation is null or
      jsonb_typeof(p_value->'repositories') is distinct from 'array' or octet_length(p_value::text)>6400 then
    raise exception 'invalid repository list' using errcode = '22023';
  end if;
  select exists(select 1 from jsonb_array_elements(p_value->'repositories') as entry
    where jsonb_typeof(entry->'url') is distinct from 'string'
      or jsonb_typeof(entry->'enabled') is distinct from 'boolean'
      or length(entry->>'url') > 240
      or (entry->>'url') !~ '^https://[a-z0-9][a-z0-9.-]*[.][a-z]{2,63}/([A-Za-z0-9_.@~-]+/)*manifest[.]json$'
      or (entry->>'url') ~ '/(p|family|addon|[.][.]?)/') into invalid;
  if invalid or jsonb_array_length(p_value->'repositories') > 16 then
    raise exception 'invalid repository list' using errcode = '22023';
  end if;
  perform pg_advisory_xact_lock(hashtextextended(owner_id::text || '/sync/addons/native-repositories', 0));
  select * into previous from public.nuviotrlns_sync_revisions r
    where r.user_id=owner_id and r.scope='addons' and r.item='native-repositories';
  if previous.operation_id = p_operation then
    return jsonb_build_object('status','duplicate','revision',previous.revision);
  end if;
  revision := coalesce(previous.revision,0);
  if p_base <> revision then return jsonb_build_object('status','conflict','revision',revision); end if;
  revision := revision + 1;
  insert into public.nuviotrlns_sync_settings(scope,item,value)
    select 'addons','native-repositories',jsonb_build_object('repositories',coalesce(jsonb_agg(
      jsonb_build_object('url', entry->>'url', 'enabled', entry->'enabled') order by position),'[]'::jsonb))
    from jsonb_array_elements(p_value->'repositories') with ordinality as item(entry,position)
    on conflict(user_id,scope,item) do update set value=excluded.value;
  insert into public.nuviotrlns_sync_revisions(scope,item,revision,operation_id,removed)
    values('addons','native-repositories',revision,p_operation,false)
    on conflict(user_id,scope,item) do update set revision=excluded.revision, operation_id=excluded.operation_id, removed=false;
  return jsonb_build_object('status','applied','revision',revision);
end;
$$;
revoke all on function public.nuviotrlns_sync_write(text,text,integer,uuid,jsonb) from public, anon;
grant execute on function public.nuviotrlns_sync_write(text,text,integer,uuid,jsonb) to authenticated;
commit;

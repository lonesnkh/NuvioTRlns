begin;

create table public.nuviotrlns_sync_revisions (
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  scope text not null check (scope in ('progress','favorites','preferences','lists','addons','catalogs')),
  item text not null check (length(item) between 1 and 96),
  revision integer not null check (revision > 0),
  operation_id uuid not null,
  removed boolean not null default false,
  primary key (user_id, scope, item)
);

create table public.nuviotrlns_sync_settings (
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  scope text not null check (scope in ('lists','addons','catalogs')),
  item text not null check (item ~ '^[a-zA-Z0-9][a-zA-Z0-9._:-]{0,63}$'),
  value jsonb not null check (jsonb_typeof(value) = 'object' and octet_length(value::text) <= 8192),
  primary key (user_id, scope, item)
);

alter table public.nuviotrlns_sync_revisions enable row level security;
alter table public.nuviotrlns_sync_settings enable row level security;
revoke all on public.nuviotrlns_sync_revisions, public.nuviotrlns_sync_settings from public, anon, authenticated;
grant select, insert, update on public.nuviotrlns_sync_revisions to authenticated;
grant select, insert, update, delete on public.nuviotrlns_sync_settings to authenticated;
create policy active_owner on public.nuviotrlns_sync_revisions for all to authenticated
  using (user_id = (select auth.uid()) and (select public.nuviotrlns_member_active()))
  with check (user_id = (select auth.uid()) and (select public.nuviotrlns_member_active()));
create policy active_owner on public.nuviotrlns_sync_settings for all to authenticated
  using (user_id = (select auth.uid()) and (select public.nuviotrlns_member_active()))
  with check (user_id = (select auth.uid()) and (select public.nuviotrlns_member_active()));

create function public.nuviotrlns_sync_read(p_scope text, p_after text default '', p_item text default null)
returns table(item_key text, value jsonb, revision integer, removed boolean)
language plpgsql stable security invoker set search_path = '' as $$
declare
  owner_id uuid := auth.uid();
  source_scope text := case when p_scope='continue' then 'progress' else p_scope end;
begin
  if owner_id is null or not public.nuviotrlns_member_active() then
    raise exception 'membership required' using errcode = '42501';
  end if;
  if p_scope is null or p_scope not in ('progress','continue','history','favorites','preferences','lists','addons','catalogs')
      or p_after is null or length(p_after) > 96 or length(p_item) > 96 then raise exception 'invalid sync query' using errcode = '22023'; end if;
  return query
    with local_rows as (
      select p.media_type || '/' || p.media_id as key,
        jsonb_build_object('positionMs', p.position_ms, 'durationMs', p.duration_ms, 'updatedAt', p.updated_at) as doc
      from public.nuviotrlns_watch_progress p where source_scope = 'progress' and p.user_id = owner_id
      union all
      select h.event_id::text, jsonb_build_object('mediaType', h.media_type, 'mediaId', h.media_id, 'watchedAt', h.watched_at)
      from public.nuviotrlns_watch_history h where p_scope = 'history' and h.user_id = owner_id
      union all
      select f.media_type || '/' || f.media_id, jsonb_build_object('addedAt', f.added_at)
      from public.nuviotrlns_favorites f where p_scope = 'favorites' and f.user_id = owner_id
      union all
      select 'default', jsonb_build_object('audioLanguage', p.audio_language, 'subtitleLanguage', p.subtitle_language,
        'autoSubtitles', p.auto_subtitles, 'autoNextEpisode', p.auto_next_episode)
      from public.nuviotrlns_playback_preferences p where p_scope = 'preferences' and p.user_id = owner_id
      union all
      select s.item, s.value from public.nuviotrlns_sync_settings s where s.scope = p_scope and s.user_id = owner_id
    ), revisions as (
      select r.item, r.revision, r.removed from public.nuviotrlns_sync_revisions r
      where r.user_id = owner_id and r.scope = source_scope
    )
    select coalesce(l.key,r.item), case when r.removed then null else l.doc end, coalesce(r.revision,0),
      coalesce(r.removed,false)
    from local_rows l full join revisions r on r.item = l.key
    where coalesce(l.key,r.item) collate "C" > p_after collate "C"
      and (p_item is null or coalesce(l.key,r.item)=p_item)
      and (p_scope <> 'continue' or (not coalesce(r.removed,false) and (l.doc->>'positionMs')::bigint > 0
        and ((l.doc->>'durationMs') is null or (l.doc->>'positionMs')::bigint * 100 < (l.doc->>'durationMs')::bigint * 95)))
    order by coalesce(l.key,r.item) collate "C" limit 24;
end;
$$;

create function public.nuviotrlns_sync_write(p_scope text, p_item text, p_base integer, p_operation uuid, p_value jsonb)
returns jsonb language plpgsql security invoker set search_path = '' as $$
declare
  owner_id uuid := auth.uid();
  previous public.nuviotrlns_sync_revisions%rowtype;
  kind text := split_part(p_item,'/',1);
  media text := split_part(p_item,'/',2);
  next_revision integer;
  gone boolean := p_value is null;
  identity text := '^(tt[0-9]{7,12}|tmdb:[1-9][0-9]{0,9})';
  media_pattern text;
begin
  if owner_id is null or not public.nuviotrlns_member_active() then
    raise exception 'membership required' using errcode = '42501';
  end if;
  if p_scope is null or p_scope not in ('progress','history','favorites','preferences','lists','addons','catalogs') or
      p_item is null or length(p_item) not between 1 and 96 or p_base is null or
      p_base < (case when p_scope = 'progress' then -1 else 0 end) or p_operation is null or
      (not gone and (jsonb_typeof(p_value) <> 'object' or octet_length(p_value::text) > 8192)) then
    raise exception 'invalid sync mutation' using errcode = '22023';
  end if;
  if p_scope = 'history' then
    kind := p_value->>'mediaType';
    media := p_value->>'mediaId';
  end if;
  if p_scope in ('progress','history','favorites') then
    media_pattern := identity || case when kind = 'series' and p_scope in ('progress','history')
      then ':[0-9]{1,3}:[1-9][0-9]{0,3}$' else '$' end;
    if coalesce(kind,'') not in ('movie','series') or coalesce(media,'') !~ media_pattern
        or (p_scope <> 'history' and p_item <> kind || '/' || media) then
      raise exception 'invalid media identity' using errcode = '22023';
    end if;
  end if;
  if p_scope = 'history' then
    if gone or p_base <> 0 or p_item <> p_operation::text then
      raise exception 'invalid history event' using errcode = '22023';
    end if;
    insert into public.nuviotrlns_watch_history(event_id,media_type,media_id)
      values(p_operation,kind,media) on conflict (event_id) do nothing;
    if not found and not exists (select 1 from public.nuviotrlns_watch_history
        where event_id=p_operation and user_id=owner_id and media_type=kind and media_id=media) then
      raise exception 'invalid history event' using errcode = '22023';
    end if;
    return jsonb_build_object('status','applied','revision',0);
  end if;

  perform pg_advisory_xact_lock(hashtextextended(owner_id::text || '/sync/' || p_scope || '/' || p_item, 0));
  select * into previous from public.nuviotrlns_sync_revisions r
    where r.user_id=owner_id and r.scope=p_scope and r.item=p_item;
  if previous.operation_id = p_operation then
    return jsonb_build_object('status','duplicate','revision',previous.revision);
  end if;
  next_revision := coalesce(previous.revision, 0);
  if p_base = -1 then
    if next_revision <> 0 or exists (select 1 from public.nuviotrlns_watch_progress
        where user_id=owner_id and media_type=kind and media_id=media) then
      return jsonb_build_object('status','conflict','revision',next_revision);
    end if;
  elsif p_base <> next_revision then
    return jsonb_build_object('status','conflict','revision',next_revision);
  end if;
  if p_scope = 'progress' then
    if gone then
      delete from public.nuviotrlns_watch_progress where user_id=owner_id and media_type=kind and media_id=media;
    else
      if coalesce(jsonb_typeof(p_value->'positionMs'),'') <> 'number' or
        (p_value ? 'durationMs' and jsonb_typeof(p_value->'durationMs') not in ('number','null')) then
        raise exception 'invalid progress' using errcode = '22023';
      end if;
      insert into public.nuviotrlns_watch_progress(media_type,media_id,position_ms,duration_ms)
        values(kind,media,(p_value->>'positionMs')::bigint,(p_value->>'durationMs')::bigint)
        on conflict (user_id,media_type,media_id) do update set position_ms=excluded.position_ms,
          duration_ms=excluded.duration_ms, updated_at=now();
    end if;
  elsif p_scope = 'favorites' then
    if gone then
      delete from public.nuviotrlns_favorites where user_id=owner_id and media_type=kind and media_id=media;
    else
      insert into public.nuviotrlns_favorites(media_type,media_id) values(kind,media) on conflict do nothing;
    end if;
  elsif p_scope = 'preferences' then
    if p_item <> 'default' or gone or coalesce(jsonb_typeof(p_value->'subtitleLanguage'),'') <> 'string'
        or coalesce(jsonb_typeof(p_value->'autoSubtitles'),'') <> 'boolean'
        or coalesce(jsonb_typeof(p_value->'autoNextEpisode'),'') <> 'boolean' then
      raise exception 'invalid preferences' using errcode = '22023';
    end if;
    insert into public.nuviotrlns_playback_preferences(subtitle_language,audio_language,auto_subtitles,auto_next_episode)
      values(p_value->>'subtitleLanguage',p_value->>'audioLanguage',
        (p_value->>'autoSubtitles')::boolean,(p_value->>'autoNextEpisode')::boolean)
      on conflict (user_id) do update set subtitle_language=excluded.subtitle_language, audio_language=excluded.audio_language,
        auto_subtitles=excluded.auto_subtitles, auto_next_episode=excluded.auto_next_episode;
  else
    if p_item !~ '^[a-zA-Z0-9][a-zA-Z0-9._:-]{0,63}$' then
      raise exception 'invalid setting identifier' using errcode = '22023';
    end if;
    if gone then
      delete from public.nuviotrlns_sync_settings where user_id=owner_id and scope=p_scope and item=p_item;
    else
      -- Only ordered identifiers and a list title. Never store provider URLs or credentials.
      if coalesce(jsonb_typeof(p_value->'ids'),'') <> 'array' or jsonb_array_length(p_value->'ids') > 60 or
        exists (select 1 from jsonb_array_elements(p_value->'ids') s(val)
          where jsonb_typeof(s.val) <> 'string' or (s.val #>> '{}') !~ '^[a-zA-Z0-9][a-zA-Z0-9._:-]{0,79}$') or
        (p_scope = 'lists' and (coalesce(jsonb_typeof(p_value->'name'),'') <> 'string'
          or length(p_value->>'name') not between 1 and 80)) then
        raise exception 'invalid sync settings' using errcode = '22023';
      end if;
      insert into public.nuviotrlns_sync_settings(scope,item,value)
        values(p_scope,p_item,case when p_scope='lists' then jsonb_build_object('name',p_value->>'name','ids',p_value->'ids')
          else jsonb_build_object('ids',p_value->'ids') end)
        on conflict (user_id,scope,item) do update set value=excluded.value;
    end if;
  end if;
  next_revision := next_revision + 1;
  insert into public.nuviotrlns_sync_revisions(scope,item,revision,operation_id,removed)
    values(p_scope,p_item,next_revision,p_operation,gone)
    on conflict (user_id,scope,item) do update set revision=excluded.revision,
      operation_id=excluded.operation_id, removed=excluded.removed;
  return jsonb_build_object('status','applied','revision',next_revision);
end;
$$;

revoke all on function public.nuviotrlns_sync_read(text,text,text), public.nuviotrlns_sync_write(text,text,integer,uuid,jsonb)
  from public, anon, authenticated;
grant execute on function public.nuviotrlns_sync_read(text,text,text), public.nuviotrlns_sync_write(text,text,integer,uuid,jsonb)
  to authenticated;

commit;

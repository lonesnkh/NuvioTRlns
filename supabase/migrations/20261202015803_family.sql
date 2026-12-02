begin;

create table if not exists public.nuviotrlns_family_members (
  user_id uuid primary key references auth.users(id) on delete cascade,
  active boolean not null default true,
  created_at timestamptz not null default now()
);

create table if not exists public.nuviotrlns_profiles (
  user_id uuid primary key default auth.uid() references auth.users(id) on delete cascade,
  display_name text not null check (length(display_name) between 1 and 80)
);

create table if not exists public.nuviotrlns_watch_history (
  event_id uuid primary key default gen_random_uuid(),
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  media_type text not null check (media_type in ('movie', 'series')),
  media_id text not null check (length(media_id) between 1 and 128),
  watched_at timestamptz not null default now()
);

create table if not exists public.nuviotrlns_watch_progress (
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  media_type text not null check (media_type in ('movie', 'series')),
  media_id text not null check (length(media_id) between 1 and 128),
  position_ms bigint not null check (position_ms between 0 and 86400000),
  duration_ms bigint check (duration_ms between position_ms and 86400000),
  updated_at timestamptz not null default now(),
  primary key (user_id, media_type, media_id)
);

create table if not exists public.nuviotrlns_favorites (
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  media_type text not null check (media_type in ('movie', 'series')),
  media_id text not null check (length(media_id) between 1 and 128),
  added_at timestamptz not null default now(),
  primary key (user_id, media_type, media_id)
);

create table if not exists public.nuviotrlns_playback_preferences (
  user_id uuid primary key default auth.uid() references auth.users(id) on delete cascade,
  subtitle_language text not null default 'tr' check (subtitle_language ~ '^[A-Za-z]{2,3}(-[A-Za-z]{2})?$'),
  audio_language text check (audio_language ~ '^[A-Za-z]{2,3}(-[A-Za-z]{2})?$'),
  auto_subtitles boolean not null default true,
  auto_next_episode boolean not null default true
);

create index if not exists nuviotrlns_history_owner_time on public.nuviotrlns_watch_history(user_id, watched_at desc);

create table if not exists public.nuviotrlns_addon_links (
  token_hash text primary key check (token_hash ~ '^[0-9a-f]{64}$'),
  user_id uuid not null references public.nuviotrlns_family_members(user_id) on delete cascade,
  expires_at timestamptz not null
);
create index if not exists nuviotrlns_addon_link_owner on public.nuviotrlns_addon_links(user_id, expires_at);

create or replace function public.nuviotrlns_member_active()
returns boolean language sql stable security definer set search_path = '' as $$
  select exists (select 1 from public.nuviotrlns_family_members where user_id = (select auth.uid()) and active);
$$;
revoke all on function public.nuviotrlns_member_active() from public, anon, authenticated;
grant execute on function public.nuviotrlns_member_active() to authenticated;

create or replace function public.nuviotrlns_activate_member(member_email text)
returns boolean language plpgsql security definer set search_path = '' as $$
declare member_id uuid;
begin
  select id into member_id from auth.users where lower(email) = lower(member_email);
  if member_id is null then return false; end if;
  insert into public.nuviotrlns_family_members(user_id, active) values (member_id, true)
    on conflict (user_id) do update set active = excluded.active;
  return true;
end;
$$;
revoke all on function public.nuviotrlns_activate_member(text) from public, anon, authenticated;
grant execute on function public.nuviotrlns_activate_member(text) to service_role;

create or replace function public.nuviotrlns_issue_link(sha256 text)
returns timestamptz language plpgsql security definer set search_path = '' as $$
declare
  owner_id uuid := auth.uid();
  expiry timestamptz := now() + interval '30 days';
begin
  if owner_id is null or not public.nuviotrlns_member_active() or coalesce(sha256, '') !~ '^[0-9a-f]{64}$' then
    return null;
  end if;
  perform pg_advisory_xact_lock(hashtextextended(owner_id::text, 0));
  delete from public.nuviotrlns_addon_links where user_id = owner_id and expires_at <= now();
  if (select count(*) from public.nuviotrlns_addon_links where user_id = owner_id) >= 4 then return null; end if;
  insert into public.nuviotrlns_addon_links(token_hash, user_id, expires_at) values (sha256, owner_id, expiry);
  return expiry;
end;
$$;
revoke all on function public.nuviotrlns_issue_link(text) from public, anon, authenticated;
grant execute on function public.nuviotrlns_issue_link(text) to authenticated;

create or replace function public.nuviotrlns_verify_link(sha256 text)
returns uuid language sql stable security definer set search_path = '' as $$
  select l.user_id from public.nuviotrlns_addon_links l
  join public.nuviotrlns_family_members m on l.user_id = m.user_id
  where l.token_hash = sha256 and l.expires_at > now() and m.active;
$$;
revoke all on function public.nuviotrlns_verify_link(text) from public, anon, authenticated;
grant execute on function public.nuviotrlns_verify_link(text) to anon;

create or replace function public.nuviotrlns_revoke_links()
returns void language sql security definer set search_path = '' as $$
  delete from public.nuviotrlns_addon_links where user_id = (select auth.uid());
$$;
revoke all on function public.nuviotrlns_revoke_links() from public, anon, authenticated;
grant execute on function public.nuviotrlns_revoke_links() to authenticated;

alter table public.nuviotrlns_family_members enable row level security;
revoke all on public.nuviotrlns_family_members from public, anon, authenticated;
grant select on public.nuviotrlns_family_members to authenticated;
drop policy if exists own_membership on public.nuviotrlns_family_members;
create policy own_membership on public.nuviotrlns_family_members for select to authenticated
  using (user_id = (select auth.uid()));

alter table public.nuviotrlns_addon_links enable row level security;
revoke all on public.nuviotrlns_addon_links from public, anon, authenticated;

do $$
declare target text;
begin
  foreach target in array array['nuviotrlns_profiles', 'nuviotrlns_watch_history', 'nuviotrlns_watch_progress', 'nuviotrlns_favorites', 'nuviotrlns_playback_preferences']
  loop
    execute format('alter table public.%I enable row level security', target);
    execute format('revoke all on public.%I from public, anon, authenticated', target);
    execute format('grant select, insert, update, delete on public.%I to authenticated', target);
    execute format('drop policy if exists active_owner on public.%I', target);
    execute format('create policy active_owner on public.%I for all to authenticated
      using (user_id = (select auth.uid()) and (select public.nuviotrlns_member_active()))
      with check (user_id = (select auth.uid()) and (select public.nuviotrlns_member_active()))', target);
  end loop;
end;
$$;

commit;

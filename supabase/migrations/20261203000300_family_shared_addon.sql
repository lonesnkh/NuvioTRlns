create table if not exists public.nuviotrlns_family_shared_addons (
  user_id uuid primary key references public.nuviotrlns_family_members(user_id) on delete cascade,
  token_hash text not null unique check (token_hash ~ '^[0-9a-f]{64}$')
);

alter table public.nuviotrlns_family_shared_addons enable row level security;
revoke all on public.nuviotrlns_family_shared_addons from public, anon, authenticated;

create or replace function public.nuviotrlns_verify_link(sha256 text)
returns uuid language sql stable security definer set search_path = '' as $$
  select coalesce(
    (select l.user_id from public.nuviotrlns_addon_links l
     join public.nuviotrlns_family_members m on m.user_id = l.user_id
     where l.token_hash = sha256 and l.expires_at > now() and m.active),
    (select a.user_id from public.nuviotrlns_family_shared_addons a
     join public.nuviotrlns_family_members m on m.user_id = a.user_id
     where a.token_hash = sha256 and m.active)
  );
$$;

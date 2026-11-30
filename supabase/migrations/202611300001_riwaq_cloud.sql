-- Riwaq Cloud foundation
-- Apply with: supabase db push
create extension if not exists pgcrypto;

create or replace function public.set_updated_at()
returns trigger language plpgsql as $$
begin
  new.updated_at = now();
  return new;
end;
$$;

create table if not exists public.catalog_items (
  id text primary key,
  data jsonb not null check (jsonb_typeof(data) = 'object' and data->>'id' = id),
  is_published boolean not null default false,
  created_by uuid references auth.users(id) on delete set null default auth.uid(),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index if not exists catalog_items_published_updated_idx
  on public.catalog_items (is_published, updated_at desc);
drop trigger if exists catalog_items_set_updated_at on public.catalog_items;
create trigger catalog_items_set_updated_at before update on public.catalog_items
for each row execute function public.set_updated_at();

create or replace view public.published_catalog
with (security_invoker = true) as
select data from public.catalog_items where is_published = true;

create table if not exists public.media_assets (
  id uuid primary key default gen_random_uuid(),
  catalog_item_id text not null references public.catalog_items(id) on delete cascade,
  storage_key text not null unique,
  content_type text not null default 'application/octet-stream',
  byte_size bigint check (byte_size is null or byte_size >= 0),
  duration_seconds integer check (duration_seconds is null or duration_seconds >= 0),
  is_published boolean not null default false,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index if not exists media_assets_item_idx on public.media_assets(catalog_item_id);
drop trigger if exists media_assets_set_updated_at on public.media_assets;
create trigger media_assets_set_updated_at before update on public.media_assets
for each row execute function public.set_updated_at();

create table if not exists public.favorites (
  user_id uuid not null references auth.users(id) on delete cascade default auth.uid(),
  catalog_item_id text not null references public.catalog_items(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (user_id, catalog_item_id)
);

create table if not exists public.playback_progress (
  user_id uuid not null references auth.users(id) on delete cascade default auth.uid(),
  catalog_item_id text not null references public.catalog_items(id) on delete cascade,
  position_ms bigint not null default 0 check (position_ms >= 0),
  duration_ms bigint not null default 0 check (duration_ms >= 0),
  completed boolean not null default false,
  updated_at timestamptz not null default now(),
  primary key (user_id, catalog_item_id)
);
create index if not exists playback_progress_user_updated_idx
  on public.playback_progress(user_id, updated_at desc);

alter table public.catalog_items enable row level security;
alter table public.media_assets enable row level security;
alter table public.favorites enable row level security;
alter table public.playback_progress enable row level security;

drop policy if exists "Published catalog is readable" on public.catalog_items;
create policy "Published catalog is readable" on public.catalog_items
for select to anon, authenticated using (is_published = true);
drop policy if exists "Admins manage catalog" on public.catalog_items;
create policy "Admins manage catalog" on public.catalog_items
for all to authenticated
using ((auth.jwt()->'app_metadata'->>'role') = 'admin')
with check ((auth.jwt()->'app_metadata'->>'role') = 'admin');

-- Media object keys are deliberately not readable from client sessions.
-- The Cloudflare Worker uses the service-role key server-side after validating
-- the caller's Supabase access token. Never expose that key in an app.
drop policy if exists "Admins manage media assets" on public.media_assets;
create policy "Admins manage media assets" on public.media_assets
for all to authenticated
using ((auth.jwt()->'app_metadata'->>'role') = 'admin')
with check ((auth.jwt()->'app_metadata'->>'role') = 'admin');

drop policy if exists "Users manage own favorites" on public.favorites;
create policy "Users manage own favorites" on public.favorites
for all to authenticated
using (auth.uid() = user_id)
with check (auth.uid() = user_id);

drop policy if exists "Users manage own playback progress" on public.playback_progress;
create policy "Users manage own playback progress" on public.playback_progress
for all to authenticated
using (auth.uid() = user_id)
with check (auth.uid() = user_id);

grant select on public.published_catalog to anon, authenticated;
grant select on public.catalog_items to anon, authenticated;
grant insert, update, delete on public.catalog_items to authenticated;
grant select, insert, update, delete on public.media_assets to authenticated;
grant select, insert, update, delete on public.favorites to authenticated;
grant select, insert, update, delete on public.playback_progress to authenticated;

comment on table public.catalog_items is 'Riwaq catalog metadata; no video bytes or signed URLs are stored here.';
comment on table public.media_assets is 'Private Cloudflare R2 object mapping; storage_key is server-only.';

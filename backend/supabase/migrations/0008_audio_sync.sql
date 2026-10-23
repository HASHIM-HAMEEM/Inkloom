-- Audio and split-view sync. Additive and safe to run after 0001-0007.
-- OCR word boxes remain intentionally device-local; they are derived from page/PDF assets.
alter table public.assets drop constraint if exists assets_kind_check;
alter table public.assets add constraint assets_kind_check check (kind in ('pdf', 'image', 'audio'));

create table if not exists public.split_pairs (
  id uuid primary key,
  user_id uuid not null references auth.users(id) on delete cascade,
  left_notebook_id uuid not null references public.notebooks(id) on delete cascade,
  right_notebook_id uuid not null references public.notebooks(id) on delete cascade,
  divider_ratio real not null default 0.5,
  swapped boolean not null default false,
  deleted boolean not null default false,
  updated_at timestamptz not null default now(),
  check (left_notebook_id <> right_notebook_id)
);

create table if not exists public.recordings (
  id uuid primary key,
  user_id uuid not null references auth.users(id) on delete cascade,
  notebook_id uuid not null references public.notebooks(id) on delete cascade,
  title_enc bytea not null,
  started_at timestamptz not null,
  duration_ms bigint not null default 0,
  asset_ids_enc bytea,
  active boolean not null default false,
  deleted boolean not null default false,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.ink_timestamps (
  id text primary key,
  user_id uuid not null references auth.users(id) on delete cascade,
  recording_id uuid not null references public.recordings(id) on delete cascade,
  page_id uuid not null references public.pages(id) on delete cascade,
  item_kind text not null,
  item_key text not null,
  t_ms bigint not null default 0,
  deleted boolean not null default false,
  updated_at timestamptz not null default now(),
  unique (recording_id, page_id, item_kind, item_key)
);

create table if not exists public.audio_markers (
  id uuid primary key,
  user_id uuid not null references auth.users(id) on delete cascade,
  recording_id uuid not null references public.recordings(id) on delete cascade,
  t_ms bigint not null default 0,
  kind text not null,
  deleted boolean not null default false,
  updated_at timestamptz not null default now()
);

create index if not exists split_pairs_user_updated_idx on public.split_pairs(user_id, updated_at, id);
create index if not exists recordings_user_updated_idx on public.recordings(user_id, updated_at, id);
create index if not exists ink_timestamps_user_updated_idx on public.ink_timestamps(user_id, updated_at, id);
create index if not exists audio_markers_user_updated_idx on public.audio_markers(user_id, updated_at, id);
create index if not exists recordings_notebook_idx on public.recordings(notebook_id, started_at);
create index if not exists ink_timestamps_recording_idx on public.ink_timestamps(recording_id, page_id, t_ms);
create index if not exists audio_markers_recording_idx on public.audio_markers(recording_id, t_ms);

do $$ declare t text;
begin
  foreach t in array array['split_pairs','recordings','ink_timestamps','audio_markers'] loop
    execute format('alter table public.%I enable row level security', t);
    execute format('drop policy if exists %I_owner on public.%I', t, t);
    execute format('create policy %I_owner on public.%I for all using (auth.uid() = user_id) with check (auth.uid() = user_id)', t, t);
    -- No updated_at trigger: the client owns updated_at for last-writer-wins (see 0002_sync.sql).
    execute format('drop trigger if exists %I_updated_at on public.%I', t, t);
  end loop;
end $$;

do $$ begin
  if exists (select 1 from pg_publication where pubname = 'powersync') then
    alter publication powersync add table public.split_pairs;
    alter publication powersync add table public.recordings;
    alter publication powersync add table public.ink_timestamps;
    alter publication powersync add table public.audio_markers;
  end if;
exception when duplicate_object then null;
end $$;

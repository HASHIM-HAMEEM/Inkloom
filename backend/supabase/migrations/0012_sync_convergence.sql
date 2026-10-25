-- Inkloom v49 sync convergence.
-- Additive and fail-closed: clients must call sync_apply_row and must never fall back to
-- the old unconditional on_conflict upsert protocol after this migration is activated.
-- Rollback is intentionally separate (see backend/supabase/fixtures/0012_sync_convergence_rollback.sql).

begin;

create sequence if not exists public.sync_server_version_seq;
grant usage, select on sequence public.sync_server_version_seq to authenticated;

-- Every mutable REST-synced row receives a server order token. Client updated_at is retained
-- for existing data shape/compatibility, but it is no longer a replication watermark.
do $$
declare
  t text;
begin
  foreach t in array array[
    'assets','folders','tags','notebooks','pages','split_pairs','recordings','notebook_tags',
    'ink_timestamps','audio_markers','stroke_batches','text_blocks','page_images','recognition','pdf_marks'
  ] loop
    execute format('alter table public.%I add column if not exists sync_version bigint', t);
    execute format('update public.%I set sync_version = nextval(''public.sync_server_version_seq'') where sync_version is null', t);
    execute format('alter table public.%I alter column sync_version set default nextval(''public.sync_server_version_seq'')', t);
    execute format('alter table public.%I alter column sync_version set not null', t);
    execute format('create index if not exists %I on public.%I(user_id, sync_version, id)', t || '_user_sync_version_idx', t);
  end loop;
end $$;

create or replace function public.stamp_sync_version()
returns trigger
language plpgsql
volatile
set search_path = pg_catalog, public
as $$
begin
  new.sync_version := nextval('public.sync_server_version_seq');
  new.updated_at := clock_timestamp();
  return new;
end;
$$;

do $$
declare
  t text;
begin
  foreach t in array array[
    'assets','folders','tags','notebooks','pages','split_pairs','recordings','notebook_tags',
    'ink_timestamps','audio_markers','stroke_batches','text_blocks','page_images','recognition','pdf_marks'
  ] loop
    execute format('drop trigger if exists %I on public.%I', t || '_stamp_sync_version', t);
    execute format('create trigger %I before insert or update on public.%I for each row execute function public.stamp_sync_version()', t || '_stamp_sync_version', t);
  end loop;
end $$;

-- Existing foreign keys prevent missing parents, but do not prevent a child from naming a
-- same-ID row owned by another account. These checks cover the relationships already present
-- in the schema; no new parent relationship is guessed here.
create or replace function public.validate_sync_parent_owner()
returns trigger
language plpgsql
volatile
set search_path = pg_catalog, public
as $$
declare
  owner_id uuid;
begin
  if tg_table_name = 'pages' then
    select user_id into owner_id from public.notebooks where id = new.notebook_id;
    if owner_id is distinct from new.user_id then raise exception 'sync parent owner mismatch: pages.notebook_id'; end if;
    if new.asset_id is not null then
      select user_id into owner_id from public.assets where id = new.asset_id;
      if owner_id is distinct from new.user_id then raise exception 'sync parent owner mismatch: pages.asset_id'; end if;
    end if;
  elsif tg_table_name in ('stroke_batches','text_blocks','recognition') then
    select user_id into owner_id from public.pages where id = new.page_id;
    if owner_id is distinct from new.user_id then raise exception 'sync parent owner mismatch: child.page_id'; end if;
  elsif tg_table_name = 'page_images' then
    select user_id into owner_id from public.pages where id = new.page_id;
    if owner_id is distinct from new.user_id then raise exception 'sync parent owner mismatch: page_images.page_id'; end if;
    select user_id into owner_id from public.assets where id = new.asset_id;
    if owner_id is distinct from new.user_id then raise exception 'sync parent owner mismatch: page_images.asset_id'; end if;
  elsif tg_table_name = 'notebook_tags' then
    select user_id into owner_id from public.notebooks where id = new.notebook_id;
    if owner_id is distinct from new.user_id then raise exception 'sync parent owner mismatch: notebook_tags.notebook_id'; end if;
    select user_id into owner_id from public.tags where id = new.tag_id;
    if owner_id is distinct from new.user_id then raise exception 'sync parent owner mismatch: notebook_tags.tag_id'; end if;
  elsif tg_table_name = 'recordings' then
    select user_id into owner_id from public.notebooks where id = new.notebook_id;
    if owner_id is distinct from new.user_id then raise exception 'sync parent owner mismatch: recordings.notebook_id'; end if;
  elsif tg_table_name = 'split_pairs' then
    select user_id into owner_id from public.notebooks where id = new.left_notebook_id;
    if owner_id is distinct from new.user_id then raise exception 'sync parent owner mismatch: split_pairs.left_notebook_id'; end if;
    select user_id into owner_id from public.notebooks where id = new.right_notebook_id;
    if owner_id is distinct from new.user_id then raise exception 'sync parent owner mismatch: split_pairs.right_notebook_id'; end if;
  elsif tg_table_name = 'ink_timestamps' then
    select user_id into owner_id from public.recordings where id = new.recording_id;
    if owner_id is distinct from new.user_id then raise exception 'sync parent owner mismatch: ink_timestamps.recording_id'; end if;
    select user_id into owner_id from public.pages where id = new.page_id;
    if owner_id is distinct from new.user_id then raise exception 'sync parent owner mismatch: ink_timestamps.page_id'; end if;
  elsif tg_table_name = 'audio_markers' then
    select user_id into owner_id from public.recordings where id = new.recording_id;
    if owner_id is distinct from new.user_id then raise exception 'sync parent owner mismatch: audio_markers.recording_id'; end if;
  elsif tg_table_name = 'pdf_marks' then
    select user_id into owner_id from public.notebooks where id = new.notebook_id;
    if owner_id is distinct from new.user_id then raise exception 'sync parent owner mismatch: pdf_marks.notebook_id'; end if;
    select user_id into owner_id from public.pages where id = new.page_id;
    if owner_id is distinct from new.user_id then raise exception 'sync parent owner mismatch: pdf_marks.page_id'; end if;
  elsif tg_table_name = 'notebooks' then
    if new.folder_id is not null then
      select user_id into owner_id from public.folders where id = new.folder_id;
      if owner_id is distinct from new.user_id then raise exception 'sync parent owner mismatch: notebooks.folder_id'; end if;
    end if;
    if new.file_asset_id is not null then
      select user_id into owner_id from public.assets where id = new.file_asset_id;
      if owner_id is distinct from new.user_id then raise exception 'sync parent owner mismatch: notebooks.file_asset_id'; end if;
    end if;
  end if;
  return new;
end;
$$;

do $$
declare
  t text;
begin
  foreach t in array array['pages','stroke_batches','text_blocks','recognition','page_images','notebook_tags','recordings','split_pairs','ink_timestamps','audio_markers','pdf_marks','notebooks'] loop
    execute format('drop trigger if exists %I on public.%I', t || '_validate_parent_owner', t);
    execute format('create constraint trigger %I after insert or update on public.%I deferrable initially immediate for each row execute function public.validate_sync_parent_owner()', t || '_validate_parent_owner', t);
  end loop;
end $$;

-- One atomic compare-and-set boundary for every mutable row. A missing expected version means
-- "insert only"; an existing row is returned as a conflict and is never overwritten.
create or replace function public.sync_apply_row(
  p_table text,
  p_payload jsonb,
  p_expected_version bigint default null
)
returns table(applied boolean, inserted boolean, conflict boolean, current_row jsonb)
language plpgsql
security invoker
volatile
set search_path = pg_catalog, public
as $$
declare
  allowed constant text[] := array[
    'assets','folders','tags','notebooks','pages','split_pairs','recordings','notebook_tags',
    'ink_timestamps','audio_markers','stroke_batches','text_blocks','page_images','recognition','pdf_marks'
  ];
  id_text text;
  cols text;
  incoming_cols text;
  set_clause text;
  current jsonb;
  has_created_at boolean;
begin
  if not (p_table = any(allowed)) then raise exception 'sync table is not allowed'; end if;
  id_text := p_payload->>'id';
  if id_text is null or id_text = '' then raise exception 'sync payload has no id'; end if;

  select
    string_agg(format('%I', c.column_name), ', ' order by c.ordinal_position)
      filter (where c.column_name not in ('user_id','created_at','updated_at','sync_version')),
    string_agg(format('incoming.%I', c.column_name), ', ' order by c.ordinal_position)
      filter (where c.column_name not in ('user_id','created_at','updated_at','sync_version')),
    string_agg(format('%I = incoming.%I', c.column_name, c.column_name), ', ' order by c.ordinal_position)
      filter (where c.column_name not in ('id','user_id','created_at','updated_at','sync_version'))
  into cols, incoming_cols, set_clause
  from information_schema.columns c
  where c.table_schema = 'public'
    and c.table_name = p_table
    and c.column_name in (select jsonb_object_keys(p_payload))
    and c.column_name not in ('user_id','created_at','updated_at','sync_version');

  select exists (
    select 1 from information_schema.columns c
    where c.table_schema = 'public' and c.table_name = p_table and c.column_name = 'created_at'
  ) into has_created_at;

  execute format('select to_jsonb(t) from public.%I t where t.id::text = $1 and t.user_id = auth.uid()', p_table)
    using id_text into current;

  if current is not null then
    if p_expected_version is null or (current->>'sync_version')::bigint <> p_expected_version then
      return query select false, false, true, current;
      return;
    end if;
    if set_clause is null then raise exception 'sync payload has no mutable fields'; end if;
    execute format(
      'update public.%I t set %s from jsonb_populate_record(null::public.%I, $1) incoming where t.id::text = $2 and t.user_id = auth.uid() and t.sync_version = $3 returning to_jsonb(t)',
      p_table, set_clause, p_table
    ) using p_payload, id_text, p_expected_version into current;
    if current is null then
      execute format('select to_jsonb(t) from public.%I t where t.id::text = $1 and t.user_id = auth.uid()', p_table)
        using id_text into current;
      return query select false, false, true, current;
      return;
    end if;
    return query select true, false, false, current;
    return;
  end if;

  if cols is null then raise exception 'sync payload has no insertable fields'; end if;
  begin
    if has_created_at then
      execute format(
        'insert into public.%I (%s, created_at, user_id) select %s, clock_timestamp(), auth.uid() from jsonb_populate_record(null::public.%I, $1) incoming',
        p_table, cols, incoming_cols, p_table
      ) using p_payload;
    else
      execute format(
        'insert into public.%I (%s, user_id) select %s, auth.uid() from jsonb_populate_record(null::public.%I, $1) incoming',
        p_table, cols, incoming_cols, p_table
      ) using p_payload;
    end if;
  exception when unique_violation then
    execute format('select to_jsonb(t) from public.%I t where t.id::text = $1 and t.user_id = auth.uid()', p_table)
      using id_text into current;
    return query select false, false, true, current;
    return;
  end;
  execute format('select to_jsonb(t) from public.%I t where t.id::text = $1 and t.user_id = auth.uid()', p_table)
    using id_text into current;
  return query select true, true, false, current;
end;
$$;

grant execute on function public.sync_apply_row(text, jsonb, bigint) to authenticated;

create or replace function public.sync_capabilities()
returns table(schema_version text)
language sql
security invoker
stable
set search_path = pg_catalog, public
as $$
  select 'sync_convergence.v1'::text;
$$;

grant execute on function public.sync_capabilities() to authenticated;

commit;

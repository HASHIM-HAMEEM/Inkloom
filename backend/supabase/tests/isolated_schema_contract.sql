-- Inkloom backend contract check. Run only in a disposable Supabase/Postgres clone after
-- applying migrations 0001..0013 in order. This file performs metadata-only assertions and
-- rolls back its transaction; it does not read note contents or production data.
\set ON_ERROR_STOP on
begin;

do $assert$
declare
  required_tables text[] := array[
    'notebooks','pages','stroke_batches','text_blocks','assets','recognition','device_keys',
    'folders','tags','notebook_tags','page_images','pdf_marks','split_pairs','recordings',
    'ink_timestamps','audio_markers','ink_history','audio_recording_references',
    'audio_storage_tombstones'
  ];
  mutable_tables text[] := array[
    'assets','folders','tags','notebooks','pages','split_pairs','recordings','notebook_tags',
    'ink_timestamps','audio_markers','stroke_batches','text_blocks','page_images','recognition','pdf_marks'
  ];
  name text;
  missing text[] := '{}';
  missing_rls text[] := '{}';
  missing_publication text[] := '{}';
begin
  foreach name in array required_tables loop
    if to_regclass('public.' || name) is null then missing := array_append(missing, name); end if;
  end loop;
  if cardinality(missing) > 0 then raise exception 'missing required public tables: %', missing; end if;

  foreach name in array mutable_tables loop
    if not exists (
      select 1 from pg_class c join pg_namespace n on n.oid = c.relnamespace
      where n.nspname = 'public' and c.relname = name and c.relrowsecurity
    ) then missing_rls := array_append(missing_rls, name); end if;
    if not exists (
      select 1 from pg_publication_tables
      where pubname = 'powersync' and schemaname = 'public' and tablename = name
    ) then missing_publication := array_append(missing_publication, name); end if;
  end loop;
  if cardinality(missing_rls) > 0 then raise exception 'RLS is not enabled for: %', missing_rls; end if;
  if cardinality(missing_publication) > 0 then raise exception 'powersync publication is missing: %', missing_publication; end if;

  if not exists (
    select 1 from information_schema.columns
    where table_schema = 'public' and table_name = 'text_blocks'
      and column_name = 'font_size_pt' and is_nullable = 'NO'
      and column_default like '%12%'
  ) then raise exception '0013 text_blocks.font_size_pt contract missing'; end if;
  if not exists (
    select 1 from information_schema.columns
    where table_schema = 'public' and table_name = 'text_blocks'
      and column_name = 'rotation_degrees' and is_nullable = 'NO'
      and column_default like '%0%'
  ) then raise exception '0013 text_blocks.rotation_degrees contract missing'; end if;
  foreach name in array mutable_tables loop
    if not exists (
      select 1 from information_schema.columns
      where table_schema = 'public' and table_name = name
        and column_name = 'sync_version' and is_nullable = 'NO'
    ) then raise exception '0012 sync_version contract missing for %', name; end if;
  end loop;

  if to_regprocedure('public.sync_apply_row(text,jsonb,bigint)') is null then raise exception 'sync_apply_row RPC missing'; end if;
  if to_regprocedure('public.sync_capabilities()') is null then raise exception 'sync_capabilities RPC missing'; end if;
  if not has_function_privilege('authenticated', 'public.sync_apply_row(text,jsonb,bigint)', 'EXECUTE') then raise exception 'authenticated cannot execute sync_apply_row'; end if;
  if not has_function_privilege('authenticated', 'public.sync_capabilities()', 'EXECUTE') then raise exception 'authenticated cannot execute sync_capabilities'; end if;
  if has_function_privilege('anon', 'public.sync_apply_row(text,jsonb,bigint)', 'EXECUTE') then raise exception 'anon must not execute sync_apply_row'; end if;
  if has_function_privilege('anon', 'public.sync_capabilities()', 'EXECUTE') then raise exception 'anon must not execute sync_capabilities'; end if;

  if not exists (select 1 from storage.buckets where id = 'assets' and name = 'assets' and public = false) then
    raise exception 'assets storage bucket must exist and remain private';
  end if;
  if not exists (select 1 from pg_policies where schemaname = 'storage' and tablename = 'objects' and policyname = 'assets owner') then
    raise exception 'storage.objects assets owner policy missing';
  end if;
  if not exists (select 1 from pg_policies where schemaname = 'storage' and tablename = 'objects' and policyname = 'audio_storage_delete_guard') then
    raise exception 'audio storage delete guard policy missing';
  end if;
end
$assert$;

-- The registry is intentionally outside the 0012 CAS table list: SyncManager uses a separate,
-- account-scoped device_keys upsert for passphrase salt/check metadata. The test script above
-- exercises the 0012 RPC used by all mutable notebook/content rows.
rollback;

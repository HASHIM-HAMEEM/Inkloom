-- READ-ONLY verification for the exact project configured in Inkloom.
-- Run in the Supabase SQL editor or psql with metadata-only access. No DDL, DML,
-- storage mutation, account mutation, or note-content read occurs.

-- 0012 must cover every mutable table used by SyncEngine.TABLES.
select table_name, column_name, data_type, is_nullable, column_default
from information_schema.columns
where table_schema = 'public'
  and table_name in (
    'assets','folders','tags','notebooks','pages','split_pairs','recordings','notebook_tags',
    'ink_timestamps','audio_markers','stroke_batches','text_blocks','page_images','recognition','pdf_marks'
  )
  and column_name = 'sync_version'
order by table_name;

-- 0013 is intentionally minimal: these two fields only. h_pt is not part of the
-- migration or current Android payload and must not be added as an unreviewed extra.
select column_name, data_type, is_nullable, column_default
from information_schema.columns
where table_schema = 'public'
  and table_name = 'text_blocks'
  and column_name in ('font_size_pt','rotation_degrees','h_pt')
order by column_name;

select p.oid::regprocedure as function_signature,
       p.prosecdef as security_definer,
       has_function_privilege('authenticated', p.oid, 'EXECUTE') as authenticated_execute,
       has_function_privilege('anon', p.oid, 'EXECUTE') as anon_execute
from pg_proc p
join pg_namespace n on n.oid = p.pronamespace
where n.nspname = 'public'
  and p.oid in (
    'public.sync_capabilities()'::regprocedure,
    'public.sync_apply_row(text,jsonb,bigint)'::regprocedure
  )
order by function_signature::text;

select schemaname, tablename, policyname, permissive, roles, cmd
from pg_policies
where (schemaname = 'public' and tablename in (
    'assets','folders','tags','notebooks','pages','split_pairs','recordings','notebook_tags',
    'ink_timestamps','audio_markers','stroke_batches','text_blocks','page_images','recognition','pdf_marks',
    'device_keys','ink_history','audio_recording_references','audio_storage_tombstones'
  ))
   or (schemaname = 'storage' and tablename = 'objects')
order by schemaname, tablename, policyname;

select id, name, public
from storage.buckets
where id = 'assets';

select pubname, schemaname, tablename
from pg_publication_tables
where pubname = 'powersync'
order by tablename;

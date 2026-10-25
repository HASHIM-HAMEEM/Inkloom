-- Disposable rollback only. Review and run inside a throwaway database transaction.
begin;

do $$
declare t text;
begin
  foreach t in array array[
    'assets','folders','tags','notebooks','pages','split_pairs','recordings','notebook_tags',
    'ink_timestamps','audio_markers','stroke_batches','text_blocks','page_images','recognition','pdf_marks'
  ] loop
    execute format('drop trigger if exists %I on public.%I', t || '_stamp_sync_version', t);
    execute format('drop trigger if exists %I on public.%I', t || '_validate_parent_owner', t);
    execute format('drop index if exists public.%I', t || '_user_sync_version_idx');
    execute format('alter table public.%I drop column if exists sync_version', t);
  end loop;
end $$;

drop function if exists public.sync_apply_row(text, jsonb, bigint);
drop function if exists public.sync_capabilities();
drop function if exists public.validate_sync_parent_owner();
drop function if exists public.stamp_sync_version();
drop sequence if exists public.sync_server_version_seq;

-- Inspect before COMMIT in a disposable fixture. Production rollback must be separately approved.
commit;

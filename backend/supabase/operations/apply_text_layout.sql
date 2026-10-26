-- Run in the Supabase SQL Editor for the SAME project configured in the app.
-- Requires migrations 0001..0012. This script does not install missing predecessors.
begin;
do $$
begin
  if to_regprocedure('public.sync_apply_row(text,jsonb,bigint)') is null then
    raise exception 'Apply repository migrations 0001 through 0012 in order before this patch';
  end if;
end $$;
alter table public.text_blocks add column if not exists font_size_pt real not null default 12;
alter table public.text_blocks add column if not exists rotation_degrees real not null default 0;
notify pgrst, 'reload schema';
commit;

-- Both rows should appear, nullable = NO, defaults 12 and 0.
select column_name, data_type, is_nullable, column_default
from information_schema.columns
where table_schema = 'public' and table_name = 'text_blocks'
  and column_name in ('font_size_pt', 'rotation_degrees')
order by column_name;

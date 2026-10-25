-- Apply after 0012_sync_convergence. The RPC uses the current table row type.
-- Existing text rows retain the Android default; future writes preserve their actual size.
alter table public.text_blocks add column if not exists font_size_pt real not null default 12;
alter table public.text_blocks add column if not exists rotation_degrees real not null default 0;
notify pgrst, 'reload schema';

-- Conflict-safe ink history. Additive: no live data is read or changed by this migration.
-- Every revision remains encrypted with the account/device content key. This table is intentionally
-- append-only and is suitable for optional backup export after integration.
create table if not exists public.ink_history (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  page_id uuid not null references public.pages(id) on delete cascade,
  layer integer not null,
  revision integer not null,
  stroke_count integer not null default 0,
  data_enc bytea not null,
  byte_size integer not null default 0,
  source_updated_at timestamptz not null,
  captured_at timestamptz not null default clock_timestamp(),
  source text not null default 'server-overwrite',
  check (layer >= 0),
  check (revision >= 1),
  check (stroke_count >= 0)
);

alter table public.ink_history enable row level security;
grant select on public.ink_history to authenticated;
drop policy if exists ink_history_owner on public.ink_history;
create policy ink_history_owner on public.ink_history
  for all using (auth.uid() = user_id)
  with check (auth.uid() = user_id);

create index if not exists ink_history_page_cursor_idx
  on public.ink_history(user_id, page_id, layer, captured_at desc, id desc);
create index if not exists ink_history_user_cursor_idx
  on public.ink_history(user_id, captured_at desc, id desc);

create or replace function public.reject_ink_history_mutation()
returns trigger
language plpgsql
set search_path = pg_catalog, public
as $$
begin
  -- FK cascades from auth.users/pages must remove dependent history successfully. A direct
  -- client UPDATE/DELETE fires at depth 1 and remains forbidden.
  if pg_trigger_depth() > 1 then
    return old;
  end if;
  raise exception 'ink_history is append-only';
end;
$$;

drop trigger if exists ink_history_append_only on public.ink_history;
create trigger ink_history_append_only
  before update or delete on public.ink_history
  for each row execute function public.reject_ink_history_mutation();

-- SECURITY DEFINER is limited to this function and uses a fixed search_path. The trigger runs with
-- the row's user_id, never auth.uid(), so an older client that overwrites a row still preserves it.
create or replace function public.capture_stroke_batch_revision()
returns trigger
language plpgsql
security definer
set search_path = pg_catalog, public
as $$
begin
  if tg_op = 'DELETE' and pg_trigger_depth() > 1 and
     (not exists (select 1 from public.pages where id = old.page_id)
      or not exists (select 1 from auth.users where id = old.user_id)) then return old; end if;
  if (tg_op = 'UPDATE' and (old.data_enc is distinct from new.data_enc
      or old.revision is distinct from new.revision
      or old.stroke_count is distinct from new.stroke_count
      or old.page_id is distinct from new.page_id
      or old.layer is distinct from new.layer
      or old.user_id is distinct from new.user_id
      or old.byte_size is distinct from new.byte_size))
     or tg_op = 'DELETE' then
    insert into public.ink_history(
      user_id, page_id, layer, revision, stroke_count, data_enc, byte_size,
      source_updated_at, captured_at, source
    ) values (
      old.user_id, old.page_id, old.layer, old.revision, old.stroke_count,
      old.data_enc, old.byte_size, old.updated_at, clock_timestamp(),
      case when tg_op = 'DELETE' then 'server-delete' else 'server-overwrite' end
    );
  end if;
  return case when tg_op = 'DELETE' then old else new end;
end;
$$;
revoke all on function public.capture_stroke_batch_revision() from public;
revoke all on function public.reject_ink_history_mutation() from public;

drop trigger if exists stroke_batches_capture_revision on public.stroke_batches;
create trigger stroke_batches_capture_revision
  before update or delete on public.stroke_batches
  for each row execute function public.capture_stroke_batch_revision();

-- Do not publish history by default: clients can page it through authenticated REST when a future
-- recovery UI needs server history. A backup helper should export ink_history after the core bundle.
-- If a deployment uses a publication, this is deliberately additive and safe to opt into later.

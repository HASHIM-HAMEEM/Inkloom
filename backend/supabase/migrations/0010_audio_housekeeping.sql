-- Audio housekeeping metadata and guarded planning/leases.
-- This migration does not remove rows or storage objects. Future object removal must be
-- performed by an authenticated client only after a lease and then recorded as a tombstone.
-- All functions are SECURITY INVOKER and require auth.uid(); no service/admin key is used.
alter table public.assets add column if not exists audio_removed_at timestamptz;
alter table public.recordings add column if not exists deleted_at timestamptz;
alter table public.recordings add column if not exists manifest_complete boolean not null default false;
alter table public.recordings add column if not exists manifest_updated_at timestamptz;
alter table public.recordings add column if not exists cleanup_lease_id uuid;
alter table public.recordings add column if not exists cleanup_lease_expires_at timestamptz;

create table if not exists public.audio_recording_references (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  recording_id uuid not null references public.recordings(id) on delete cascade,
  object_id text not null,
  source text not null,
  shared boolean not null default false,
  live boolean not null default true,
  updated_at timestamptz not null default now(),
  unique (recording_id, object_id, source)
);
create index if not exists audio_recording_references_object_idx
  on public.audio_recording_references(object_id, source, recording_id);
create index if not exists audio_recording_references_recording_idx
  on public.audio_recording_references(recording_id, live, shared);

-- Once an object is actually removed, this row is immutable. A later manifest registration
-- cannot restore a live reference to the missing object; GC is therefore monotonic.
create table if not exists public.audio_storage_tombstones (
  object_id text primary key,
  owner_id uuid not null references auth.users(id) on delete cascade,
  recording_id uuid not null references public.recordings(id) on delete cascade,
  removed_at timestamptz not null default now()
);
alter table public.audio_storage_tombstones enable row level security;
drop policy if exists audio_storage_tombstones_owner on public.audio_storage_tombstones;
create policy audio_storage_tombstones_owner on public.audio_storage_tombstones
  for select using (auth.uid() = owner_id);
create policy audio_storage_tombstones_insert_owner on public.audio_storage_tombstones
  for insert with check (auth.uid() = owner_id);
revoke update, delete on public.audio_storage_tombstones from public, anon, authenticated;
grant select, insert on public.audio_storage_tombstones to authenticated;

create or replace function public.audio_storage_tombstone_immutable()
returns trigger language plpgsql volatile set search_path = public as $$
begin
  if TG_OP <> 'INSERT' then
    if TG_OP = 'DELETE' and pg_trigger_depth() > 1 then return old; end if;
    raise exception 'audio storage tombstones are immutable';
  end if;
  return new;
end;
$$;
drop trigger if exists audio_storage_tombstone_immutable on public.audio_storage_tombstones;
create trigger audio_storage_tombstone_immutable
  before update or delete on public.audio_storage_tombstones
  for each row execute function public.audio_storage_tombstone_immutable();

create or replace function public.audio_reference_tombstone_guard()
returns trigger language plpgsql volatile set search_path = public as $$
begin
  -- The same lock order as storage removal; a new reference cannot commit after a deletion.
  perform public.audio_housekeeping_lock(new.recording_id);
  perform pg_advisory_xact_lock(hashtextextended(new.object_id, 1));
  if new.source = 'audio' and (new.live or new.shared) and exists (
    select 1 from public.audio_storage_tombstones t where t.object_id = new.object_id
  ) then
    raise exception 'audio object has an immutable GC tombstone';
  end if;
  return new;
end;
$$;
drop trigger if exists audio_reference_tombstone_guard on public.audio_recording_references;
create trigger audio_reference_tombstone_guard
  before insert or update on public.audio_recording_references
  for each row execute function public.audio_reference_tombstone_guard();

create or replace function public.audio_housekeeping_lock(p_recording_id uuid)
returns boolean language plpgsql volatile set search_path = public as $$
begin
  if p_recording_id is null then return false; end if;
  perform pg_advisory_xact_lock(hashtextextended(p_recording_id::text, 0));
  return true;
end;
$$;

create or replace function public.audio_housekeeping_serialise()
returns trigger language plpgsql volatile set search_path = public as $$
begin
  perform public.audio_housekeeping_lock(coalesce(new.recording_id, old.recording_id));
  if TG_OP = 'DELETE' then return old; else return new; end if;
end;
$$;

create or replace function public.recording_housekeeping_serialise()
returns trigger language plpgsql volatile set search_path = public as $$
begin
  perform public.audio_housekeeping_lock(coalesce(new.id, old.id));
  if TG_OP = 'DELETE' then return old; else return new; end if;
end;
$$;

drop trigger if exists recordings_housekeeping_serialise on public.recordings;
create trigger recordings_housekeeping_serialise
  before update of deleted, active, deleted_at, manifest_complete on public.recordings
  for each row execute function public.recording_housekeeping_serialise();
drop trigger if exists audio_refs_housekeeping_serialise on public.audio_recording_references;
create trigger audio_refs_housekeeping_serialise
  before insert or update or delete on public.audio_recording_references
  for each row execute function public.audio_housekeeping_serialise();
drop trigger if exists ink_housekeeping_serialise on public.ink_timestamps;
create trigger ink_housekeeping_serialise
  before insert or update or delete on public.ink_timestamps
  for each row execute function public.audio_housekeeping_serialise();
drop trigger if exists marker_housekeeping_serialise on public.audio_markers;
create trigger marker_housekeeping_serialise
  before insert or update or delete on public.audio_markers
  for each row execute function public.audio_housekeeping_serialise();

alter table public.audio_recording_references enable row level security;
grant select, insert, update on public.audio_recording_references to authenticated;
drop policy if exists audio_recording_references_owner on public.audio_recording_references;
create policy audio_recording_references_owner on public.audio_recording_references
  for all using (auth.uid() = user_id) with check (auth.uid() = user_id);

create index if not exists recordings_housekeeping_idx
  on public.recordings(user_id, deleted, active, deleted_at, id)
  where deleted = true and active = false and manifest_complete = true;

-- Registration is the only client metadata path. Asset IDs are resolved server-side, so a
-- client cannot register an arbitrary storage name. Empty or incomplete legacy manifests fail.
create or replace function public.audio_register_manifest(
  p_owner_id uuid,
  p_recording_id uuid,
  p_asset_ids uuid[],
  p_deleted boolean,
  p_active boolean,
  p_updated_at timestamptz
) returns boolean
language plpgsql volatile set search_path = public as $$
declare
  object_names text[];
  expected_count integer;
  actual_count integer;
  object_name text;
begin
  if auth.uid() is null or p_owner_id is null or p_owner_id <> auth.uid()
     or p_recording_id is null or p_updated_at is null
     or p_asset_ids is null or coalesce(array_length(p_asset_ids, 1), 0) = 0 then
    return false;
  end if;
  perform public.audio_housekeeping_lock(p_recording_id);
  select count(*)::integer, array_agg(a.storage_key order by a.id)
    into actual_count, object_names
    from public.assets a
   where a.user_id = auth.uid()
     and a.id = any(p_asset_ids)
     and a.kind = 'audio'
     and a.storage_key is not null
     and length(a.storage_key) > 0;
  expected_count := array_length(p_asset_ids, 1);
  if actual_count <> expected_count or array_length(object_names, 1) <> expected_count then return false; end if;
  foreach object_name in array object_names loop
    if exists (select 1 from public.audio_storage_tombstones t where t.object_id = object_name) then
      return false;
    end if;
  end loop;
  if not exists (select 1 from public.recordings r where r.id = p_recording_id and r.user_id = auth.uid()
      and r.updated_at = p_updated_at and r.deleted = p_deleted and r.active = p_active) then
    return false;
  end if;

  update public.recordings r set
    deleted = p_deleted,
    active = p_active,
    deleted_at = case when p_deleted then coalesce(r.deleted_at, p_updated_at) else null end,
    manifest_complete = true,
    manifest_updated_at = p_updated_at,
    updated_at = p_updated_at
   where r.id = p_recording_id and r.user_id = auth.uid();

  -- Stale names remain auditable but are no longer live; no metadata row is removed.
  update public.audio_recording_references ref set live = false, updated_at = p_updated_at
   where ref.recording_id = p_recording_id and ref.user_id = auth.uid()
     and ref.source = 'audio' and not (ref.object_id = any(object_names));
  foreach object_name in array object_names loop
    insert into public.audio_recording_references(user_id, recording_id, object_id, source, shared, live, updated_at)
    values (auth.uid(), p_recording_id, object_name, 'audio', false, not p_deleted, p_updated_at)
    on conflict (recording_id, object_id, source) do update set
      user_id = excluded.user_id, live = excluded.live, updated_at = excluded.updated_at;
  end loop;
  return true;
exception when others then
  -- Registration is fail closed on schema, owner, or malformed legacy data problems.
  return false;
end;
$$;

-- Cursor pagination is deterministic and excludes active/shared/referenced/incomplete rows.
create or replace function public.audio_housekeeping_page(
  p_after_id uuid default null,
  p_limit integer default 50,
  p_retention interval default interval '7 days'
) returns table(recording_id uuid, deleted_at timestamptz, manifest_updated_at timestamptz)
language sql stable set search_path = public
as $$
  select r.id, r.deleted_at, r.manifest_updated_at
  from public.recordings r
  where auth.uid() is not null
    and r.user_id = auth.uid()
    and r.deleted = true and r.active = false
    and r.deleted_at is not null and r.deleted_at <= now() - p_retention
    and r.manifest_complete = true
    and (p_after_id is null or r.id > p_after_id)
    and exists (select 1 from public.audio_recording_references remaining
       where remaining.recording_id = r.id and remaining.source = 'audio'
       and not exists (select 1 from public.audio_storage_tombstones t where t.object_id = remaining.object_id))
    and not exists (
      select 1 from public.audio_recording_references ref
      where ref.recording_id = r.id and ref.user_id = auth.uid()
        and (ref.live = true or ref.shared = true)
    )
    and not exists (select 1 from public.ink_timestamps it where it.recording_id = r.id and it.deleted = false)
    and not exists (select 1 from public.audio_markers am where am.recording_id = r.id and am.deleted = false)
  order by r.id limit greatest(1, least(coalesce(p_limit, 50), 500));
$$;

-- Claim is metadata-only. A future client must perform storage deletion separately and call the
-- immutable tombstone function only after success. There is deliberately no SQL storage delete.
create or replace function public.audio_housekeeping_claim(
  p_recording_id uuid, p_lease_id uuid, p_lease_seconds integer default 300
) returns boolean
language plpgsql volatile set search_path = public as $$
declare claimed integer;
begin
  if auth.uid() is null or p_lease_id is null then return false; end if;
  perform public.audio_housekeeping_lock(p_recording_id);
  update public.recordings r set cleanup_lease_id = p_lease_id,
      cleanup_lease_expires_at = now() + make_interval(secs => greatest(30, least(coalesce(p_lease_seconds, 300), 3600)))
  where r.id = p_recording_id and r.user_id = auth.uid()
    and r.deleted = true and r.active = false
    and r.deleted_at is not null and r.deleted_at <= now() - interval '7 days'
    and r.manifest_complete = true
    and (r.cleanup_lease_id is null or r.cleanup_lease_expires_at < now())
    and not exists (select 1 from public.audio_recording_references ref where ref.recording_id = r.id and ref.user_id = auth.uid() and (ref.live or ref.shared))
    and not exists (select 1 from public.ink_timestamps it where it.recording_id = r.id and not it.deleted)
    and not exists (select 1 from public.audio_markers am where am.recording_id = r.id and not am.deleted);
  get diagnostics claimed = row_count;
  return claimed > 0;
end;
$$;

create or replace function public.audio_housekeeping_release(p_recording_id uuid, p_lease_id uuid)
returns boolean language sql volatile set search_path = public as $$
  update public.recordings set cleanup_lease_id = null, cleanup_lease_expires_at = null
  where id = p_recording_id and user_id = auth.uid() and cleanup_lease_id = p_lease_id
  returning true;
$$;

-- Called only after a separately successful storage operation. It records an irreversible GC
-- tombstone and refuses the operation while any reference to this exact object is unsafe.
create or replace function public.audio_housekeeping_mark_removed(
  p_object_id text, p_recording_id uuid, p_lease_id uuid
) returns boolean
language plpgsql volatile set search_path = public as $$
begin
  if auth.uid() is null or p_object_id is null or p_recording_id is null or p_lease_id is null then return false; end if;
  perform public.audio_housekeeping_lock(p_recording_id);
  if not exists (
    select 1 from public.recordings r
     where r.id = p_recording_id and r.user_id = auth.uid() and r.deleted and not r.active
       and r.manifest_complete and r.deleted_at is not null and r.deleted_at <= now() - interval '7 days'
       and r.cleanup_lease_id = p_lease_id and r.cleanup_lease_expires_at > now()
  ) then return false; end if;
  if exists (
    select 1 from public.audio_recording_references ref
     left join public.recordings r on r.id = ref.recording_id
     where ref.object_id = p_object_id and ref.source = 'audio'
       and (ref.user_id <> auth.uid() or r.id is null or r.user_id <> auth.uid()
         or ref.live or ref.shared or r.deleted is distinct from true or r.active is distinct from false
         or exists (select 1 from public.audio_recording_references live where live.recording_id = r.id and (live.live or live.shared))
         or exists (select 1 from public.ink_timestamps it where it.recording_id = r.id and not it.deleted)
         or exists (select 1 from public.audio_markers am where am.recording_id = r.id and not am.deleted))
  ) then return false; end if;
  insert into public.audio_storage_tombstones(object_id, owner_id, recording_id, removed_at)
  values (p_object_id, auth.uid(), p_recording_id, now()) on conflict (object_id) do nothing;
  return true;
end;
$$;

-- Existing policies may allow broad deletes. Audio rows in assets are fail-closed: unknown or
-- unregistered audio objects cannot be removed; non-audio assets retain existing behavior.
drop policy if exists audio_storage_delete_guard on storage.objects;
create policy audio_storage_delete_guard on storage.objects as restrictive for delete to authenticated
using (
  bucket_id <> 'assets'
  or (not exists (select 1 from public.assets a where a.storage_key = name and a.kind = 'audio')
      and not exists (select 1 from public.audio_recording_references ref where ref.object_id = name and ref.source = 'audio'))
  or (
    exists (select 1 from public.audio_recording_references ref where ref.object_id = name and ref.source = 'audio')
    and not exists (select 1 from public.audio_storage_tombstones t where t.object_id = name)
    and exists (
      select 1 from public.audio_recording_references ref_lock
       where ref_lock.object_id = name and ref_lock.source = 'audio'
         and public.audio_housekeeping_lock(ref_lock.recording_id)
    )
    and not exists (
      select 1 from public.audio_recording_references ref
       left join public.recordings r on r.id = ref.recording_id
       where ref.object_id = name and ref.source = 'audio'
         and (ref.user_id <> auth.uid() or r.id is null or r.user_id <> auth.uid()
           or ref.live or ref.shared or r.deleted is distinct from true or r.active is distinct from false
           or r.manifest_complete is distinct from true
           or r.deleted_at is null or r.deleted_at > now() - interval '7 days'
           or r.cleanup_lease_id is null or r.cleanup_lease_expires_at <= now()
           or exists (select 1 from public.audio_recording_references live where live.recording_id = r.id and (live.live or live.shared))
           or exists (select 1 from public.ink_timestamps it where it.recording_id = r.id and not it.deleted)
           or exists (select 1 from public.audio_markers am where am.recording_id = r.id and not am.deleted))
    )
  )
);

revoke all on function public.audio_housekeeping_page(uuid, integer, interval) from public, anon;
revoke all on function public.audio_housekeeping_claim(uuid, uuid, integer) from public, anon;
revoke all on function public.audio_housekeeping_release(uuid, uuid) from public, anon;
revoke all on function public.audio_housekeeping_mark_removed(text, uuid, uuid) from public, anon;
revoke all on function public.audio_register_manifest(uuid, uuid, uuid[], boolean, boolean, timestamptz) from public, anon;
revoke all on function public.audio_housekeeping_lock(uuid) from public, anon;
grant execute on function public.audio_housekeeping_page(uuid, integer, interval) to authenticated;
grant execute on function public.audio_housekeeping_claim(uuid, uuid, integer) to authenticated;
grant execute on function public.audio_housekeeping_release(uuid, uuid) to authenticated;
grant execute on function public.audio_housekeeping_mark_removed(text, uuid, uuid) to authenticated;
grant execute on function public.audio_register_manifest(uuid, uuid, uuid[], boolean, boolean, timestamptz) to authenticated;
-- Trigger functions and the storage policy invoke the lock as the authenticated owner.
grant execute on function public.audio_housekeeping_lock(uuid) to authenticated;

-- Storage API deletion still performs the real blob removal. This trigger only records an
-- atomic tombstone and a metadata flag; it never issues DELETE on storage.objects itself.
create or replace function public.audio_storage_before_remove()
returns trigger language plpgsql volatile set search_path = pg_catalog, public as $$
declare parent_record uuid; owner_record uuid;
begin
  if old.bucket_id <> 'assets' then return old; end if;
  if not exists (select 1 from public.assets a where a.storage_key = old.name and a.kind = 'audio')
     and not exists (select 1 from public.audio_recording_references ref where ref.object_id = old.name and ref.source = 'audio') then
    return old;
  end if;
  if auth.uid() is null then raise exception 'Authenticated owner required for audio cleanup'; end if;
  for parent_record in select distinct ref.recording_id from public.audio_recording_references ref
       where ref.object_id = old.name and ref.source = 'audio' order by ref.recording_id loop
    perform public.audio_housekeeping_lock(parent_record);
  end loop;
  perform pg_advisory_xact_lock(hashtextextended(old.name, 1));
  select ref.recording_id into owner_record from public.audio_recording_references ref
    where ref.object_id = old.name and ref.source = 'audio' and ref.user_id = auth.uid()
    order by ref.recording_id limit 1;
  if owner_record is null or exists (
      select 1 from public.audio_recording_references ref
        left join public.recordings r on r.id = ref.recording_id
      where ref.object_id = old.name and ref.source = 'audio'
        and (ref.user_id <> auth.uid() or r.id is null or r.user_id <> auth.uid()
          or ref.live or ref.shared or not r.deleted or r.active or not r.manifest_complete
          or r.deleted_at is null or r.deleted_at > now() - interval '7 days'
          or r.cleanup_lease_id is null or r.cleanup_lease_expires_at <= now()
          or exists (select 1 from public.ink_timestamps it where it.recording_id = r.id and not it.deleted)
          or exists (select 1 from public.audio_markers am where am.recording_id = r.id and not am.deleted))
  ) then raise exception 'Audio is active, referenced, shared, incomplete, unleased, or inside retention'; end if;
  insert into public.audio_storage_tombstones(object_id, owner_id, recording_id)
    values (old.name, auth.uid(), owner_record) on conflict (object_id) do nothing;
  -- Fresh devices must not try to download a deliberately removed audio object.
  update public.assets set audio_removed_at = clock_timestamp(), updated_at = clock_timestamp()
    where user_id = auth.uid() and kind = 'audio' and storage_key = old.name;
  return old;
end;
$$;
drop trigger if exists audio_storage_before_remove on storage.objects;
create trigger audio_storage_before_remove before delete on storage.objects
  for each row execute function public.audio_storage_before_remove();
revoke all on function public.audio_storage_before_remove() from public, anon;

-- Read-only queue access. Deletions remain exclusively in the authenticated Storage API.
create or replace function public.audio_housekeeping_objects(p_recording_id uuid, p_limit integer default 1000)
returns table(object_id text)
language sql stable security invoker set search_path = pg_catalog, public as $$
  select distinct ref.object_id
  from public.audio_recording_references ref
  join public.recordings r on r.id = ref.recording_id
  where ref.recording_id = p_recording_id and ref.user_id = auth.uid() and r.user_id = auth.uid()
    and ref.source = 'audio' and not ref.live and not ref.shared
    and r.deleted and not r.active and r.manifest_complete
    and r.deleted_at <= now() - interval '7 days'
    and r.cleanup_lease_id is not null and r.cleanup_lease_expires_at > now()
    and not exists (select 1 from public.audio_storage_tombstones t where t.object_id = ref.object_id)
  order by ref.object_id
  limit least(greatest(p_limit, 1), 1000);
$$;
revoke all on function public.audio_housekeeping_objects(uuid, integer) from public, anon;
grant execute on function public.audio_housekeeping_objects(uuid, integer) to authenticated;

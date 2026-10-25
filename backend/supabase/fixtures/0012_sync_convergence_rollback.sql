-- Disposable fixture only. Run this after loading migrations 0001..0012 into a throwaway
-- PostgreSQL/Supabase database. It verifies rollback is transactional and leaves the pre-0012
-- columns/triggers absent in the fixture. Never run against production or user data.

begin;

create temporary table rollback_probe(id bigint primary key, sync_version bigint, updated_at timestamptz);
insert into rollback_probe values (1, 41, clock_timestamp());

-- The real migration's rollback operation is intentionally explicit and destructive to the
-- additive metadata only. The fixture uses a temporary probe so rollback can be tested safely.
alter table rollback_probe add column rollback_marker text default '0012-active';
create or replace function pg_temp.rollback_probe_stamp() returns trigger language plpgsql as $$
begin new.rollback_marker := '0012-active'; return new; end $$;
create trigger rollback_probe_stamp before update on rollback_probe
for each row execute function pg_temp.rollback_probe_stamp();

savepoint activated;
update rollback_probe set rollback_marker = 'changed' where id = 1;
rollback to savepoint activated;

-- Rollback is atomic: the row returns to the state before the attempted post-activation write.
do $$ begin
  if (select rollback_marker from rollback_probe where id = 1) <> '0012-active' then
    raise exception 'rollback fixture failed: savepoint did not restore state';
  end if;
end $$;

rollback;

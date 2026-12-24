-- Row Level Security: every user sees only their own activity and tracker data.
-- The app uses the publishable (anon) key plus the signed-in user's token; it never holds the
-- secret/service_role key, which bypasses RLS and is used only by the job collector.

-- ------------------------------------------------ explicit grants
-- Supabase projects created after 30 May 2026 no longer grant Data API access by default.
grant usage on schema public to authenticated, service_role;
revoke all on all tables in schema public from anon;
grant select, insert, update, delete on
  public.profiles, public.devices, public.app_usage, public.app_events,
  public.daily_activity_reports, public.sync_history, public.saved_jobs,
  public.job_applications, public.jobs
  to authenticated;
grant select on public.job_sources, public.collector_runs to authenticated;
grant all on all tables in schema public to service_role;

-- ------------------------------------------------ enable RLS everywhere
alter table public.profiles               enable row level security;
alter table public.devices                enable row level security;
alter table public.app_usage              enable row level security;
alter table public.app_events             enable row level security;
alter table public.daily_activity_reports enable row level security;
alter table public.sync_history           enable row level security;
alter table public.job_sources            enable row level security;
alter table public.jobs                   enable row level security;
alter table public.collector_runs         enable row level security;
alter table public.saved_jobs             enable row level security;
alter table public.job_applications       enable row level security;

-- ------------------------------------------------ profiles
drop policy if exists profiles_own on public.profiles;
create policy profiles_own on public.profiles for all to authenticated
  using (id = (select auth.uid())) with check (id = (select auth.uid()));

-- ------------------------------------------------ devices
drop policy if exists devices_own on public.devices;
create policy devices_own on public.devices for all to authenticated
  using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));

-- ------------------------------------------------ activity tables: own rows on own devices
create or replace function public.owns_device(p_device uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (select 1 from public.devices d
                 where d.id = p_device and d.user_id = (select auth.uid()));
$$;
revoke all on function public.owns_device(uuid) from public, anon;
grant execute on function public.owns_device(uuid) to authenticated;

drop policy if exists app_usage_own on public.app_usage;
create policy app_usage_own on public.app_usage for all to authenticated
  using (user_id = (select auth.uid()))
  with check (user_id = (select auth.uid()) and public.owns_device(device_id));

drop policy if exists app_events_own on public.app_events;
create policy app_events_own on public.app_events for all to authenticated
  using (user_id = (select auth.uid()))
  with check (user_id = (select auth.uid()) and public.owns_device(device_id));

drop policy if exists reports_own on public.daily_activity_reports;
create policy reports_own on public.daily_activity_reports for all to authenticated
  using (user_id = (select auth.uid()))
  with check (user_id = (select auth.uid()) and public.owns_device(device_id));

drop policy if exists sync_history_own on public.sync_history;
create policy sync_history_own on public.sync_history for all to authenticated
  using (user_id = (select auth.uid()))
  with check (user_id = (select auth.uid()) and (device_id is null or public.owns_device(device_id)));

-- ------------------------------------------------ jobs
-- Shared collected jobs (owner_id null) are readable by any signed-in user and written only by the
-- collector. Manual imports (owner_id set) are private to their owner.
drop policy if exists jobs_read on public.jobs;
create policy jobs_read on public.jobs for select to authenticated
  using (owner_id is null or owner_id = (select auth.uid()));

drop policy if exists jobs_insert_own on public.jobs;
create policy jobs_insert_own on public.jobs for insert to authenticated
  with check (owner_id = (select auth.uid()) and source_id is null);

drop policy if exists jobs_update_own on public.jobs;
create policy jobs_update_own on public.jobs for update to authenticated
  using (owner_id = (select auth.uid())) with check (owner_id = (select auth.uid()));

drop policy if exists jobs_delete_own on public.jobs;
create policy jobs_delete_own on public.jobs for delete to authenticated
  using (owner_id = (select auth.uid()));

-- Shared (collected) jobs are world-readable with the publishable/anon key, so the app lists jobs
-- before anyone signs in. Private manual imports (owner_id set) are never exposed to anon.
grant usage on schema public to anon;
grant select on public.jobs to anon;
drop policy if exists jobs_anon_read on public.jobs;
create policy jobs_anon_read on public.jobs for select to anon
  using (owner_id is null);

drop policy if exists job_sources_read on public.job_sources;
create policy job_sources_read on public.job_sources for select to authenticated using (true);

drop policy if exists collector_runs_read on public.collector_runs;
create policy collector_runs_read on public.collector_runs for select to authenticated using (true);

-- ------------------------------------------------ tracker
drop policy if exists saved_jobs_own on public.saved_jobs;
create policy saved_jobs_own on public.saved_jobs for all to authenticated
  using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));

drop policy if exists job_applications_own on public.job_applications;
create policy job_applications_own on public.job_applications for all to authenticated
  using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));

-- ------------------------------------------------ device install / uninstall status
-- Answers "is WorkPulse still installed, and when?". Android cannot report the app's own uninstall,
-- so it is inferred: a device stops checking in (last_seen_at goes stale) => likely uninstalled.
-- created_at is the first check-in, i.e. roughly when the app was installed and first signed in.
-- security_invoker keeps RLS in force, so each account sees only its own devices here.
create or replace view public.device_status with (security_invoker = on) as
select
  d.id, d.user_id, d.name, d.model, d.app_version,
  d.created_at   as installed_at,
  d.last_seen_at,
  case
    when d.last_seen_at > now() - interval '2 days'  then 'active'
    when d.last_seen_at > now() - interval '14 days' then 'idle'
    else 'likely_uninstalled'
  end as status
from public.devices d;
grant select on public.device_status to authenticated;
grant select on public.device_status to service_role;

-- ------------------------------------------------ deletion functions (called from the app)
-- Delete uploaded activity data for one device, or for all of the caller's devices.
create or replace function public.delete_my_activity_data(p_device_id uuid default null)
returns void language plpgsql security definer set search_path = '' as $$
declare uid uuid := auth.uid();
begin
  if uid is null then raise exception 'not signed in'; end if;
  delete from public.app_usage              where user_id = uid and (p_device_id is null or device_id = p_device_id);
  delete from public.app_events             where user_id = uid and (p_device_id is null or device_id = p_device_id);
  delete from public.daily_activity_reports where user_id = uid and (p_device_id is null or device_id = p_device_id);
  delete from public.sync_history           where user_id = uid and (p_device_id is null or device_id = p_device_id);
end $$;
revoke all on function public.delete_my_activity_data(uuid) from public, anon;
grant execute on function public.delete_my_activity_data(uuid) to authenticated;

-- Delete the caller's account. Every table cascades from auth.users, so this removes all their data.
create or replace function public.delete_my_account()
returns void language plpgsql security definer set search_path = '' as $$
declare uid uuid := auth.uid();
begin
  if uid is null then raise exception 'not signed in'; end if;
  delete from auth.users where id = uid;
end $$;
revoke all on function public.delete_my_account() from public, anon;
grant execute on function public.delete_my_account() to authenticated;

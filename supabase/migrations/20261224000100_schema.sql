-- WorkPulse schema: device activity (private per user) and job discovery/tracking.
-- Apply in the Supabase SQL editor, or with the Supabase CLI: `supabase db push`.

create extension if not exists pgcrypto;

-- ---------------------------------------------------------------- helpers
create or replace function public.touch_updated_at() returns trigger
language plpgsql as $$
begin
  new.updated_at := now();
  return new;
end $$;

-- ---------------------------------------------------------------- users
-- auth.users is managed by Supabase Auth; profiles holds per-user settings.
create table if not exists public.profiles (
  id            uuid primary key references auth.users (id) on delete cascade,
  display_name  text check (char_length(display_name) <= 100),
  report_time   text not null default '23:30' check (report_time ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
  timezone      text check (char_length(timezone) <= 64),
  created_at    timestamptz not null default now(),
  updated_at    timestamptz not null default now()
);

create or replace function public.handle_new_user() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  insert into public.profiles (id) values (new.id) on conflict (id) do nothing;
  return new;
end $$;

drop trigger if exists on_auth_user_created on auth.users;
create trigger on_auth_user_created after insert on auth.users
  for each row execute function public.handle_new_user();

-- ---------------------------------------------------------------- devices
create table if not exists public.devices (
  id            uuid primary key,                -- generated on the device, stable per install
  user_id       uuid not null references auth.users (id) on delete cascade,
  name          text check (char_length(name) <= 100),
  model         text check (char_length(model) <= 100),
  os_version    text check (char_length(os_version) <= 40),
  app_version   text check (char_length(app_version) <= 40),
  created_at    timestamptz not null default now(),
  last_seen_at  timestamptz not null default now()
);
create index if not exists devices_user_idx on public.devices (user_id);

-- ---------------------------------------------------------------- activity
create table if not exists public.app_usage (
  id              uuid primary key,              -- deterministic on device: (device, date, package)
  user_id         uuid not null references auth.users (id) on delete cascade,
  device_id       uuid not null references public.devices (id) on delete cascade,
  usage_date      date not null,
  package_name    text not null check (char_length(package_name) between 1 and 255),
  app_name        text check (char_length(app_name) <= 200),
  first_used_at   timestamptz,
  last_used_at    timestamptz,
  foreground_ms   bigint not null default 0 check (foreground_ms between 0 and 86400000),
  sessions        integer not null default 0 check (sessions between 0 and 100000),
  timezone        text check (char_length(timezone) <= 64),
  updated_at      timestamptz not null default now(),
  unique (device_id, usage_date, package_name),
  check (last_used_at is null or first_used_at is null or last_used_at >= first_used_at)
);
create index if not exists app_usage_user_date_idx on public.app_usage (user_id, usage_date desc);

create table if not exists public.app_events (
  id            uuid primary key,                -- generated on device; makes re-uploads idempotent
  user_id       uuid not null references auth.users (id) on delete cascade,
  device_id     uuid not null references public.devices (id) on delete cascade,
  event_type    text not null check (event_type in ('installed', 'updated', 'uninstalled')),
  package_name  text not null check (char_length(package_name) between 1 and 255),
  app_name      text check (char_length(app_name) <= 200),
  version_name  text check (char_length(version_name) <= 100),
  occurred_at   timestamptz not null,
  detected_by   text not null check (detected_by in ('broadcast', 'reconciliation')),
  approximate   boolean not null default false,  -- true when the exact time was not reported by Android
  created_at    timestamptz not null default now()
);
create index if not exists app_events_user_time_idx on public.app_events (user_id, occurred_at desc);

create table if not exists public.daily_activity_reports (
  id                  uuid primary key,          -- deterministic on device: (device, date)
  user_id             uuid not null references auth.users (id) on delete cascade,
  device_id           uuid not null references public.devices (id) on delete cascade,
  report_date         date not null,
  timezone            text check (char_length(timezone) <= 64),
  total_foreground_ms bigint not null default 0 check (total_foreground_ms >= 0),
  app_count           integer not null default 0 check (app_count >= 0),
  sessions            integer not null default 0 check (sessions >= 0),
  installs            integer not null default 0 check (installs >= 0),
  updates             integer not null default 0 check (updates >= 0),
  uninstalls          integer not null default 0 check (uninstalls >= 0),
  top_apps            jsonb not null default '[]'::jsonb check (jsonb_typeof(top_apps) = 'array'),
  generated_at        timestamptz not null default now(),
  unique (device_id, report_date)
);
create index if not exists reports_user_date_idx on public.daily_activity_reports (user_id, report_date desc);

create table if not exists public.sync_history (
  id              uuid primary key default gen_random_uuid(),
  user_id         uuid not null references auth.users (id) on delete cascade,
  device_id       uuid references public.devices (id) on delete cascade,
  started_at      timestamptz not null,
  finished_at     timestamptz,
  status          text not null check (status in ('ok', 'partial', 'failed')),
  items_uploaded  integer not null default 0 check (items_uploaded >= 0),
  error           text check (char_length(error) <= 2000)
);
create index if not exists sync_history_user_idx on public.sync_history (user_id, started_at desc);

-- ---------------------------------------------------------------- jobs
create table if not exists public.job_sources (
  id                 uuid primary key default gen_random_uuid(),
  slug               text not null unique check (slug ~ '^[a-z0-9][a-z0-9-]{0,59}$'),
  name               text not null check (char_length(name) <= 200),
  kind               text not null check (kind in ('greenhouse', 'lever', 'smartrecruiters', 'ashby',
                                                   'rss', 'jsonld', 'html', 'feed', 'manual')),
  config             jsonb not null default '{}'::jsonb,
  enabled            boolean not null default true,
  expire_on_absence  boolean not null default false,
  last_run_at        timestamptz,
  last_status        text,
  last_count         integer,
  created_at         timestamptz not null default now()
);

create table if not exists public.jobs (
  id                       uuid primary key default gen_random_uuid(),
  dedupe_key               text not null unique check (char_length(dedupe_key) between 8 and 120),
  owner_id                 uuid references auth.users (id) on delete cascade,  -- null = shared; set = private manual import
  source_id                uuid references public.job_sources (id) on delete set null,
  title                    text not null check (char_length(title) between 1 and 300),
  company                  text not null check (char_length(company) between 1 and 200),
  location                 text check (char_length(location) <= 200),
  city                     text check (char_length(city) <= 100),
  country                  text check (country ~ '^[A-Z]{2}$'),
  employment_type          text check (employment_type in ('full_time', 'part_time', 'contract',
                                                            'internship', 'temporary', 'other')),
  experience_level         text check (experience_level in ('internship', 'entry', 'junior', 'mid',
                                                             'senior', 'unknown')),
  experience_text          text check (char_length(experience_text) <= 300),
  industry                 text check (char_length(industry) <= 100),
  summary                  text check (char_length(summary) <= 1200),
  posted_at                date,
  deadline                 date,
  apply_url                text not null check (apply_url ~ '^https?://' and char_length(apply_url) <= 2000),
  source                   text not null check (char_length(source) <= 80),
  source_url               text check (source_url is null or source_url ~ '^https?://'),
  verification             text not null default 'unverified' check (verification in ('verified', 'unverified')),
  verification_note        text check (char_length(verification_note) <= 300),
  nationality_restriction  text check (char_length(nationality_restriction) <= 300),
  extra                    jsonb not null default '{}'::jsonb,
  status                   text not null default 'active' check (status in ('active', 'expired', 'unavailable')),
  first_seen_at            timestamptz not null default now(),
  last_seen_at             timestamptz not null default now(),
  updated_at               timestamptz not null default now()
);
create index if not exists jobs_updated_idx on public.jobs (updated_at);
create index if not exists jobs_status_posted_idx on public.jobs (status, posted_at desc nulls last);
create index if not exists jobs_owner_idx on public.jobs (owner_id) where owner_id is not null;
create index if not exists jobs_source_idx on public.jobs (source_id, status, last_seen_at);

drop trigger if exists jobs_touch on public.jobs;
create trigger jobs_touch before update on public.jobs
  for each row execute function public.touch_updated_at();

create table if not exists public.collector_runs (
  id           uuid primary key default gen_random_uuid(),
  source_id    uuid references public.job_sources (id) on delete cascade,
  started_at   timestamptz not null,
  finished_at  timestamptz,
  status       text not null check (status in ('ok', 'partial', 'failed', 'skipped')),
  found        integer not null default 0,
  stored       integer not null default 0,
  error        text check (char_length(error) <= 2000)
);
create index if not exists collector_runs_started_idx on public.collector_runs (started_at desc);

create table if not exists public.saved_jobs (
  user_id   uuid not null references auth.users (id) on delete cascade,
  job_id    uuid not null references public.jobs (id) on delete cascade,
  saved_at  timestamptz not null default now(),
  primary key (user_id, job_id)
);

create table if not exists public.job_applications (
  id          uuid primary key,                  -- generated on device
  user_id     uuid not null references auth.users (id) on delete cascade,
  job_id      uuid not null references public.jobs (id) on delete cascade,
  status      text not null check (status in ('interested', 'saved', 'applied', 'interview',
                                               'assessment', 'rejected', 'offer', 'closed')),
  notes       text check (char_length(notes) <= 5000),
  applied_on  date,
  updated_at  timestamptz not null default now(),
  unique (user_id, job_id)
);
create index if not exists job_applications_user_idx on public.job_applications (user_id, updated_at desc);

drop trigger if exists profiles_touch on public.profiles;
create trigger profiles_touch before update on public.profiles
  for each row execute function public.touch_updated_at();
drop trigger if exists app_usage_touch on public.app_usage;
create trigger app_usage_touch before update on public.app_usage
  for each row execute function public.touch_updated_at();
drop trigger if exists job_applications_touch on public.job_applications;
create trigger job_applications_touch before update on public.job_applications
  for each row execute function public.touch_updated_at();

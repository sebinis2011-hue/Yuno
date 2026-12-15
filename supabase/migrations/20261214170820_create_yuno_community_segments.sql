create table public.yuno_community_segments (
  id uuid primary key default gen_random_uuid(),
  video_id text not null check (video_id ~ '^[A-Za-z0-9_-]{11}$'),
  category text not null check (category in ('sponsor','selfpromo','interaction','intro','outro','preview','music_offtopic','filler')),
  start_ms bigint not null check (start_ms >= 0),
  end_ms bigint not null check (end_ms > start_ms and end_ms - start_ms <= 900000),
  status text not null default 'pending' check (status in ('pending','approved','rejected','hidden')),
  submitter_hash text not null check (length(submitter_hash) = 64),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create index yuno_segments_video_status_start_idx
  on public.yuno_community_segments (video_id, status, start_ms);

create unique index yuno_segments_active_exact_unique
  on public.yuno_community_segments (video_id, category, start_ms, end_ms)
  where status in ('pending','approved');

create table public.yuno_segment_confirmations (
  segment_id uuid not null references public.yuno_community_segments(id) on delete cascade,
  contributor_hash text not null check (length(contributor_hash) = 64),
  created_at timestamptz not null default now(),
  primary key (segment_id, contributor_hash)
);

create table public.yuno_segment_votes (
  segment_id uuid not null references public.yuno_community_segments(id) on delete cascade,
  voter_hash text not null check (length(voter_hash) = 64),
  vote smallint not null check (vote in (-1, 1)),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  primary key (segment_id, voter_hash)
);

create table public.yuno_segment_reports (
  id uuid primary key default gen_random_uuid(),
  segment_id uuid not null references public.yuno_community_segments(id) on delete cascade,
  reporter_hash text not null check (length(reporter_hash) = 64),
  reason text not null check (reason in ('incorrect_timing','wrong_category','not_sponsor','abuse','other')),
  details text not null default '' check (length(details) <= 500),
  created_at timestamptz not null default now(),
  unique (segment_id, reporter_hash)
);

create table public.yuno_rate_limits (
  bucket_key text not null check (length(bucket_key) = 64),
  action text not null,
  window_started_at timestamptz not null,
  request_count integer not null check (request_count >= 1),
  primary key (bucket_key, action)
);

create or replace function public.yuno_consume_rate_limit(
  p_bucket_key text,
  p_action text,
  p_limit integer,
  p_window_seconds integer
) returns boolean
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_count integer;
  v_now timestamptz := pg_catalog.now();
begin
  if p_bucket_key is null or length(p_bucket_key) <> 64
     or p_action is null or length(p_action) > 32
     or p_limit < 1 or p_window_seconds < 1 then
    return false;
  end if;

  insert into public.yuno_rate_limits as limits
    (bucket_key, action, window_started_at, request_count)
  values (p_bucket_key, p_action, v_now, 1)
  on conflict (bucket_key, action) do update
    set window_started_at = case
          when limits.window_started_at + pg_catalog.make_interval(secs => p_window_seconds) <= v_now
          then v_now else limits.window_started_at end,
        request_count = case
          when limits.window_started_at + pg_catalog.make_interval(secs => p_window_seconds) <= v_now
          then 1 else limits.request_count + 1 end
  returning request_count into v_count;

  return v_count <= p_limit;
end;
$$;

alter table public.yuno_community_segments enable row level security;
alter table public.yuno_segment_confirmations enable row level security;
alter table public.yuno_segment_votes enable row level security;
alter table public.yuno_segment_reports enable row level security;
alter table public.yuno_rate_limits enable row level security;

revoke all on table public.yuno_community_segments,
  public.yuno_segment_confirmations,
  public.yuno_segment_votes,
  public.yuno_segment_reports,
  public.yuno_rate_limits
from public, anon, authenticated;

grant all on table public.yuno_community_segments,
  public.yuno_segment_confirmations,
  public.yuno_segment_votes,
  public.yuno_segment_reports,
  public.yuno_rate_limits
to service_role;

revoke all on function public.yuno_consume_rate_limit(text, text, integer, integer)
from public, anon, authenticated;

grant execute on function public.yuno_consume_rate_limit(text, text, integer, integer)
to service_role;

-- Prevent one network from manufacturing the independent confirmations
-- or reports required to promote/hide a community segment.
--
-- Backfill existing rows from their already-unique per-segment contributor identity
-- before enforcing NOT NULL. This keeps the migration safe if a staging database has
-- accepted records between the initial schema migration and this hardening migration.
alter table public.yuno_segment_confirmations
  add column contributor_ip_hash text;

update public.yuno_segment_confirmations
set contributor_ip_hash = contributor_hash
where contributor_ip_hash is null;

alter table public.yuno_segment_confirmations
  alter column contributor_ip_hash set not null;

alter table public.yuno_segment_confirmations
  add constraint yuno_segment_confirmations_ip_hash_length
  check (length(contributor_ip_hash) = 64);

create unique index yuno_segment_confirmations_distinct_ip
  on public.yuno_segment_confirmations (segment_id, contributor_ip_hash);

alter table public.yuno_segment_reports
  add column reporter_ip_hash text;

update public.yuno_segment_reports
set reporter_ip_hash = reporter_hash
where reporter_ip_hash is null;

alter table public.yuno_segment_reports
  alter column reporter_ip_hash set not null;

alter table public.yuno_segment_reports
  add constraint yuno_segment_reports_ip_hash_length
  check (length(reporter_ip_hash) = 64);

create unique index yuno_segment_reports_distinct_ip
  on public.yuno_segment_reports (segment_id, reporter_ip_hash);

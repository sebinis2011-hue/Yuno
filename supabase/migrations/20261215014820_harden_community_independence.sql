-- Prevent one network from manufacturing the independent confirmations
-- or reports required to promote/hide a community segment.
alter table public.yuno_segment_confirmations
  add column contributor_ip_hash text not null
  check (length(contributor_ip_hash) = 64);

create unique index yuno_segment_confirmations_distinct_ip
  on public.yuno_segment_confirmations (segment_id, contributor_ip_hash);

alter table public.yuno_segment_reports
  add column reporter_ip_hash text not null
  check (length(reporter_ip_hash) = 64);

create unique index yuno_segment_reports_distinct_ip
  on public.yuno_segment_reports (segment_id, reporter_ip_hash);

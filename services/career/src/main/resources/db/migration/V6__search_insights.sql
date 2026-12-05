-- Lot F: offers closed at their source, and the AI's reading of an offer, computed once and kept.

-- An offer seen closed (404, 410, « expirée ») at a check of the deep search; checked_at: the last check.
alter table career.jobs add column closed_at timestamptz;
alter table career.jobs add column checked_at timestamptz;
create index jobs_to_check_idx on career.jobs (coalesce(checked_at, found_at)) where closed_at is null;

-- A short summary of the offer, the same for every member: the offer only, nothing about anyone.
create table career.job_summaries
(
    job_id     uuid primary key references career.jobs (id) on delete cascade,
    summary    text        not null check (length(summary) between 1 and 1200),
    created_at timestamptz not null default now()
);

-- « Pourquoi elle vous va », for one member and one version of their profile and CV (a hash).
create table career.job_fits
(
    user_id    uuid        not null,
    job_id     uuid        not null references career.jobs (id) on delete cascade,
    version    text        not null check (length(version) <= 64),
    why        text        not null check (length(why) between 1 and 1200),
    created_at timestamptz not null default now(),
    primary key (user_id, job_id)
);
create index job_fits_job_idx on career.job_fits (job_id);

alter table career.job_summaries enable row level security;
alter table career.job_fits enable row level security;

create policy job_summaries_read on career.job_summaries for select to ${app_role} using (true);
create policy job_summaries_write on career.job_summaries for all to ${app_role}
    using (platform.role() = 'system') with check (platform.role() = 'system');
create policy job_fits_own on career.job_fits for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');

grant select, insert, update, delete on career.job_summaries, career.job_fits to ${app_role};

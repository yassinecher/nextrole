-- Phase 5: the candidate's applications (S07, S31, S06, S51, S33, S32) and the shared deep search (S02, S19).

create table career.applications
(
    id              uuid primary key     default gen_random_uuid(),
    user_id         uuid        not null,
    title           text        not null check (length(title) between 1 and 200),
    company         text        not null default '' check (length(company) <= 160),
    city            text        not null default '' check (length(city) <= 120),
    url             text check (length(url) <= 600),
    source          text        not null default 'pasted' check (source in ('pasted', 'search')),
    job_id          uuid,
    found_on        text check (length(found_on) <= 60),
    text            text        not null default '' check (length(text) <= 20000),
    language        text        not null default 'fr' check (language in ('fr', 'en')),
    requirements    jsonb       not null default '[]'::jsonb check (pg_column_size(requirements) < 20000),
    contact_email   text check (length(contact_email) <= 200),
    stage           text        not null default 'to_send'
        check (stage in ('to_send', 'sent', 'interview', 'offer', 'rejected', 'dropped')),
    sent_at         date,
    next_kind       text check (next_kind in ('follow_email', 'follow_phone', 'interview', 'other')),
    next_at         timestamptz,
    next_note       text check (length(next_note) <= 200),
    notes           text        not null default '' check (length(notes) <= 4000),
    text_changed_at timestamptz,
    cv              jsonb check (pg_column_size(cv) < 300000),
    cv_plan         jsonb check (pg_column_size(cv_plan) < 50000),
    cv_lang         text check (cv_lang in ('fr', 'en')),
    cv_from_version int,
    cv_made_at      timestamptz,
    letter          text check (length(letter) <= 6000),
    letter_lang     text check (letter_lang in ('fr', 'en')),
    letter_edited   boolean     not null default false,
    letter_problems jsonb       not null default '[]'::jsonb,
    letter_made_at  timestamptz,
    follow_up       jsonb check (pg_column_size(follow_up) < 20000),
    prep            jsonb check (pg_column_size(prep) < 100000),
    prep_made_at    timestamptz,
    created_at      timestamptz not null default now(),
    updated_at      timestamptz not null default now()
);
create index applications_user_idx on career.applications (user_id, updated_at desc);
create unique index applications_job_key on career.applications (user_id, job_id) where job_id is not null;

create table career.application_events
(
    id             uuid primary key     default gen_random_uuid(),
    application_id uuid        not null references career.applications (id) on delete cascade,
    user_id        uuid        not null,
    kind           text        not null check (kind in ('added', 'cv', 'letter', 'stage', 'follow_up', 'prep', 'next')),
    text           text        not null check (length(text) between 1 and 300),
    at             timestamptz not null default now()
);
create index application_events_idx on career.application_events (application_id, at);
create index application_events_user_idx on career.application_events (user_id);

-- The deep search: public offers, shared by every member; no personal data.
create table career.search_runs
(
    id          uuid primary key     default gen_random_uuid(),
    started_at  timestamptz not null default now(),
    finished_at timestamptz,
    by_admin    boolean     not null default false,
    status      text        not null default 'queued' check (status in ('queued', 'running', 'done', 'failed')),
    read        int         not null default 0,
    added       int         not null default 0,
    pages       int         not null default 0,
    log         jsonb       not null default '[]'::jsonb check (pg_column_size(log) < 100000),
    sources     jsonb       not null default '{}'::jsonb
);
create index search_runs_idx on career.search_runs (started_at desc);
create unique index search_runs_one_running on career.search_runs ((true)) where status in ('queued', 'running');

create table career.jobs
(
    id              uuid primary key     default gen_random_uuid(),
    key             text        not null unique check (length(key) <= 200),
    source          text        not null check (length(source) <= 60),
    zone            text        not null check (zone in ('tunisia', 'world')),
    title           text        not null check (length(title) between 1 and 300),
    company         text        not null default '' check (length(company) <= 200),
    location        text        not null default '' check (length(location) <= 200),
    url             text        not null check (length(url) <= 800),
    description     text        not null default '' check (length(description) <= 20000),
    employment_type text        not null default '' check (length(employment_type) <= 120),
    remote          boolean     not null default false,
    apply_email     text check (length(apply_email) <= 200),
    posted_at       date,
    valid_through   date,
    run_id          uuid references career.search_runs (id) on delete set null,
    found_at        timestamptz not null default now()
);
create index jobs_found_idx on career.jobs (found_at desc);

alter table career.applications enable row level security;
alter table career.application_events enable row level security;
alter table career.search_runs enable row level security;
alter table career.jobs enable row level security;

create policy applications_own on career.applications for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');
create policy application_events_own on career.application_events for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');
-- Offers: every signed-in member reads them; only the search (system) writes.
create policy jobs_read on career.jobs for select to ${app_role} using (true);
create policy jobs_write on career.jobs for all to ${app_role}
    using (platform.role() = 'system') with check (platform.role() = 'system');
-- Runs: the admins read them; only the search (system) writes.
create policy search_runs_read on career.search_runs for select to ${app_role}
    using (platform.role() in ('admin', 'system'));
create policy search_runs_write on career.search_runs for all to ${app_role}
    using (platform.role() = 'system') with check (platform.role() = 'system');

grant select, insert, update, delete on career.applications, career.application_events, career.search_runs,
    career.jobs to ${app_role};

-- 1. « Mes métiers »: the jobs a person can aim at, worked out from their own profile (career/path). The AI proposes titles,
--    needs and words; the readiness is computed by the code from what the profile shows. Nothing here is shown to anyone else.
create table career.path_boards
(
    user_id     uuid primary key,
    analysed_at timestamptz not null default now(),
    -- The profile the analysis read: when it has changed since, the page proposes to do it again.
    profile_key text        not null check (length(profile_key) between 1 and 80)
);

create table career.paths
(
    id         uuid primary key     default gen_random_uuid(),
    user_id    uuid        not null,
    key        text        not null check (length(key) between 2 and 80),
    title      text        not null check (length(title) between 2 and 80),
    source     text        not null default 'ai' check (source in ('ai', 'person')),
    status     text        not null default 'proposed' check (status in ('proposed', 'chosen', 'hidden')),
    analysis   jsonb       not null check (pg_column_size(analysis) < 40000),
    interview  jsonb check (pg_column_size(interview) < 80000),
    position   int         not null default 0 check (position between 0 and 100),
    planned_at timestamptz,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    constraint paths_key unique (user_id, key)
);

-- The roadmap of one path: a skill to learn, a certification of the catalogue, a project, then the CV, the interview, the offers.
create table career.path_steps
(
    id             uuid primary key     default gen_random_uuid(),
    user_id        uuid        not null,
    path_id        uuid        not null references career.paths (id) on delete cascade,
    stage          int         not null check (stage between 1 and 10),
    position       int         not null default 0 check (position between 0 and 100),
    kind           text        not null check (kind in ('learn', 'certification', 'project', 'cv', 'interview', 'apply')),
    ref            text check (length(ref) <= 80),
    title          text        not null check (length(title) between 1 and 160),
    essential      boolean     not null default true,
    detail         jsonb       not null default '{}'::jsonb check (pg_column_size(detail) < 20000),
    status         text        not null default 'todo' check (status in ('todo', 'doing', 'done')),
    profile_status text check (profile_status in ('offered', 'added', 'declined')),
    done_at        timestamptz,
    created_at     timestamptz not null default now(),
    updated_at     timestamptz not null default now()
);
create index path_steps_path_idx on career.path_steps (path_id, stage, position);
create index path_steps_user_idx on career.path_steps (user_id);

-- The readiness as it moves, one line a day at most.
create table career.path_scores
(
    path_id   uuid not null references career.paths (id) on delete cascade,
    user_id   uuid not null,
    day       date not null,
    score     int  not null check (score between 0 and 100),
    readiness text not null check (readiness in ('ready', 'minor', 'prepare', 'long_term')),
    primary key (path_id, day)
);
create index path_scores_user_idx on career.path_scores (user_id);

-- The questions about what the profile does not say are one list for « CV par objectif » and « Mes métiers »: a question
-- already answered is never asked again. improved: the answer as the AI tidied it, before the person accepts it.
alter table career.cv_target_questions
    add column path_id  uuid references career.paths (id) on delete set null,
    add column improved text check (length(improved) <= 2000);
create index cv_target_questions_path_idx on career.cv_target_questions (path_id) where path_id is not null;

-- 2. Where a company takes applications: its official site and the addresses it publishes there, the same for every member.
--    Only what a page or an offer really says, with the page it was read on. No person's private address.
create table career.company_sites
(
    key         text primary key check (length(key) between 2 and 160),
    name        text        not null check (length(name) between 1 and 200),
    site        text check (length(site) <= 300),
    site_source text check (site_source in ('offer', 'keejob', 'linkedin', 'wikidata', 'name')),
    -- The opening hours the site itself states as data: {"days": [1,2,3,4,5], "from": "08:30", "to": "17:30"}
    hours       jsonb check (pg_column_size(hours) < 1000),
    status      text        not null check (status in ('found', 'no_address', 'no_site', 'unreachable')),
    checked_at  timestamptz not null default now()
);
create table career.company_contacts
(
    id          uuid primary key     default gen_random_uuid(),
    company_key text        not null references career.company_sites (key) on delete cascade,
    email       text        not null check (length(email) between 5 and 254),
    kind        text        not null check (kind in ('recruitment', 'general')),
    source_kind text        not null check (source_kind in ('offer', 'site')),
    source_url  text        not null check (length(source_url) <= 800),
    -- published: read on the official site or in an offer; to_check: the site was found by the company's name only;
    -- refused: a mail to it came back or was refused.
    status      text        not null default 'published' check (status in ('published', 'to_check', 'refused')),
    found_at    timestamptz not null default now(),
    checked_at  timestamptz not null default now(),
    constraint company_contacts_email unique (company_key, email)
);
create index company_contacts_email_idx on career.company_contacts (email);

-- Where the offer's site says more about the company, and the official site when the source gives it.
alter table career.jobs
    add column company_page text check (length(company_page) <= 400),
    add column company_site text check (length(company_site) <= 300);

-- 3. « Candidatures automatiques »: finer choices, then a plan of sendings in working hours instead of one fixed hour.
--    The hour only says when the day's search may start: early, so that the applications are ready when the person gets up.
alter table career.auto_apply alter column hour set default 7;
update career.auto_apply set hour = 7;
alter table career.auto_apply
    add column excluded    jsonb   not null default '[]'::jsonb
        check (jsonb_typeof(excluded) = 'array' and pg_column_size(excluded) < 4000),
    add column modes       jsonb   not null default '[]'::jsonb
        check (jsonb_typeof(modes) = 'array' and pg_column_size(modes) < 1000),
    add column hours       text    not null default 'any' check (hours in ('any', 'full', 'part')),
    add column from_hour   int     not null default 9 check (from_hour between 7 and 18),
    add column to_hour     int     not null default 17 check (to_hour between 8 and 20),
    add column days        jsonb   not null default '[1, 2, 3, 4, 5]'::jsonb
        check (jsonb_typeof(days) = 'array' and jsonb_array_length(days) between 1 and 7),
    add column timezone    text    not null default 'Africa/Tunis' check (length(timezone) between 3 and 60),
    add column per_company int     not null default 3 check (per_company between 1 and 3),
    add column cv_mode     text    not null default 'tailored' check (cv_mode in ('tailored', 'file')),
    add column report      boolean not null default true,
    add constraint auto_apply_window check (to_hour > from_hour);
-- Whoever already lets the mails leave unread keeps the CV file they chose.
update career.auto_apply set cv_mode = 'file' where mode = 'auto' and cv_pdf is not null;

create table career.auto_apply_runs
(
    id         uuid primary key     default gen_random_uuid(),
    user_id    uuid        not null,
    by_person  boolean     not null default false,
    started_at timestamptz not null default now(),
    ended_at   timestamptz,
    result     jsonb check (pg_column_size(result) < 8000)
);
create index auto_apply_runs_user_idx on career.auto_apply_runs (user_id, started_at desc);

-- Every offer a run looked at for this person, and why it was kept or left aside.
create table career.auto_apply_seen
(
    user_id  uuid        not null,
    job_id   uuid        not null references career.jobs (id) on delete cascade,
    run_id   uuid references career.auto_apply_runs (id) on delete set null,
    decision text        not null check (decision in ('kept', 'left')),
    reason   text        not null check (length(reason) between 2 and 40),
    detail   text check (length(detail) <= 300),
    score    int check (score between 0 and 100),
    at       timestamptz not null default now(),
    primary key (user_id, job_id)
);
create index auto_apply_seen_user_idx on career.auto_apply_seen (user_id, at desc);
create index auto_apply_seen_job_idx on career.auto_apply_seen (job_id);
create index auto_apply_seen_run_idx on career.auto_apply_seen (run_id) where run_id is not null;

alter table career.auto_apply_items
    drop constraint auto_apply_items_status_check,
    add constraint auto_apply_items_status_check
        check (status in ('review', 'planned', 'sending', 'sent', 'skipped', 'failed')),
    add column run_id      uuid references career.auto_apply_runs (id) on delete set null,
    add column company_key text not null default '' check (length(company_key) <= 160),
    add column letter      text check (length(letter) <= 8000),
    add column score       int check (score between 0 and 100),
    -- Why this offer: {"why": "...", "matched": [...], "missing": [...]}
    add column fit         jsonb check (pg_column_size(fit) < 8000),
    -- Where the address comes from: {"source": "offer|site|person", "url": "...", "status": "published|to_check", "others": [...]}
    add column contact     jsonb check (pg_column_size(contact) < 8000),
    -- What really left: the CV as it was that day, its language, the letter. Kept with the application's history.
    add column sent_files  jsonb check (pg_column_size(sent_files) < 100000),
    add column approved_at timestamptz,
    add column send_at     timestamptz,
    add column reported_at timestamptz,
    -- The addresses a mail of this application came back from: the person is never proposed them again.
    add column bounced     text[] not null default '{}' check (cardinality(bounced) <= 10),
    add constraint auto_apply_items_planned check (status <> 'planned' or (send_at is not null and channel = 'mail'));
-- What left before the reports existed is not reported.
update career.auto_apply_items set reported_at = now() where status in ('sent', 'failed');
create index auto_apply_items_due_idx on career.auto_apply_items (send_at) where status = 'planned';
create index auto_apply_items_company_idx on career.auto_apply_items (user_id, company_key);
create index auto_apply_items_run_idx on career.auto_apply_items (run_id) where run_id is not null;

alter table career.path_boards enable row level security;
alter table career.paths enable row level security;
alter table career.path_steps enable row level security;
alter table career.path_scores enable row level security;
alter table career.company_sites enable row level security;
alter table career.company_contacts enable row level security;
alter table career.auto_apply_runs enable row level security;
alter table career.auto_apply_seen enable row level security;

create policy path_boards_own on career.path_boards for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');
create policy paths_own on career.paths for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');
create policy path_steps_own on career.path_steps for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');
create policy path_scores_own on career.path_scores for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');
create policy auto_apply_runs_own on career.auto_apply_runs for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');
create policy auto_apply_seen_own on career.auto_apply_seen for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');
-- The companies: every signed-in member reads them; only the service (system) writes.
create policy company_sites_read on career.company_sites for select to ${app_role} using (true);
create policy company_sites_write on career.company_sites for all to ${app_role}
    using (platform.role() = 'system') with check (platform.role() = 'system');
create policy company_contacts_read on career.company_contacts for select to ${app_role} using (true);
create policy company_contacts_write on career.company_contacts for all to ${app_role}
    using (platform.role() = 'system') with check (platform.role() = 'system');

grant select, insert, update, delete on career.path_boards, career.paths, career.path_steps, career.path_scores,
    career.company_sites, career.company_contacts, career.auto_apply_runs, career.auto_apply_seen to ${app_role};

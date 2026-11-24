-- career: the profile, the onboarding interview and the CV (phase 4). Offers and applications come next.
-- Runs as the database owner. ${app_role} is the application role (NOBYPASSRLS).
-- Each row belongs to one candidate: only they (and the system, for their own jobs) see it.

create schema career;
grant usage on schema career to ${app_role};

-- The profile as one document (target, preferences, entries, skills with an example, languages,
-- links, quotes). Contact details are not in it: they live in the CV header only.
create table career.profiles
(
    user_id            uuid primary key,
    doc                jsonb       not null default '{}'::jsonb check (pg_column_size(doc) < 200000),
    onboarding_done_at timestamptz,
    created_at         timestamptz not null default now(),
    updated_at         timestamptz not null default now()
);

-- The CV in French and English (one tree, every text { fr, en }), and each saved version.
create table career.cvs
(
    user_id    uuid primary key,
    tree       jsonb       not null check (pg_column_size(tree) < 300000),
    version    int         not null default 1 check (version >= 1),
    updated_at timestamptz not null default now()
);

create table career.cv_versions
(
    id         uuid primary key     default gen_random_uuid(),
    user_id    uuid        not null,
    n          int         not null check (n >= 1),
    tree       jsonb       not null check (pg_column_size(tree) < 300000),
    note       text check (length(note) <= 120),
    created_at timestamptz not null default now(),
    unique (user_id, n)
);

-- The onboarding interview: one at a time per candidate; each turn is a question, the answer and
-- what the AI proposes to add (nothing enters the profile before the candidate accepts it).
create table career.interviews
(
    id          uuid primary key     default gen_random_uuid(),
    user_id     uuid        not null,
    language    text        not null check (language in ('fr', 'en')),
    status      text        not null default 'active' check (status in ('active', 'done')),
    created_at  timestamptz not null default now(),
    updated_at  timestamptz not null default now(),
    finished_at timestamptz
);
create unique index interviews_active_key on career.interviews (user_id) where status = 'active';
create index interviews_user_idx on career.interviews (user_id, created_at desc);

create table career.interview_turns
(
    id              uuid primary key     default gen_random_uuid(),
    interview_id    uuid        not null references career.interviews (id) on delete cascade,
    user_id         uuid        not null,
    n               int         not null check (n between 1 and 40),
    theme           int         not null check (theme between 0 and 5),
    question        text        not null check (length(question) between 1 and 600),
    answer          text check (length(answer) <= 4000),
    skipped         boolean     not null default false,
    proposal        jsonb,
    proposal_status text check (proposal_status in ('pending', 'added', 'rejected')),
    created_at      timestamptz not null default now(),
    answered_at     timestamptz,
    unique (interview_id, n)
);
create index interview_turns_user_idx on career.interview_turns (user_id);

alter table career.profiles enable row level security;
alter table career.cvs enable row level security;
alter table career.cv_versions enable row level security;
alter table career.interviews enable row level security;
alter table career.interview_turns enable row level security;

create policy profiles_own on career.profiles for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');
create policy cvs_own on career.cvs for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');
create policy cv_versions_own on career.cv_versions for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');
create policy interviews_own on career.interviews for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');
create policy interview_turns_own on career.interview_turns for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');

grant select, insert, update, delete on career.profiles, career.cvs, career.cv_versions, career.interviews,
    career.interview_turns to ${app_role};

-- Lot CV-5 « CV par objectif »: how a CV of « Mes CV » was aimed (its source, the role and sector, the job
-- description read) with what the code kept of the AI's plan, and the questions the AI asked about what the
-- facts do not say: one per subject and per candidate, open, skipped, answered, added to the profile or not.
-- An answer enters the profile only once the candidate accepts it.
-- Account closing: cv_targets go with the CVs (cascade); questions are deleted by ProfileRepository.deleteEverythingOf.

create table career.cv_targets
(
    cv_id          uuid primary key,
    user_id        uuid        not null,
    source         text        not null check (source in ('profile', 'cv')),
    source_cv_id   uuid,
    goal           text check (length(goal) <= 300),
    role           text        not null check (length(role) between 1 and 120),
    sector         text        not null check (length(sector) between 1 and 20),
    job_id         uuid references career.jobs (id) on delete set null,
    application_id uuid references career.applications (id) on delete set null,
    offer_title    text check (length(offer_title) <= 200),
    offer_company  text check (length(offer_company) <= 160),
    offer_text     text check (length(offer_text) <= 20000),
    lang           text        not null check (lang in ('fr', 'en')),
    view           jsonb       not null default '{}'::jsonb check (pg_column_size(view) < 100000),
    created_at     timestamptz not null default now(),
    updated_at     timestamptz not null default now(),
    constraint cv_targets_cv_fkey foreign key (cv_id, user_id) references career.cvs (id, user_id) on delete cascade
);
create index cv_targets_user_idx on career.cv_targets (user_id);

create table career.cv_target_questions
(
    id         uuid primary key     default gen_random_uuid(),
    user_id    uuid        not null,
    cv_id      uuid references career.cvs (id) on delete set null,
    key        text        not null check (length(key) between 2 and 40),
    question   text        not null check (length(question) between 1 and 200),
    why        text        not null default '' check (length(why) <= 200),
    kind       text        not null check (kind in ('entry', 'skill', 'language', 'fact')),
    status     text        not null default 'open' check (status in ('open', 'skipped', 'answered', 'added', 'declined')),
    answer     text check (length(answer) <= 2000),
    proposal   jsonb check (pg_column_size(proposal) < 20000),
    position   int         not null default 0 check (position between 0 and 50),
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    constraint cv_target_questions_key unique (user_id, key)
);
create index cv_target_questions_cv_idx on career.cv_target_questions (cv_id) where cv_id is not null;

alter table career.cv_targets enable row level security;
alter table career.cv_target_questions enable row level security;

create policy cv_targets_own on career.cv_targets for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');
create policy cv_target_questions_own on career.cv_target_questions for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');

grant select, insert, update, delete on career.cv_targets, career.cv_target_questions to ${app_role};

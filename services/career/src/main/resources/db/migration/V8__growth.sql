-- Lot CV-3 « Progresser »: the candidate's roadmap. One plan per candidate (the role it aims at, the market
-- figures it was built on, the checked AI advice) and its items, each with a status (à faire, en cours, fait).
-- An item marked « fait » offers to enter the profile; it enters only after the candidate accepts.
-- Account closing deletes both (ProfileRepository.deleteEverythingOf).

create table career.growth_plans
(
    user_id    uuid primary key,
    role       text        not null check (length(role) between 1 and 160),
    cv_id      uuid,
    market     jsonb       not null check (pg_column_size(market) < 100000),
    advice     jsonb       not null check (pg_column_size(advice) < 100000),
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);

create table career.growth_items
(
    id             uuid primary key     default gen_random_uuid(),
    user_id        uuid        not null references career.growth_plans (user_id) on delete cascade,
    phase          int         not null check (phase between 1 and 4),
    phase_title    text        not null check (length(phase_title) between 1 and 80),
    position       int         not null check (position between 0 and 50),
    kind           text        not null check (kind in ('certification', 'project')),
    ref            text check (length(ref) <= 80),
    title          text        not null check (length(title) between 1 and 160),
    priority       text        not null check (priority in ('high', 'medium', 'low')),
    weeks          int         not null check (weeks between 1 and 26),
    detail         jsonb       not null default '{}'::jsonb check (pg_column_size(detail) < 20000),
    status         text        not null default 'todo' check (status in ('todo', 'doing', 'done')),
    profile_status text check (profile_status in ('offered', 'added', 'declined')),
    done_at        timestamptz,
    created_at     timestamptz not null default now(),
    updated_at     timestamptz not null default now()
);
create index growth_items_user_idx on career.growth_items (user_id, phase, position);

alter table career.growth_plans enable row level security;
alter table career.growth_items enable row level security;

create policy growth_plans_own on career.growth_plans for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');
create policy growth_items_own on career.growth_items for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');

grant select, insert, update, delete on career.growth_plans, career.growth_items to ${app_role};

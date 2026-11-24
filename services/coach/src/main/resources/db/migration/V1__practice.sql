-- The practice room (Salle d'entraînement): sessions, their questions and answers, the AI's feedback,
-- the question bank (S37) and the Pass Coach. Each row belongs to one candidate (user_id): row-level
-- security shows a candidate their own rows only; the system actor (events) sees everything.

create schema coach;
grant usage on schema coach to ${app_role};

-- Pass Coach, from the account.pass_activated events. One row per paid order.
create table coach.passes
(
    order_id   uuid primary key,
    user_id    uuid        not null,
    days       int         not null check (days > 0 and days <= 366),
    starts_at  timestamptz not null,
    ends_at    timestamptz not null check (ends_at > starts_at),
    created_at timestamptz not null default now()
);
create index passes_user_idx on coach.passes (user_id, ends_at desc);

create table coach.sessions
(
    id            uuid primary key     default gen_random_uuid(),
    user_id       uuid        not null,
    -- general: classic questions; offer: from an offer of career; bank: picked in the bank;
    -- exercise: prepared by a coach (does not count in the free sessions)
    source        text        not null check (source in ('general', 'offer', 'bank', 'exercise')),
    title         text        not null check (length(title) between 1 and 160),
    offer_id      uuid,
    exercise_id   uuid,
    language      text        not null default 'fr' check (language in ('fr', 'en')),
    think_seconds int         not null default 0 check (think_seconds in (0, 15, 30)),
    -- text today; audio and video once transcription is installed
    mode          text        not null default 'text' check (mode in ('text', 'audio', 'video')),
    status        text        not null default 'open' check (status in ('open', 'done')),
    summary       jsonb,
    created_at    timestamptz not null default now(),
    finished_at   timestamptz
);
create index sessions_user_idx on coach.sessions (user_id, created_at desc);

create table coach.questions
(
    id          uuid primary key     default gen_random_uuid(),
    session_id  uuid        not null references coach.sessions (id) on delete cascade,
    user_id     uuid        not null,
    position    int         not null check (position between 1 and 12),
    -- intro, motivation, behavioral, strength, weakness, technical, project
    kind        text        not null check (kind in ('intro', 'motivation', 'behavioral', 'strength', 'weakness', 'technical', 'project')),
    text        text        not null check (length(text) between 5 and 600),
    expects     text check (length(expects) <= 600),
    answer      text check (length(answer) <= 6000),
    answered_at timestamptz,
    -- {"answers": {"score": 1-5, "comment"}, "structure": {...}, "examples": {...}, "strengths": [], "improve": []}
    feedback    jsonb,
    feedback_at timestamptz,
    unique (session_id, position)
);
create index questions_user_idx on coach.questions (user_id, answered_at desc);

-- Mes questions (S37): the candidate's own questions. Session questions are read from coach.questions.
create table coach.bank
(
    id         uuid primary key     default gen_random_uuid(),
    user_id    uuid        not null,
    kind       text        not null check (kind in ('intro', 'motivation', 'behavioral', 'strength', 'weakness', 'technical', 'project')),
    text       text        not null check (length(text) between 5 and 600),
    expects    text check (length(expects) <= 600),
    created_at timestamptz not null default now(),
    unique (user_id, text)
);

alter table coach.passes enable row level security;
alter table coach.sessions enable row level security;
alter table coach.questions enable row level security;
alter table coach.bank enable row level security;

create policy passes_own on coach.passes for select to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system');
create policy passes_system on coach.passes for all to ${app_role}
    using (platform.role() = 'system') with check (platform.role() = 'system');
create policy sessions_own on coach.sessions for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');
create policy questions_own on coach.questions for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');
create policy bank_own on coach.bank for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');

grant select, insert, update, delete on coach.passes, coach.sessions, coach.questions, coach.bank to ${app_role};

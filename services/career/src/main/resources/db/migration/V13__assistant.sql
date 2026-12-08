-- Phase 4, the career assistant: a candidate's conversations with an AI that answers from nextrole's own tools (offers,
-- CV checks, profile, applications, interview history). Each assistant message keeps the tools it used and what they
-- returned for the cards (offers): the page shows them, the AI only comments. The account closed, the rows go with it.

create table career.assistant_threads
(
    id         uuid primary key     default gen_random_uuid(),
    user_id    uuid        not null,
    title      text        not null check (length(title) between 1 and 120),
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    unique (id, user_id)
);
create index assistant_threads_user_idx on career.assistant_threads (user_id, updated_at desc);

create table career.assistant_messages
(
    id         uuid primary key     default gen_random_uuid(),
    thread_id  uuid        not null,
    user_id    uuid        not null,
    role       text        not null check (role in ('user', 'assistant')),
    text       text        not null check (length(text) between 1 and 4000),
    tools      jsonb       not null default '[]'::jsonb check (pg_column_size(tools) < 20000),
    cards      jsonb       not null default '[]'::jsonb check (pg_column_size(cards) < 60000),
    created_at timestamptz not null default clock_timestamp(),
    foreign key (thread_id, user_id) references career.assistant_threads (id, user_id) on delete cascade
);
create index assistant_messages_thread_idx on career.assistant_messages (thread_id, created_at);
create index assistant_messages_user_idx on career.assistant_messages (user_id);

alter table career.assistant_threads enable row level security;
alter table career.assistant_messages enable row level security;

create policy assistant_threads_own on career.assistant_threads for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');
create policy assistant_messages_own on career.assistant_messages for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');

grant select, insert, update, delete on career.assistant_threads to ${app_role};
grant select, insert, update, delete on career.assistant_messages to ${app_role};

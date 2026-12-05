-- Lot CV-4, « Chat RH »: the conversation of a candidate with the AI recruiter about one CV. Each assistant
-- message keeps the changes it proposed (original, suggestion, reason), already checked by the code, and the
-- candidate's choices. An accepted change makes a new version of the CV, never an overwrite.
-- The CV deleted, or the account closed (its CVs deleted), its chat goes with it (cascade).

create table career.cv_chat_messages
(
    id         uuid primary key     default gen_random_uuid(),
    user_id    uuid        not null,
    cv_id      uuid        not null,
    role       text        not null check (role in ('user', 'assistant')),
    text       text        not null check (length(text) between 1 and 4000),
    lang       text        not null check (lang in ('fr', 'en')),
    edits      jsonb       not null default '[]'::jsonb check (pg_column_size(edits) < 100000),
    questions  jsonb       not null default '[]'::jsonb check (pg_column_size(questions) < 10000),
    decisions  jsonb       not null default '{}'::jsonb check (pg_column_size(decisions) < 50000),
    refused    int         not null default 0 check (refused >= 0),
    cv_version int         not null,
    created_at timestamptz not null default clock_timestamp(),
    foreign key (cv_id, user_id) references career.cvs (id, user_id) on delete cascade
);
create index cv_chat_messages_cv_idx on career.cv_chat_messages (cv_id, created_at);
create index cv_chat_messages_user_idx on career.cv_chat_messages (user_id);

alter table career.cv_chat_messages enable row level security;

create policy cv_chat_messages_own on career.cv_chat_messages for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');

grant select, insert, update, delete on career.cv_chat_messages to ${app_role};

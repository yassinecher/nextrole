-- Phase 5 (2026-12-08): notifications (in-app, e-mail, SMS) and support requests.
-- The texts are written by account from a kind and a few facts; other services send only ids and facts (events).

create schema notify;
grant usage on schema notify to ${app_role};

-- One row per user, made on first change. No row: in-app on, e-mail on, SMS off, language fr.
create table notify.preferences
(
    user_id    uuid primary key references accounts.users (id) on delete cascade,
    email      boolean     not null default true,
    sms        boolean     not null default false,
    -- E.164, only for SMS; kept here, never sent to another service.
    phone      text check (phone ~ '^\+[1-9][0-9]{7,14}$'),
    language   text        not null default 'fr' check (language in ('fr', 'ar', 'en')),
    -- Kinds the user turned off, e.g. {"practice_report"}.
    muted      text[]      not null default '{}',
    updated_at timestamptz not null default now()
);

create table notify.notifications
(
    id         uuid primary key     default gen_random_uuid(),
    user_id    uuid        not null references accounts.users (id) on delete cascade,
    kind       text        not null check (kind ~ '^[a-z_]{3,40}$'),
    title      text        not null check (length(title) between 1 and 160),
    body       text        not null check (length(body) <= 1000),
    link       text check (link ~ '^/[A-Za-z0-9/_?=&%.-]{0,200}$'),
    created_at timestamptz not null default now(),
    read_at    timestamptz
);
create index notifications_user_idx on notify.notifications (user_id, created_at desc);

-- E-mail and SMS, sent in the background by account; the provider is chosen in .env (off by default).
create table notify.deliveries
(
    id              uuid primary key     default gen_random_uuid(),
    notification_id uuid        not null references notify.notifications (id) on delete cascade,
    channel         text        not null check (channel in ('email', 'sms')),
    status          text        not null default 'pending' check (status in ('pending', 'sent', 'skipped', 'failed')),
    attempts        int         not null default 0 check (attempts between 0 and 10),
    provider        text check (length(provider) <= 20),
    error           text check (length(error) <= 300),
    next_at         timestamptz not null default now(),
    created_at      timestamptz not null default now(),
    done_at         timestamptz
);
create index deliveries_due_idx on notify.deliveries (next_at) where status = 'pending';

alter table notify.preferences enable row level security;
alter table notify.notifications enable row level security;
alter table notify.deliveries enable row level security;

create policy preferences_own on notify.preferences for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');
create policy notifications_read on notify.notifications for select to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system');
create policy notifications_mark on notify.notifications for update to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');
create policy notifications_delete on notify.notifications for delete to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system');
create policy notifications_insert on notify.notifications for insert to ${app_role}
    with check (platform.role() = 'system');
create policy deliveries_system on notify.deliveries for all to ${app_role}
    using (platform.role() = 'system') with check (platform.role() = 'system');

grant select, insert, update, delete on notify.preferences, notify.notifications, notify.deliveries to ${app_role};

-- Support: a request (contact form, or « parler à une personne ») and its messages. A visitor without an account
-- leaves an e-mail; a signed-in user follows the status in « Aide ». Only the system (for the user or an admin) writes.
create schema support;
grant usage on schema support to ${app_role};

create table support.requests
(
    id         uuid primary key     default gen_random_uuid(),
    user_id    uuid references accounts.users (id) on delete cascade,
    email      text check (length(email) between 3 and 254),
    topic      text        not null check (topic in ('account', 'cv', 'offers', 'practice', 'coaching', 'payment', 'abroad', 'other')),
    subject    text        not null check (length(subject) between 3 and 120),
    status     text        not null default 'open' check (status in ('open', 'answered', 'closed')),
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    check (user_id is not null or email is not null)
);
create index requests_user_idx on support.requests (user_id, updated_at desc);
create index requests_status_idx on support.requests (status, updated_at desc);

create table support.messages
(
    id         uuid primary key     default gen_random_uuid(),
    request_id uuid        not null references support.requests (id) on delete cascade,
    author     text        not null check (author in ('user', 'admin')),
    author_id  uuid references accounts.users (id) on delete set null,
    text       text        not null check (length(text) between 1 and 4000),
    created_at timestamptz not null default now()
);
create index support_messages_idx on support.messages (request_id, created_at);

alter table support.requests enable row level security;
alter table support.messages enable row level security;
create policy requests_system on support.requests for all to ${app_role}
    using (platform.role() = 'system') with check (platform.role() = 'system');
create policy support_messages_system on support.messages for all to ${app_role}
    using (platform.role() = 'system') with check (platform.role() = 'system');
grant select, insert, update, delete on support.requests, support.messages to ${app_role};

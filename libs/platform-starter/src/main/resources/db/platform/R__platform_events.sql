-- Events between services (platform-starter), in every service's database, as the owner.
--   platform.outbox  written in the same transaction as the data, then published by OutboxRelay
--   platform.inbox   the events already handled: one delivered twice is ignored
-- Any actor may add to the outbox; only the system actor (relay, listener) reads or changes them.

create table if not exists platform.outbox
(
    id           uuid primary key,
    type         text        not null check (length(type) between 1 and 80),
    payload      jsonb       not null,
    created_at   timestamptz not null default now(),
    published_at timestamptz,
    attempts     int         not null default 0,
    last_error   text
);
create index if not exists outbox_pending_idx on platform.outbox (created_at) where published_at is null;

create table if not exists platform.inbox
(
    event_id    uuid primary key,
    type        text        not null,
    received_at timestamptz not null default now()
);

alter table platform.outbox enable row level security;
alter table platform.inbox enable row level security;

drop policy if exists outbox_insert on platform.outbox;
create policy outbox_insert on platform.outbox for insert to ${app_role} with check (true);
drop policy if exists outbox_system on platform.outbox;
create policy outbox_system on platform.outbox for all to ${app_role}
    using (platform.role() = 'system') with check (platform.role() = 'system');
drop policy if exists inbox_system on platform.inbox;
create policy inbox_system on platform.inbox for all to ${app_role}
    using (platform.role() = 'system') with check (platform.role() = 'system');

grant select, insert, update, delete on platform.outbox, platform.inbox to ${app_role};

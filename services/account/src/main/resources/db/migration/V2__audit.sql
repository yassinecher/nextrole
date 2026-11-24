-- Audit journal: insert and read only. Other services send their entries as events (phase 1).

create schema audit;
grant usage on schema audit to ${app_role};

create table audit.events
(
    id          bigint generated always as identity primary key,
    at          timestamptz not null default now(),
    actor_id    uuid,
    actor_role  text        not null,
    action      text        not null check (length(action) between 1 and 80),
    target_type text,
    target_id   text,
    details     jsonb       not null default '{}'::jsonb
);
create index audit_events_at_idx on audit.events (at desc);

alter table audit.events enable row level security;
create policy audit_insert on audit.events for insert to ${app_role} with check (true);
create policy audit_read on audit.events for select to ${app_role} using (platform.role() in ('admin', 'system'));
grant select, insert on audit.events to ${app_role};

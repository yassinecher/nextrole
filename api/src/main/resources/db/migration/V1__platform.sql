-- Shared kernel: who the connection works for, the audit journal, the module event registry.
-- Runs as nr_owner. The application connects as nr_app (NOBYPASSRLS): every policy applies to it.

create schema platform;
grant usage on schema platform to nr_app;

-- Set on every connection by RlsDataSource.
create function platform.uid() returns uuid
    language sql stable
as $$ select nullif(current_setting('app.user_id', true), '')::uuid $$;

create function platform.role() returns text
    language sql stable
as $$ select coalesce(nullif(current_setting('app.role', true), ''), 'anon') $$;

grant execute on function platform.uid() to nr_app;
grant execute on function platform.role() to nr_app;

-- Spring Modulith event publication registry (schema v2 from spring-modulith-events-jdbc 2.2.0).
create table event_publication
(
    id                     uuid                     not null,
    listener_id            text                     not null,
    event_type             text                     not null,
    serialized_event       text                     not null,
    publication_date       timestamp with time zone not null,
    completion_date        timestamp with time zone,
    status                 text,
    completion_attempts    int,
    last_resubmission_date timestamp with time zone,
    primary key (id)
);
create index event_publication_serialized_event_hash_idx on event_publication using hash (serialized_event);
create index event_publication_by_completion_date_idx on event_publication (completion_date);
grant select, insert, update, delete on event_publication to nr_app;

-- Audit journal: insert and read only.
create schema audit;
grant usage on schema audit to nr_app;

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
create policy audit_insert on audit.events for insert to nr_app with check (true);
create policy audit_read on audit.events for select to nr_app using (platform.role() in ('admin', 'system'));
grant select, insert on audit.events to nr_app;
grant usage on all sequences in schema audit to nr_app;

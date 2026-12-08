-- §8 C Visitors and accounts (2026-12-07). Days are Tunis days (Africa/Tunis), for every figure.
-- - A signed-in person counts once per day by account id (from the session the gateway checks: no cookie of ours,
--   no consent needed, it is how the account works).
-- - A visitor without an account counts only with their consent: the browser keeps a random first-party id, sent
--   with each page; only its SHA-256 is stored. A refresh or a second page the same day is the same visitor.
-- - Bots (user agent, automation flag) are never stored.
-- - Page views keep a path without ids (/app/offres/:id) and the referrer's host, for analytics.retention_days.
-- Runs as the database owner. ${app_role} is the application role (NOBYPASSRLS).

create schema analytics;
grant usage on schema analytics to ${app_role};

create table analytics.settings
(
    id             boolean primary key default true check (id),
    -- page views and anonymous visitors are deleted after this; daily counts of accounts stay
    retention_days int         not null default 395 check (retention_days between 30 and 800),
    updated_at     timestamptz not null default now()
);
insert into analytics.settings default values;

-- One row per visitor and Tunis day. visitor: 'u:<account id>' or 'a:<sha256 of the browser id>'.
create table analytics.daily_visitors
(
    day        date        not null,
    visitor    text        not null check (visitor ~ '^(u:[0-9a-f-]{36}|a:[0-9a-f]{64})$'),
    user_id    uuid,
    -- the first page of the day, without ids
    first_path text check (length(first_path) <= 200),
    first_at   timestamptz not null default now(),
    primary key (day, visitor)
);
create index daily_visitors_user_idx on analytics.daily_visitors (user_id, day) where user_id is not null;

create table analytics.page_views
(
    id            bigint generated always as identity primary key,
    at            timestamptz not null default now(),
    day           date        not null,
    visitor       text        not null,
    path          text        not null check (length(path) between 1 and 200),
    referrer_host text check (length(referrer_host) <= 120)
);
create index page_views_day_idx on analytics.page_views (day, path);
create index page_views_visitor_idx on analytics.page_views (visitor, at desc);

alter table analytics.settings enable row level security;
alter table analytics.daily_visitors enable row level security;
alter table analytics.page_views enable row level security;

-- Written by the system (the hit endpoint and the session check), read by the admin.
create policy settings_admin on analytics.settings for all to ${app_role}
    using (platform.role() in ('admin', 'system')) with check (platform.role() in ('admin', 'system'));
create policy visitors_system on analytics.daily_visitors for all to ${app_role}
    using (platform.role() = 'system') with check (platform.role() = 'system');
create policy visitors_admin on analytics.daily_visitors for select to ${app_role} using (platform.role() = 'admin');
create policy views_system on analytics.page_views for all to ${app_role}
    using (platform.role() = 'system') with check (platform.role() = 'system');
create policy views_admin on analytics.page_views for select to ${app_role} using (platform.role() = 'admin');

grant select, update on analytics.settings to ${app_role};
grant select, insert, update, delete on analytics.daily_visitors, analytics.page_views to ${app_role};

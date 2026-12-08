-- Plans and voice (2026-12-07). The plans and their limits live in account (payments.plans); ai counts the use and
-- refuses past a limit. Each use line keeps the plan of its time, for the cost per plan.
-- Runs as the database owner. ${app_role} is the application role (NOBYPASSRLS).

alter table ai.usage add column plan text check (plan ~ '^[a-z][a-z0-9_]{1,19}$');
create index usage_user_task_idx on ai.usage (user_id, task, at desc) where user_id is not null;

-- One voice call (practice in audio or video mode), whatever voice runs it (Gemini Live or nextrole's own). The browser
-- beats every ~10 s while it is connected; the server adds the time between two beats on its own clock, at most 20 s
-- (a longer gap is a lost connection: not counted), and never more than it granted. Time before the connection is not
-- counted. One open call per account: a refresh or a reconnection closes the old row (its time stays counted) and opens
-- another; the limits add them all, and the cap per practice session adds the rows of the same session.
create table ai.voice_sessions
(
    id              uuid primary key     default gen_random_uuid(),
    user_id         uuid        not null,
    plan            text        not null,
    -- the practice session it belongs to, when there is one (a reconnection keeps it)
    session_id      uuid,
    -- live: Gemini Live; own: nextrole's voice and ear
    mode            text        not null default 'live' check (mode in ('live', 'own')),
    opened_at       timestamptz not null default now(),
    -- the most this call may last: the smallest of what is left today, this week, this month and for the session
    granted_seconds int         not null check (granted_seconds between 0 and 7200),
    connected_at    timestamptz,
    last_beat_at    timestamptz,
    used_seconds    int         not null default 0 check (used_seconds >= 0),
    closed_at       timestamptz,
    end_reason      text check (end_reason in ('done', 'limit', 'error', 'left', 'expired')),
    check (used_seconds <= granted_seconds)
);
create index voice_sessions_user_idx on ai.voice_sessions (user_id, opened_at desc);
create index voice_sessions_session_idx on ai.voice_sessions (session_id) where session_id is not null;
create unique index voice_sessions_one_open on ai.voice_sessions (user_id) where closed_at is null;

-- The plan of each account, from account's account.user_plan_changed events. No row: Free.
create table ai.user_plans
(
    user_id    uuid primary key,
    plan       text        not null check (plan ~ '^[a-z][a-z0-9_]{1,19}$'),
    updated_at timestamptz not null default now()
);
alter table ai.user_plans enable row level security;
create policy user_plans_read on ai.user_plans for select to ${app_role}
    using (user_id = platform.uid() or platform.role() in ('admin', 'system'));
create policy user_plans_system on ai.user_plans for all to ${app_role}
    using (platform.role() = 'system') with check (platform.role() = 'system');
grant select, insert, update, delete on ai.user_plans to ${app_role};

-- The economics of the plans: a target share of the net price spent on AI, and what turns TND into dollars.
-- No rate is assumed: until the admin gives one, costs stay in dollars and no share is computed.
alter table ai.settings
    add column ai_cost_share_min_percent int check (ai_cost_share_min_percent between 1 and 100),
    add column ai_cost_share_max_percent int check (ai_cost_share_max_percent between 1 and 100),
    add column vat_percent               numeric(5, 2) check (vat_percent between 0 and 50),
    add column tnd_per_usd               numeric(10, 4) check (tnd_per_usd > 0);
update ai.settings set ai_cost_share_min_percent = 25, ai_cost_share_max_percent = 30, vat_percent = 19;

alter table ai.voice_sessions enable row level security;
create policy voice_own on ai.voice_sessions for select to ${app_role}
    using (user_id = platform.uid() or platform.role() in ('admin', 'system'));
create policy voice_system on ai.voice_sessions for all to ${app_role}
    using (platform.role() = 'system') with check (platform.role() = 'system');
grant select, insert, update, delete on ai.voice_sessions to ${app_role};

-- A copy of each plan's limits and prices, kept up to date by account's account.plan_updated events
-- (account owns the plans; ai only counts and compares). Seeded with the same first values.
create table ai.plan_limits
(
    code                  text primary key check (code ~ '^[a-z][a-z0-9_]{1,19}$'),
    name                  text        not null,
    status                text        not null check (status in ('active', 'disabled')),
    chat_per_day          int,
    interviews_per_month  int,
    voice_minutes_day     int,
    voice_minutes_week    int,
    voice_minutes_month   int,
    voice_session_minutes int,
    cv_analyses_month     int,
    cv_generations_month  int,
    matches_per_day       int,
    -- TN prices in millimes, for the share of the net price spent on AI
    price_month_minor     int,
    price_quarter_minor   int,
    price_year_minor      int,
    updated_at            timestamptz not null default now()
);
insert into ai.plan_limits (code, name, status, chat_per_day, interviews_per_month, voice_minutes_day, voice_minutes_week,
                            voice_minutes_month, voice_session_minutes, cv_analyses_month, cv_generations_month,
                            matches_per_day, price_month_minor, price_quarter_minor, price_year_minor)
values ('free', 'Gratuit', 'active', 20, 2, 10, 15, 20, 10, 2, 1, 10, 0, null, null),
       ('pro', 'Pro', 'disabled', 80, 6, 20, 35, 60, 15, 10, 5, 50, 19900, 54000, 199000),
       ('premium', 'Premium', 'disabled', 200, 15, 40, 90, 150, 20, 30, 15, 200, 39900, 108000, 399000);
alter table ai.plan_limits enable row level security;
create policy plan_limits_read on ai.plan_limits for select to ${app_role} using (true);
create policy plan_limits_system on ai.plan_limits for all to ${app_role}
    using (platform.role() = 'system') with check (platform.role() = 'system');
grant select, insert, update on ai.plan_limits to ${app_role};

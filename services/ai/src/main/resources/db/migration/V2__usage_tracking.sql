-- §8 Consumption of AI and API: every request with its provider, model, feature, tokens (input, output, cached), other
-- billable units, the price version in force at that moment and the cost computed then. A cost is never computed again
-- with later prices. A request without a price or without usage figures is « incomplete »: its cost stays empty, never 0.
-- Interviews (from coach's events) to count completed, abandoned and the cost of each one.
-- Runs as the database owner. ${app_role} is the application role (NOBYPASSRLS).

-- Prices: one row per version. A new price closes the open version of the same provider and model.
create table ai.prices
(
    id            uuid primary key        default gen_random_uuid(),
    provider      text           not null check (length(provider) between 1 and 60),
    model         text           not null check (length(model) between 1 and 120),
    -- token: per million tokens; character, second, request, result (an item an API gives back): unit_price for each unit
    unit          text           not null check (unit in ('token', 'character', 'second', 'request', 'result')),
    input_per_1m  numeric(14, 6) check (input_per_1m >= 0),
    output_per_1m numeric(14, 6) check (output_per_1m >= 0),
    -- cached input tokens; null: billed as input
    cached_per_1m numeric(14, 6) check (cached_per_1m >= 0),
    unit_price    numeric(16, 10) check (unit_price >= 0),
    valid_from    timestamptz    not null default now(),
    valid_to      timestamptz,
    -- where the price was read (the provider's page), or why it is 0
    source        text check (length(source) <= 300),
    created_by    uuid,
    created_at    timestamptz    not null default now(),
    check (valid_to is null or valid_to > valid_from),
    check ((unit = 'token' and input_per_1m is not null and output_per_1m is not null)
        or (unit <> 'token' and unit_price is not null))
);
create unique index prices_open_key on ai.prices (lower(provider), model) where valid_to is null;
create index prices_lookup_idx on ai.prices (lower(provider), model, valid_from desc);

-- The prices the admin typed for the models of the chains so far: their first version.
insert into ai.prices (provider, model, unit, input_per_1m, output_per_1m, valid_from, source)
select p.name, m.model, 'token', m.input_per_1m, m.output_per_1m, least(m.created_at, now()),
       'Prix saisi dans Admin › IA avant le suivi des versions'
from ai.models m
         join ai.providers p on p.id = m.provider_id;

-- Whisper runs in the ai pod itself: no bill per request.
insert into ai.prices (provider, model, unit, unit_price, valid_from, source)
values ('nextrole Whisper', 'whisper', 'second', 0, '2026-11-01', 'Hébergé sur le serveur de nextrole : aucune facture par appel');

alter table ai.usage
    add column kind          text not null default 'chat' check (kind in ('chat', 'stt', 'tts', 'live', 'api')),
    add column provider      text check (length(provider) <= 60),
    add column tokens_cached int  not null default 0 check (tokens_cached >= 0),
    add column units         numeric(14, 3) check (units >= 0),
    add column unit          text check (unit in ('token', 'character', 'second', 'request', 'result')),
    add column price_id      uuid references ai.prices (id),
    -- null: unknown (see incomplete), never a guessed 0
    alter column cost_usd drop not null,
    alter column cost_usd drop default,
    -- no_price: no price for this provider and model at that time; no_usage: the provider gave no usage figures;
    -- legacy: written before this tracking, the tokens may have been estimated
    add column incomplete    text check (incomplete in ('no_price', 'no_usage', 'legacy')),
    add column session_id    uuid,
    add column language      text check (length(language) <= 8),
    -- a provider's own cost for the request (Apify gives it), in US dollars
    add column cost_source   text not null default 'price' check (cost_source in ('price', 'provider'));

update ai.usage u set provider = p.name from ai.providers p where p.id = u.provider_id;
-- Before today, a missing usage figure was replaced by an estimate: these costs are not certain.
update ai.usage set incomplete = 'legacy' where model is not null;
update ai.usage set unit = 'token' where model is not null;

create index usage_session_idx on ai.usage (session_id) where session_id is not null;
create index usage_kind_at_idx on ai.usage (kind, at desc);

-- One row per practice session of coach (events coach.practice_*). Completed = its report was written.
create table ai.interviews
(
    session_id   uuid primary key,
    user_id      uuid        not null,
    -- general, offer, bank, exercise
    source       text        not null check (length(source) <= 20),
    -- text, audio, video
    mode         text        not null check (length(mode) <= 10),
    language     text        not null check (length(language) <= 8),
    started_at   timestamptz not null,
    -- the report (summary) was written; a session reopened and finished again keeps its first time
    completed_at timestamptz,
    deleted_at   timestamptz,
    updated_at   timestamptz not null default now()
);
create index interviews_started_idx on ai.interviews (started_at desc);

-- Limits. provider: what a provider says (with the page it says it on), never a guess. internal: nextrole's own thresholds.
create table ai.limits
(
    id         uuid primary key        default gen_random_uuid(),
    scope      text           not null check (scope in ('provider', 'internal')),
    provider   text           not null check (length(provider) between 1 and 60),
    metric     text           not null check (length(metric) between 1 and 80),
    value      numeric(16, 4) not null check (value >= 0),
    period     text           not null check (period in ('minute', 'hour', 'day', 'month', 'total')),
    source     text check (length(source) <= 300),
    note       text check (length(note) <= 300),
    updated_at timestamptz    not null default now(),
    check (scope = 'internal' or (source is not null and source ~ '^https://'))
);

alter table ai.settings
    -- the cost of one interview the admin aims at; the dashboard warns when the average goes over it
    add column target_cost_per_interview_usd numeric(10, 4) check (target_cost_per_interview_usd >= 0),
    -- an open interview without activity for this long counts as abandoned
    add column abandon_after_hours           int not null default 24 check (abandon_after_hours between 1 and 720);

alter table ai.prices enable row level security;
alter table ai.interviews enable row level security;
alter table ai.limits enable row level security;

create policy prices_admin on ai.prices for all to ${app_role}
    using (platform.role() in ('admin', 'system')) with check (platform.role() in ('admin', 'system'));
create policy limits_admin on ai.limits for all to ${app_role}
    using (platform.role() in ('admin', 'system')) with check (platform.role() in ('admin', 'system'));
create policy interviews_system on ai.interviews for all to ${app_role}
    using (platform.role() = 'system') with check (platform.role() = 'system');
create policy interviews_admin_read on ai.interviews for select to ${app_role} using (platform.role() = 'admin');

-- A price version is never deleted nor changed, except closing it (valid_to).
grant select, insert, update (valid_to) on ai.prices to ${app_role};
grant select, insert, update, delete on ai.limits, ai.interviews to ${app_role};
grant update on ai.usage to ${app_role};

-- GitHub's public REST API: free, limited per hour (read on the page below, 2026-12-07).
insert into ai.prices (provider, model, unit, unit_price, valid_from, source)
values ('GitHub', 'REST API', 'request', 0, '2026-11-01',
        'https://docs.github.com/en/rest/using-the-rest-api/rate-limits-for-the-rest-api (API publique gratuite)');
insert into ai.limits (scope, provider, metric, value, period, source, note)
values ('provider', 'GitHub', 'requests', 60, 'hour',
        'https://docs.github.com/en/rest/using-the-rest-api/rate-limits-for-the-rest-api',
        'Sans application OAuth GitHub (GITHUB_CLIENT_ID vide) : 60 requêtes par heure pour tout le site');

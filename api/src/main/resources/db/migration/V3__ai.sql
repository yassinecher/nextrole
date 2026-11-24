-- AI module: providers (keys sealed with AES-256-GCM), models, a fallback chain per task, a monthly
-- request limit and the usage journal (no prompt text is ever stored). Admin and system only.

create schema ai;
grant usage on schema ai to nr_app;

create table ai.providers
(
    id             uuid primary key,
    name           text        not null unique check (length(name) between 1 and 60),
    base_url       text        not null check (base_url ~ '^https?://'),
    api_key_enc    text,
    api_key_hint   text,
    key_changed_at timestamptz,
    enabled        boolean     not null default true,
    created_at     timestamptz not null default now(),
    updated_at     timestamptz not null default now()
);

create table ai.models
(
    id          uuid primary key default gen_random_uuid(),
    provider_id uuid    not null references ai.providers (id) on delete cascade,
    model       text    not null check (length(model) between 1 and 200),
    enabled     boolean not null default true,
    unique (provider_id, model)
);

create table ai.routes
(
    task     text not null check (length(task) between 1 and 60),
    position int  not null check (position >= 0),
    model_id uuid not null references ai.models (id) on delete cascade,
    primary key (task, position)
);
create index routes_model_idx on ai.routes (model_id);

create table ai.settings
(
    id                    boolean primary key default true check (id),
    monthly_request_limit int          not null default 0 check (monthly_request_limit >= 0),
    alert_ratio           numeric(3, 2) not null default 0.80 check (alert_ratio between 0.10 and 1.00),
    updated_at            timestamptz  not null default now()
);
insert into ai.settings default values;

create table ai.usage
(
    id            bigint generated always as identity primary key,
    at            timestamptz not null default now(),
    task          text        not null,
    provider_id   uuid,
    provider_name text        not null,
    model         text        not null,
    user_id       uuid,
    tokens_in     int         not null default 0,
    tokens_out    int         not null default 0,
    ms            int         not null default 0,
    ok            boolean     not null,
    error         text
);
create index usage_at_idx on ai.usage (at);

alter table ai.providers enable row level security;
alter table ai.models enable row level security;
alter table ai.routes enable row level security;
alter table ai.settings enable row level security;
alter table ai.usage enable row level security;

create policy ai_providers on ai.providers for all to nr_app
    using (platform.role() in ('admin', 'system')) with check (platform.role() in ('admin', 'system'));
create policy ai_models on ai.models for all to nr_app
    using (platform.role() in ('admin', 'system')) with check (platform.role() in ('admin', 'system'));
create policy ai_routes on ai.routes for all to nr_app
    using (platform.role() in ('admin', 'system')) with check (platform.role() in ('admin', 'system'));
create policy ai_settings on ai.settings for all to nr_app
    using (platform.role() in ('admin', 'system')) with check (platform.role() in ('admin', 'system'));
create policy ai_usage on ai.usage for all to nr_app
    using (platform.role() in ('admin', 'system')) with check (platform.role() in ('admin', 'system'));

grant select, insert, update, delete on all tables in schema ai to nr_app;
grant usage on all sequences in schema ai to nr_app;

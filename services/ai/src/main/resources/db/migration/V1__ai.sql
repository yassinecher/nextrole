-- ai: providers (keys sealed with AES-256-GCM), their models and prices, a chain of models per task,
-- the budget, and the usage of each call: never the prompt, never the answer.
-- Runs as the database owner. ${app_role} is the application role (NOBYPASSRLS).

create schema ai;
grant usage on schema ai to ${app_role};

create table ai.providers
(
    id             uuid primary key     default gen_random_uuid(),
    name           text        not null check (length(name) between 1 and 60),
    base_url       text        not null check (base_url ~ '^https?://[^ ]+$' and length(base_url) <= 200),
    -- iv (12 bytes) || ciphertext || tag (16 bytes); the provider id is the associated data
    key_sealed     bytea,
    key_hint       text check (length(key_hint) <= 24),
    key_changed_at timestamptz,
    enabled        boolean     not null default true,
    created_at     timestamptz not null default now(),
    updated_at     timestamptz not null default now()
);
create unique index providers_name_key on ai.providers (lower(name));

create table ai.models
(
    id            uuid primary key        default gen_random_uuid(),
    provider_id   uuid           not null references ai.providers (id) on delete cascade,
    model         text           not null check (length(model) between 1 and 120),
    -- US dollars per million tokens; 0 when free
    input_per_1m  numeric(10, 4) not null default 0 check (input_per_1m >= 0),
    output_per_1m numeric(10, 4) not null default 0 check (output_per_1m >= 0),
    enabled       boolean        not null default true,
    created_at    timestamptz    not null default now()
);
create unique index models_provider_model_key on ai.models (provider_id, model);

-- The models of a task, first one first; '*' is the chain of every task without its own.
create table ai.chains
(
    task       text primary key check (length(task) between 1 and 60),
    model_ids  uuid[]      not null default '{}',
    updated_at timestamptz not null default now()
);

create table ai.settings
(
    id                   boolean primary key default true check (id),
    daily_calls_per_user int            not null default 200 check (daily_calls_per_user between 1 and 10000),
    -- Paid models stop when the month reaches it; free models go on. Null: no budget.
    monthly_budget_usd   numeric(10, 2) check (monthly_budget_usd >= 0),
    updated_at           timestamptz    not null default now()
);
insert into ai.settings default values;

create table ai.usage
(
    id          bigint generated always as identity primary key,
    at          timestamptz    not null default now(),
    user_id     uuid,
    task        text           not null check (length(task) between 1 and 60),
    provider_id uuid,
    model       text,
    ok          boolean        not null,
    error       text check (length(error) <= 60),
    tokens_in   int            not null default 0,
    tokens_out  int            not null default 0,
    cost_usd    numeric(12, 6) not null default 0,
    ms          int            not null default 0
);
create index usage_at_idx on ai.usage (at desc);
create index usage_user_at_idx on ai.usage (user_id, at desc);

alter table ai.providers enable row level security;
alter table ai.models enable row level security;
alter table ai.chains enable row level security;
alter table ai.settings enable row level security;
alter table ai.usage enable row level security;

-- Configuration: the admin and the service itself (system) only
create policy providers_admin on ai.providers for all to ${app_role}
    using (platform.role() in ('admin', 'system')) with check (platform.role() in ('admin', 'system'));
create policy models_admin on ai.models for all to ${app_role}
    using (platform.role() in ('admin', 'system')) with check (platform.role() in ('admin', 'system'));
create policy chains_admin on ai.chains for all to ${app_role}
    using (platform.role() in ('admin', 'system')) with check (platform.role() in ('admin', 'system'));
create policy settings_admin on ai.settings for all to ${app_role}
    using (platform.role() in ('admin', 'system')) with check (platform.role() in ('admin', 'system'));
-- Usage: written by the system for every call; read by the admin; erased with an account
create policy usage_system on ai.usage for all to ${app_role}
    using (platform.role() = 'system') with check (platform.role() = 'system');
create policy usage_admin_read on ai.usage for select to ${app_role} using (platform.role() = 'admin');

grant select, insert, update, delete on ai.providers, ai.models, ai.chains, ai.settings to ${app_role};
grant select, insert, delete on ai.usage to ${app_role};

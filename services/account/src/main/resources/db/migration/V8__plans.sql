-- Plans Free, Pro, Premium (2026-12-07), in the billing schema that already holds the orders and the Pass Coach.
-- - Billing is off: Free is the only active plan, every account is on Free; Pro and Premium are ready, inactive.
-- - Prices per country and currency (TN, TND in millimes, as the orders), per interval: never a converted price.
-- - Limits are the plan's: ai counts the use (ai.usage, ai.interviews, ai.voice_sessions) and refuses past them.
-- - A null limit: no limit of that kind.
-- Runs as the database owner. ${app_role} is the application role (NOBYPASSRLS).

create table payments.plans
(
    code                  text primary key check (code ~ '^[a-z][a-z0-9_]{1,19}$'),
    name                  text        not null check (length(name) between 1 and 40),
    -- one short line: what the plan is for
    tagline               text        not null default '' check (length(tagline) <= 160),
    -- what it brings, in short French lines
    features              text[]      not null default '{}',
    status                text        not null default 'disabled' check (status in ('active', 'disabled')),
    position              int         not null default 0,
    chat_per_day          int check (chat_per_day >= 0),
    interviews_per_month  int check (interviews_per_month >= 0),
    voice_minutes_day     int check (voice_minutes_day >= 0),
    voice_minutes_week    int check (voice_minutes_week >= 0),
    voice_minutes_month   int check (voice_minutes_month >= 0),
    voice_session_minutes int check (voice_session_minutes between 1 and 120),
    cv_analyses_month     int check (cv_analyses_month >= 0),
    cv_generations_month  int check (cv_generations_month >= 0),
    matches_per_day       int check (matches_per_day >= 0),
    updated_at            timestamptz not null default now(),
    updated_by            uuid
);

create table payments.plan_prices
(
    plan            text        not null references payments.plans (code) on delete cascade,
    country         text        not null default 'TN' check (country ~ '^[A-Z]{2}$'),
    currency        text        not null default 'TND' check (currency ~ '^[A-Z]{3}$'),
    billing_period  text        not null check (billing_period in ('month', 'quarter', 'year')),
    -- in the currency's smallest unit (millimes for TND), as payments.orders
    amount_minor    int         not null check (amount_minor between 0 and 100000000),
    updated_at      timestamptz not null default now(),
    primary key (plan, country, billing_period)
);

insert into payments.plans (code, name, tagline, features, status, position, chat_per_day, interviews_per_month,
                            voice_minutes_day, voice_minutes_week, voice_minutes_month, voice_session_minutes,
                            cv_analyses_month, cv_generations_month, matches_per_day)
values ('free', 'Gratuit', 'Découvrir et essayer nextrole.',
        array ['Offres, candidatures et suivi sans limite', 'Rapports d’entretien simples', 'Tableau de bord du candidat'],
        'active', 0, 20, 2, 10, 15, 20, 10, 2, 1, 10),
       ('pro', 'Pro', 'Mieux réussir ses entretiens et chercher plus vite.',
        array ['Entraînement personnalisé', 'Points faibles repérés', 'Analyse détaillée des entretiens',
            'Historique et comparaison des entretiens', 'CV adapté à chaque offre', 'Préparation en plusieurs langues',
            'Statistiques avancées du candidat'],
        'disabled', 1, 80, 6, 20, 35, 60, 15, 10, 5, 50),
       ('premium', 'Premium', 'Coaching IA intensif et préparation à l’international.',
        array ['Tout Pro', 'Coaching carrière IA personnalisé', 'Analyse avancée des entretiens',
            'Programmes d’entraînement personnalisés', 'Préparation avancée à l’international',
            'Préparation en plusieurs langues', 'Feuille de route personnalisée', 'Support prioritaire quand il existe'],
        'disabled', 2, 200, 15, 40, 90, 150, 20, 30, 15, 200);

insert into payments.plan_prices (plan, billing_period, amount_minor)
values ('free', 'month', 0),
       ('pro', 'month', 19900), ('pro', 'quarter', 54000), ('pro', 'year', 199000),
       ('premium', 'month', 39900), ('premium', 'quarter', 108000), ('premium', 'year', 399000);

-- Every account is on a plan: Free for all while billing is off.
alter table accounts.users add column plan text not null default 'free' references payments.plans (code);

alter table payments.plans enable row level security;
alter table payments.plan_prices enable row level security;
-- Everyone reads the plans (the public page); only the admin changes them.
create policy plans_read on payments.plans for select to ${app_role} using (true);
create policy plans_admin on payments.plans for update to ${app_role}
    using (platform.role() in ('admin', 'system')) with check (platform.role() in ('admin', 'system'));
create policy prices_read on payments.plan_prices for select to ${app_role} using (true);
create policy prices_admin on payments.plan_prices for all to ${app_role}
    using (platform.role() in ('admin', 'system')) with check (platform.role() in ('admin', 'system'));
grant select, update on payments.plans to ${app_role};
grant select, insert, update, delete on payments.plan_prices to ${app_role};

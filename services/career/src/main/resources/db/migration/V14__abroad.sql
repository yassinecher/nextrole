-- Phase 5, working abroad: the steps of a country's checklist that a candidate ticked. The checklists themselves are
-- in the code (abroad/countries.json), each step tied to an official page that was read; nothing here is advice.
create table career.abroad_steps
(
    user_id    uuid        not null,
    country    text        not null check (country ~ '^[A-Z]{2}$'),
    step       text        not null check (step ~ '^[a-z0-9-]{2,40}$'),
    done_at    timestamptz not null default now(),
    primary key (user_id, country, step)
);

alter table career.abroad_steps enable row level security;
create policy abroad_steps_own on career.abroad_steps for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');
grant select, insert, update, delete on career.abroad_steps to ${app_role};

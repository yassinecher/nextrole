-- Sign-in with Google, GitHub or Microsoft (Outlook). One row per outside account; the e-mail is
-- the one the provider gave at the last sign-in. An account made this way has no password of its own.

alter table accounts.users
    add column has_password boolean not null default true;

create table accounts.identities
(
    provider     text        not null check (provider in ('google', 'github', 'microsoft')),
    subject      text        not null check (length(subject) between 1 and 255),
    user_id      uuid        not null references accounts.users (id) on delete cascade,
    email        text check (length(email) <= 254),
    created_at   timestamptz not null default now(),
    last_used_at timestamptz not null default now(),
    primary key (provider, subject)
);
create index identities_user_idx on accounts.identities (user_id);

alter table accounts.identities enable row level security;
-- A user sees which providers are linked to their account; only the system links or unlinks.
create policy identities_read on accounts.identities for select to ${app_role}
    using (user_id = platform.uid() or platform.role() in ('admin', 'system'));
create policy identities_system on accounts.identities for all to ${app_role}
    using (platform.role() = 'system') with check (platform.role() = 'system');

grant select, insert, update, delete on accounts.identities to ${app_role};

-- Accounts: users, roles, sessions (the cookie's SHA-256 only).
-- Runs as the database owner. ${app_role} is the application role (NOBYPASSRLS).

create schema accounts;
grant usage on schema accounts to ${app_role};

create table accounts.users
(
    id            uuid primary key     default gen_random_uuid(),
    email         text        not null check (length(email) between 3 and 254),
    password_hash text        not null,
    display_name  text        not null check (length(display_name) between 1 and 80),
    role          text        not null check (role in ('candidate', 'coach', 'admin')),
    status        text        not null default 'active' check (status in ('active', 'disabled')),
    locale        text        not null default 'fr' check (locale in ('fr', 'en')),
    created_at    timestamptz not null default now(),
    updated_at    timestamptz not null default now()
);
create unique index users_email_key on accounts.users (lower(email));
create index users_created_idx on accounts.users (created_at desc, id);

create table accounts.sessions
(
    token_hash   bytea primary key check (length(token_hash) = 32),
    user_id      uuid        not null references accounts.users (id) on delete cascade,
    created_at   timestamptz not null default now(),
    expires_at   timestamptz not null,
    last_seen_at timestamptz not null default now()
);
create index sessions_user_idx on accounts.sessions (user_id);
create index sessions_expires_idx on accounts.sessions (expires_at);

-- Only an admin (or the system) changes a role, a status or an e-mail, whatever the code does.
create function accounts.guard_user_update() returns trigger
    language plpgsql
as $$
begin
    if (new.role is distinct from old.role or new.status is distinct from old.status
        or lower(new.email) is distinct from lower(old.email))
        and platform.role() not in ('admin', 'system') then
        raise exception 'only an admin can change a role, a status or an e-mail';
    end if;
    new.updated_at := now();
    return new;
end
$$;
create trigger users_guard before update on accounts.users
    for each row execute function accounts.guard_user_update();

alter table accounts.users enable row level security;
alter table accounts.sessions enable row level security;

create policy users_read on accounts.users for select to ${app_role}
    using (id = platform.uid() or platform.role() in ('admin', 'system'));
create policy users_update on accounts.users for update to ${app_role}
    using (id = platform.uid() or platform.role() in ('admin', 'system'))
    with check (id = platform.uid() or platform.role() in ('admin', 'system'));
create policy users_insert on accounts.users for insert to ${app_role}
    with check (platform.role() = 'system');
create policy users_delete on accounts.users for delete to ${app_role}
    using (platform.role() = 'system');

create policy sessions_system on accounts.sessions for all to ${app_role}
    using (platform.role() = 'system') with check (platform.role() = 'system');

grant select, insert, update, delete on accounts.users, accounts.sessions to ${app_role};

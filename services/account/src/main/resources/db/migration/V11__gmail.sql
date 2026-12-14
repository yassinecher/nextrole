-- A member connects their own Gmail (scope gmail.send only: nothing in the mailbox is ever read) so that nextrole can
-- send their applications from it, after they approve each one or because they turned automatic sending on.
-- The refresh token is sealed with AES-256-GCM (MAIL_TOKEN_KEY), the user id as associated data.

create schema mail;
grant usage on schema mail to ${app_role};

create table mail.gmail_links
(
    user_id       uuid primary key references accounts.users (id) on delete cascade,
    email         text        not null check (length(email) between 3 and 254),
    refresh_token bytea       not null check (octet_length(refresh_token) between 1 and 4096),
    connected_at  timestamptz not null default now(),
    last_used_at  timestamptz,
    -- Google refused the token (access removed by the person, or the 7 days of an app still in test): reconnect.
    broken_at     timestamptz,
    broken_reason text check (length(broken_reason) <= 120)
);

-- Every mail sent through a connected Gmail: the daily limit counts here, and the person sees their history.
create table mail.sends
(
    id          uuid primary key     default gen_random_uuid(),
    user_id     uuid        not null references accounts.users (id) on delete cascade,
    purpose     text        not null check (purpose in ('application', 'follow_up', 'test')),
    to_address  text        not null check (length(to_address) <= 254),
    subject     text        not null check (length(subject) <= 300),
    status      text        not null check (status in ('sent', 'failed')),
    provider_id text check (length(provider_id) <= 100),
    error       text check (length(error) <= 120),
    at          timestamptz not null default now()
);
create index sends_user_idx on mail.sends (user_id, at desc);

alter table mail.gmail_links enable row level security;
alter table mail.sends enable row level security;

create policy gmail_links_own on mail.gmail_links for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');
create policy sends_own on mail.sends for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');

grant select, insert, update, delete on mail.gmail_links, mail.sends to ${app_role};

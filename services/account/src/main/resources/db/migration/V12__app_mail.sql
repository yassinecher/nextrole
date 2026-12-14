-- nextrole's own e-mails (2026-12-14): a code to confirm an address or to choose a new password, the requests that reach
-- the team's mailbox, the answers to visitors, and a daily count that keeps room for the codes (the provider has a limit).

-- The person proved that the address is theirs: with a code, or by signing in with Google or GitHub.
alter table accounts.users
    add column email_verified_at timestamptz;
-- Accounts made before the codes keep working as they are.
update accounts.users set email_verified_at = created_at;

create or replace function accounts.guard_user_update() returns trigger
    language plpgsql
as $$
begin
    if (new.role is distinct from old.role or new.status is distinct from old.status
        or lower(new.email) is distinct from lower(old.email))
        and platform.role() not in ('admin', 'system') then
        raise exception 'only an admin can change a role, a status or an e-mail';
    end if;
    if new.email_verified_at is distinct from old.email_verified_at and platform.role() <> 'system' then
        raise exception 'only the system confirms an e-mail';
    end if;
    new.updated_at := now();
    return new;
end
$$;

-- One code at a time for each use; only its salted SHA-256 is kept. Gone once used, dead after 10 minutes or 5 wrong tries.
create table accounts.email_codes
(
    user_id    uuid        not null references accounts.users (id) on delete cascade,
    purpose    text        not null check (purpose in ('verify_email', 'reset_password')),
    salt       bytea       not null check (octet_length(salt) = 16),
    code_hash  bytea       not null check (octet_length(code_hash) = 32),
    tries      int         not null default 0 check (tries between 0 and 5),
    sent_at    timestamptz not null default now(),
    expires_at timestamptz not null,
    primary key (user_id, purpose)
);
alter table accounts.email_codes enable row level security;
create policy email_codes_system on accounts.email_codes for all to ${app_role}
    using (platform.role() = 'system') with check (platform.role() = 'system');
grant select, insert, update, delete on accounts.email_codes to ${app_role};

-- How many e-mails nextrole itself sent each day (Tunis), by kind; no address, no text.
create table mail.app_sends
(
    day  date not null,
    kind text not null check (kind in ('code', 'answer', 'support', 'notification')),
    sent int  not null default 0 check (sent >= 0),
    primary key (day, kind)
);
alter table mail.app_sends enable row level security;
create policy app_sends_system on mail.app_sends for all to ${app_role}
    using (platform.role() = 'system') with check (platform.role() = 'system');
grant select, insert, update, delete on mail.app_sends to ${app_role};

-- Two more subjects for a request.
alter table support.requests drop constraint requests_topic_check;
alter table support.requests
    add constraint requests_topic_check check (topic in ('account', 'cv', 'offers', 'practice', 'coaching', 'payment', 'abroad',
                                                         'bug', 'partnership', 'other'));

-- What a message sends: a person's message goes to the team's mailbox, an answer to a visitor goes to their address.
-- Null: nothing to send. SupportMail sends the pending ones in the background.
alter table support.messages
    add column mail         text check (mail in ('pending', 'sent', 'failed')),
    add column mail_tries   int         not null default 0 check (mail_tries between 0 and 10),
    add column mail_error   text check (length(mail_error) <= 60),
    add column mail_next_at timestamptz not null default now();
create index support_messages_mail_idx on support.messages (mail_next_at) where mail = 'pending';

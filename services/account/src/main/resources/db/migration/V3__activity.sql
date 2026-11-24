-- The last sign-in of each account (S20) and the address behind each journal line (S21).

alter table accounts.users add column last_login_at timestamptz;

alter table audit.events add column ip inet;
create index audit_events_action_idx on audit.events (action, id desc);

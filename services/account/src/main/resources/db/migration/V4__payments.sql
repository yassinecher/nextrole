-- Payments through Konnect, sandbox only: Pass Coach and coach sessions.
-- The amount always comes from the server (the pass prices, or the booking read from coach), never
-- from the browser. Refunds are virtual: the order is marked refunded, no money moves.
-- An order stays when its people delete their account (user_id and coach_id become null): the books
-- keep the amounts, without the person.

create schema payments;
grant usage on schema payments to ${app_role};

create table payments.orders
(
    id                  uuid primary key     default gen_random_uuid(),
    user_id             uuid references accounts.users (id) on delete set null,
    kind                text        not null check (kind in ('pass', 'coach_session')),
    pass_days           int check (pass_days in (7, 30, 90)),
    booking_id          uuid,
    coach_id            uuid references accounts.users (id) on delete set null,
    -- What the payer reads: « Pass Coach 30 jours » or the coach's format. Never a name.
    title               text        not null check (length(title) between 1 and 120),
    session_at          timestamptz,
    amount_millimes     int         not null check (amount_millimes between 1000 and 2000000),
    commission_millimes int         not null default 0,
    status              text        not null default 'created'
        check (status in ('created', 'pending', 'paid', 'failed', 'expired', 'refunded')),
    payment_ref         text unique check (length(payment_ref) between 1 and 64),
    pay_url             text check (length(pay_url) between 1 and 500),
    created_at          timestamptz not null default now(),
    expires_at          timestamptz not null,
    paid_at             timestamptz,
    checked_at          timestamptz,
    refunded_at         timestamptz,
    refund_reason       text check (length(refund_reason) between 1 and 40),
    check ((kind = 'pass') = (pass_days is not null)),
    check ((kind = 'coach_session') = (booking_id is not null)),
    check (commission_millimes between 0 and amount_millimes),
    check ((status in ('paid', 'refunded')) = (paid_at is not null)),
    check ((status = 'refunded') = (refunded_at is not null))
);
create index orders_user_idx on payments.orders (user_id, created_at desc);
create index orders_coach_idx on payments.orders (coach_id, paid_at desc) where coach_id is not null;
create index orders_open_idx on payments.orders (checked_at nulls first) where status in ('created', 'pending');
create index orders_booking_idx on payments.orders (booking_id) where booking_id is not null;
-- One open order per booking: a second click reuses the first payment page.
create unique index orders_booking_open_key on payments.orders (booking_id)
    where status in ('created', 'pending');

-- The payer and the coach read their orders; only the system writes them (start, checks, refunds).
alter table payments.orders enable row level security;
create policy orders_read on payments.orders for select to ${app_role}
    using (user_id = platform.uid() or coach_id = platform.uid() or platform.role() in ('admin', 'system'));
create policy orders_insert on payments.orders for insert to ${app_role}
    with check (platform.role() = 'system');
create policy orders_update on payments.orders for update to ${app_role}
    using (platform.role() = 'system') with check (platform.role() = 'system');
grant select, insert, update on payments.orders to ${app_role};

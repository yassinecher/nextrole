-- Promo codes (user, 2026-11-25): an admin gives codes, e.g. to test the paid parts while the Konnect
-- sandbox fails. A code takes a share off the price; at 100 % the order is paid without Konnect.
create table payments.coupons
(
    code       text primary key check (code ~ '^[A-Z0-9-]{4,32}$'),
    percent    int         not null check (percent between 1 and 100),
    max_uses   int         not null check (max_uses between 1 and 10000),
    uses       int         not null default 0 check (uses >= 0),
    expires_at timestamptz not null,
    note       text check (length(note) <= 80),
    active     boolean     not null default true,
    created_by uuid references accounts.users (id) on delete set null,
    created_at timestamptz not null default now(),
    check (uses <= max_uses)
);

-- Only the system (on behalf of an admin, or of a payment) reads and writes codes.
alter table payments.coupons enable row level security;
create policy coupons_system on payments.coupons for all to ${app_role}
    using (platform.role() = 'system') with check (platform.role() = 'system');
grant select, insert, update on payments.coupons to ${app_role};

-- The order keeps the code and what it took off; the amount is what was asked, 0 with a 100 % code.
alter table payments.orders
    add column coupon_code       text references payments.coupons (code),
    add column discount_millimes int not null default 0 check (discount_millimes between 0 and 2000000);
alter table payments.orders drop constraint orders_amount_millimes_check;
alter table payments.orders add constraint orders_amount_millimes_check check (amount_millimes between 0 and 2000000);

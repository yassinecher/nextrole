-- Coaches: the application (S56) and its check by the admin (S57), the public profile and its
-- formats (S48), the weekly slots (S52), bookings and their reports (S54, S55), what a candidate
-- shares with a coach, the exercises prepared with the AI (S59), messages (S49, S53), reviews (S46)
-- and the coach's private notes (S42). A coach sees a candidate's data only when the candidate
-- shares it; the admin sees the coaches, the reviews and the disputes, never the content of a session.

create table coach.coaches
(
    user_id       uuid primary key,
    status        text        not null default 'pending'
        check (status in ('pending', 'approved', 'rejected', 'suspended')),
    -- The application
    job           text        not null check (length(job) between 2 and 80),
    experience    text        not null check (experience in ('lt3', '3to5', '5to10', 'gt10')),
    specialties   text[]      not null default '{}'
        check (specialties <@ array ['hr', 'technical', 'first_job', 'career_change', 'negotiation', 'cv_linkedin']::text[]),
    link          text check (link ~ '^https://[^ ]+$' and length(link) <= 300),
    motivation    text        not null check (length(motivation) between 10 and 400),
    charter_at    timestamptz not null,
    -- The admin's check: identity, background, a call
    identity_ok   boolean     not null default false,
    background_ok boolean     not null default false,
    call_at       timestamptz,
    decision_note text check (length(decision_note) <= 600),
    decided_at    timestamptz,
    -- The public profile
    headline      text check (length(headline) <= 120),
    city          text check (length(city) <= 60),
    bio           text check (length(bio) <= 1500),
    languages     text[]      not null default '{fr}' check (languages <@ array ['fr', 'ar', 'en']::text[]),
    applied_at    timestamptz not null default now()
);

create table coach.formats
(
    id             uuid primary key     default gen_random_uuid(),
    coach_id       uuid        not null references coach.coaches (user_id) on delete cascade,
    title          text        not null check (length(title) between 3 and 80),
    description    text check (length(description) <= 300),
    minutes        int         not null check (minutes between 15 and 180),
    -- A program is several sessions, paid once
    sessions       int         not null default 1 check (sessions between 1 and 10),
    price_millimes int         not null check (price_millimes between 1000 and 2000000),
    active         boolean     not null default true,
    created_at     timestamptz not null default now()
);
create index formats_coach_idx on coach.formats (coach_id);

-- Weekly slots in Tunis time: ISO weekday (1 = Monday), minutes from midnight.
create table coach.availability
(
    id           uuid primary key default gen_random_uuid(),
    coach_id     uuid not null references coach.coaches (user_id) on delete cascade,
    weekday      int  not null check (weekday between 1 and 7),
    start_minute int  not null check (start_minute between 0 and 1439),
    end_minute   int  not null check (end_minute between 1 and 1440),
    check (end_minute > start_minute)
);
create index availability_coach_idx on coach.availability (coach_id, weekday);

create table coach.bookings
(
    id               uuid primary key     default gen_random_uuid(),
    coach_id         uuid        not null references coach.coaches (user_id),
    candidate_id     uuid        not null,
    format_id        uuid references coach.formats (id) on delete set null,
    format_title     text        not null,
    minutes          int         not null,
    price_millimes   int         not null check (price_millimes >= 0),
    -- The next sessions of a program point to its first booking, the one that is paid.
    program_id       uuid references coach.bookings (id) on delete cascade,
    session_number   int         not null default 1 check (session_number between 1 and 10),
    sessions         int         not null default 1 check (sessions between 1 and 10),
    starts_at        timestamptz not null,
    goal             text check (length(goal) <= 600),
    -- awaiting_payment → requested (paid) → confirmed → done; declined or cancelled: refunded;
    -- expired: not paid in time, or not confirmed in time (refunded); disputed: the money waits for the admin
    status           text        not null default 'awaiting_payment'
        check (status in ('awaiting_payment', 'requested', 'confirmed', 'declined', 'cancelled', 'done', 'disputed', 'expired')),
    order_id         uuid,
    paid_at          timestamptz,
    confirmed_at     timestamptz,
    cancelled_at     timestamptz,
    meeting_url      text check (meeting_url ~ '^https://[^ ]+$' and length(meeting_url) <= 300),
    report           jsonb,
    report_shared_at timestamptz,
    dispute          jsonb,
    created_at       timestamptz not null default now()
);
create unique index bookings_slot_idx on coach.bookings (coach_id, starts_at)
    where status in ('awaiting_payment', 'requested', 'confirmed');
create index bookings_candidate_idx on coach.bookings (candidate_id, starts_at desc);
create index bookings_coach_idx on coach.bookings (coach_id, starts_at desc);
create index bookings_program_idx on coach.bookings (program_id) where program_id is not null;

-- What a candidate lets a coach see. Nothing by default; the candidate stops it at any time.
create table coach.shares
(
    coach_id     uuid        not null,
    candidate_id uuid        not null,
    progress     boolean     not null default false,
    offer_ids    uuid[]      not null default '{}',
    cv           boolean     not null default false,
    updated_at   timestamptz not null default now(),
    primary key (coach_id, candidate_id)
);

-- An exercise a coach prepares for one client (S59). The candidate sees the title, the instructions
-- and the questions one by one, never the coach's notes on the company.
create table coach.exercises
(
    id             uuid primary key     default gen_random_uuid(),
    coach_id       uuid        not null,
    candidate_id   uuid        not null,
    title          text        not null check (length(title) between 3 and 120),
    instructions   text check (length(instructions) <= 1000),
    company_notes  text check (length(company_notes) <= 2000),
    language       text        not null default 'fr' check (language in ('fr', 'en')),
    think_seconds  int         not null default 0 check (think_seconds in (0, 15, 30)),
    questions      jsonb       not null default '[]'::jsonb,
    requires_video boolean     not null default false,
    due_on         date,
    status         text        not null default 'draft' check (status in ('draft', 'sent', 'started', 'done', 'declined')),
    sent_at        timestamptz,
    session_id     uuid,
    created_at     timestamptz not null default now(),
    updated_at     timestamptz not null default now()
);
create index exercises_candidate_idx on coach.exercises (candidate_id, sent_at desc);
create index exercises_coach_idx on coach.exercises (coach_id, updated_at desc);

create table coach.messages
(
    id           uuid primary key     default gen_random_uuid(),
    coach_id     uuid        not null,
    candidate_id uuid        not null,
    sender_id    uuid        not null,
    body         text        not null check (length(body) between 1 and 4000),
    created_at   timestamptz not null default now(),
    read_at      timestamptz
);
create index messages_thread_idx on coach.messages (coach_id, candidate_id, created_at);
create index messages_candidate_idx on coach.messages (candidate_id, created_at desc);

-- One review per finished booking, by the candidate. Coaches never rate their clients.
create table coach.reviews
(
    booking_id   uuid primary key references coach.bookings (id) on delete cascade,
    coach_id     uuid        not null,
    candidate_id uuid        not null,
    stars        int         not null check (stars between 1 and 5),
    text         text check (length(text) <= 1000),
    reply        text check (length(reply) <= 600),
    replied_at   timestamptz,
    flagged      boolean     not null default false,
    hidden       boolean     not null default false,
    created_at   timestamptz not null default now()
);
create index reviews_coach_idx on coach.reviews (coach_id, created_at desc);

create table coach.notes
(
    coach_id     uuid        not null,
    candidate_id uuid        not null,
    body         text        not null default '' check (length(body) <= 4000),
    updated_at   timestamptz not null default now(),
    primary key (coach_id, candidate_id)
);

alter table coach.coaches enable row level security;
alter table coach.formats enable row level security;
alter table coach.availability enable row level security;
alter table coach.bookings enable row level security;
alter table coach.shares enable row level security;
alter table coach.exercises enable row level security;
alter table coach.messages enable row level security;
alter table coach.reviews enable row level security;
alter table coach.notes enable row level security;

-- Approved coaches are public; a coach sees their own application; the admin sees them all.
create policy coaches_read on coach.coaches for select to ${app_role}
    using (status = 'approved' or user_id = platform.uid() or platform.role() in ('admin', 'system'));
create policy coaches_apply on coach.coaches for insert to ${app_role}
    with check (platform.role() = 'system' or (user_id = platform.uid() and status = 'pending'
        and not identity_ok and not background_ok and decided_at is null));
create policy coaches_update on coach.coaches for update to ${app_role}
    using (user_id = platform.uid() or platform.role() in ('admin', 'system'))
    with check (user_id = platform.uid() or platform.role() in ('admin', 'system'));
create policy coaches_delete on coach.coaches for delete to ${app_role} using (platform.role() = 'system');

create policy formats_read on coach.formats for select to ${app_role} using (true);
create policy formats_own on coach.formats for all to ${app_role}
    using (coach_id = platform.uid() or platform.role() = 'system')
    with check (coach_id = platform.uid() or platform.role() = 'system');
create policy availability_read on coach.availability for select to ${app_role} using (true);
create policy availability_own on coach.availability for all to ${app_role}
    using (coach_id = platform.uid() or platform.role() = 'system')
    with check (coach_id = platform.uid() or platform.role() = 'system');

create policy bookings_parties on coach.bookings for all to ${app_role}
    using (candidate_id = platform.uid() or coach_id = platform.uid() or platform.role() in ('admin', 'system'))
    with check (candidate_id = platform.uid() or coach_id = platform.uid() or platform.role() in ('admin', 'system'));

create policy shares_read on coach.shares for select to ${app_role}
    using (candidate_id = platform.uid() or coach_id = platform.uid() or platform.role() = 'system');
create policy shares_candidate on coach.shares for all to ${app_role}
    using (candidate_id = platform.uid() or platform.role() = 'system')
    with check (candidate_id = platform.uid() or platform.role() = 'system');

create policy exercises_parties on coach.exercises for all to ${app_role}
    using (coach_id = platform.uid() or (candidate_id = platform.uid() and status <> 'draft') or platform.role() = 'system')
    with check (coach_id = platform.uid() or candidate_id = platform.uid() or platform.role() = 'system');

create policy messages_parties on coach.messages for select to ${app_role}
    using (coach_id = platform.uid() or candidate_id = platform.uid() or platform.role() = 'system');
create policy messages_send on coach.messages for insert to ${app_role}
    with check (sender_id = platform.uid() and (coach_id = platform.uid() or candidate_id = platform.uid()));
create policy messages_read_mark on coach.messages for update to ${app_role}
    using (coach_id = platform.uid() or candidate_id = platform.uid())
    with check (coach_id = platform.uid() or candidate_id = platform.uid());
create policy messages_system on coach.messages for delete to ${app_role} using (platform.role() = 'system');

create policy reviews_read on coach.reviews for select to ${app_role}
    using (not hidden or coach_id = platform.uid() or candidate_id = platform.uid() or platform.role() in ('admin', 'system'));
create policy reviews_write on coach.reviews for all to ${app_role}
    using (candidate_id = platform.uid() or coach_id = platform.uid() or platform.role() in ('admin', 'system'))
    with check (candidate_id = platform.uid() or coach_id = platform.uid() or platform.role() in ('admin', 'system'));

create policy notes_own on coach.notes for all to ${app_role}
    using (coach_id = platform.uid() or platform.role() = 'system')
    with check (coach_id = platform.uid() or platform.role() = 'system');

-- A coach changes their profile; the status and the admin's check change only through the admin or the system.
create function coach.guard_coach_update() returns trigger
    language plpgsql as
$$
begin
    if platform.role() not in ('admin', 'system') and (
        new.status is distinct from old.status or new.identity_ok is distinct from old.identity_ok
            or new.background_ok is distinct from old.background_ok or new.call_at is distinct from old.call_at
            or new.decision_note is distinct from old.decision_note or new.decided_at is distinct from old.decided_at
            or new.user_id is distinct from old.user_id) then
        raise exception 'only the admin decides on a coach' using errcode = '42501';
    end if;
    return new;
end
$$;
create trigger coaches_guard before update on coach.coaches
    for each row execute function coach.guard_coach_update();

-- Money: a booking starts unpaid; only the system records a payment, a refund or a dispute. The
-- candidate may cancel; the coach confirms, declines or closes the session.
create function coach.guard_booking() returns trigger
    language plpgsql as
$$
declare
    me uuid := platform.uid();
begin
    if platform.role() in ('admin', 'system') then
        return new;
    end if;
    if tg_op = 'INSERT' then
        if new.status <> 'awaiting_payment' or new.order_id is not null or new.paid_at is not null
            or new.candidate_id is distinct from me or new.program_id is not null then
            raise exception 'a booking starts unpaid' using errcode = '42501';
        end if;
        return new;
    end if;
    if new.order_id is distinct from old.order_id or new.paid_at is distinct from old.paid_at
        or new.price_millimes <> old.price_millimes or new.coach_id <> old.coach_id
        or new.candidate_id <> old.candidate_id or new.starts_at <> old.starts_at or new.minutes <> old.minutes
        or new.program_id is distinct from old.program_id or new.dispute is distinct from old.dispute then
        raise exception 'only the system changes a payment' using errcode = '42501';
    end if;
    if new.status is distinct from old.status and not (
        (me = old.candidate_id and new.status = 'cancelled' and old.status in ('awaiting_payment', 'requested', 'confirmed'))
            or (me = old.coach_id and ((old.status = 'requested' and new.status in ('confirmed', 'declined'))
            or (old.status = 'confirmed' and new.status in ('done', 'declined'))))) then
        raise exception 'this change of status is not allowed' using errcode = '42501';
    end if;
    if me is distinct from old.coach_id and (new.meeting_url is distinct from old.meeting_url
        or new.report is distinct from old.report or new.report_shared_at is distinct from old.report_shared_at
        or new.confirmed_at is distinct from old.confirmed_at) then
        raise exception 'only the coach writes this' using errcode = '42501';
    end if;
    return new;
end
$$;
create trigger bookings_guard before insert or update on coach.bookings
    for each row execute function coach.guard_booking();

-- The candidate writes the stars and the text; the coach replies once and may flag; the admin hides.
create function coach.guard_review() returns trigger
    language plpgsql as
$$
begin
    if platform.role() in ('admin', 'system') then
        return new;
    end if;
    if new.coach_id is distinct from old.coach_id or new.candidate_id is distinct from old.candidate_id
        or new.booking_id is distinct from old.booking_id or new.hidden is distinct from old.hidden then
        raise exception 'not allowed' using errcode = '42501';
    end if;
    if platform.uid() = old.coach_id and (new.stars is distinct from old.stars or new.text is distinct from old.text) then
        raise exception 'a coach never changes a review' using errcode = '42501';
    end if;
    if platform.uid() = old.candidate_id and (new.reply is distinct from old.reply or new.flagged is distinct from old.flagged) then
        raise exception 'only the coach replies' using errcode = '42501';
    end if;
    return new;
end
$$;
create trigger reviews_guard before update on coach.reviews
    for each row execute function coach.guard_review();

grant select, insert, update, delete on coach.coaches, coach.formats, coach.availability, coach.bookings, coach.shares,
    coach.exercises, coach.messages, coach.reviews, coach.notes to ${app_role};

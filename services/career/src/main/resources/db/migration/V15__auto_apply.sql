-- « Candidatures automatiques »: the person's settings and their CV as a PDF (the mails carry it), then each offer the
-- daily run picked, with its letter. An offer that gives an address is answered by e-mail: the mail waits for the person
-- (« Je relis avant l’envoi ») or leaves at once from their own Gmail (« Envoi automatique »; account sends it, with the
-- gmail.send scope only). An offer without an address gets its letter ready, and the person applies on its site.
create table career.auto_apply
(
    user_id       uuid primary key,
    enabled       boolean     not null default false,
    mode          text        not null default 'review' check (mode in ('review', 'auto')),
    per_day       int         not null default 3 check (per_day between 1 and 10),
    hour          int         not null default 9 check (hour between 0 and 23),
    zone          text        not null default 'tunisia' check (zone in ('tunisia', 'all')),
    without_email boolean     not null default true,
    keywords      jsonb       not null default '[]'::jsonb
        check (jsonb_typeof(keywords) = 'array' and pg_column_size(keywords) < 4000),
    cities        jsonb       not null default '[]'::jsonb
        check (jsonb_typeof(cities) = 'array' and pg_column_size(cities) < 4000),
    contracts     jsonb       not null default '[]'::jsonb
        check (jsonb_typeof(contracts) = 'array' and pg_column_size(contracts) < 1000),
    lang          text        not null default 'offer' check (lang in ('offer', 'fr', 'en')),
    cv_pdf        bytea check (octet_length(cv_pdf) <= 2097152),
    cv_pdf_name   text check (length(cv_pdf_name) <= 160),
    cv_pdf_at     timestamptz,
    running_since timestamptz,
    last_run_on   date,
    last_run_at   timestamptz,
    last_result   jsonb check (pg_column_size(last_result) < 4000),
    updated_at    timestamptz not null default now(),
    check ((cv_pdf is null) = (cv_pdf_name is null))
);
create index auto_apply_due_idx on career.auto_apply (hour) where enabled;

create table career.auto_apply_items
(
    id             uuid primary key     default gen_random_uuid(),
    user_id        uuid        not null,
    job_id         uuid references career.jobs (id) on delete set null,
    application_id uuid references career.applications (id) on delete set null,
    channel        text        not null check (channel in ('mail', 'site')),
    title          text        not null check (length(title) between 1 and 200),
    company        text        not null default '' check (length(company) <= 160),
    url            text check (length(url) <= 800),
    to_email       text check (length(to_email) between 3 and 254),
    subject        text check (length(subject) between 1 and 200),
    body           text        not null check (length(body) between 1 and 8000),
    -- Facts of the letter that the CV and the profile do not show: the person checks them before anything leaves.
    check_words    jsonb       not null default '[]'::jsonb
        check (jsonb_typeof(check_words) = 'array' and pg_column_size(check_words) < 4000),
    status         text        not null default 'review' check (status in ('review', 'sending', 'sent', 'skipped', 'failed')),
    error          text check (length(error) <= 200),
    message_id     text check (length(message_id) <= 100),
    created_at     timestamptz not null default now(),
    decided_at     timestamptz,
    sent_at        timestamptz,
    check (channel = 'site' or (to_email is not null and subject is not null))
);
create unique index auto_apply_items_job_key on career.auto_apply_items (user_id, job_id) where job_id is not null;
create index auto_apply_items_user_idx on career.auto_apply_items (user_id, created_at desc);
create index auto_apply_items_job_idx on career.auto_apply_items (job_id);
create index auto_apply_items_application_idx on career.auto_apply_items (application_id);

alter table career.auto_apply enable row level security;
alter table career.auto_apply_items enable row level security;
create policy auto_apply_own on career.auto_apply for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');
create policy auto_apply_items_own on career.auto_apply_items for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');
grant select, insert, update, delete on career.auto_apply, career.auto_apply_items to ${app_role};

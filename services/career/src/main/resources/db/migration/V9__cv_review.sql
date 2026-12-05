-- Lot CV-4 « Revue et corrections »: the reviews of a CV. One review per CV version and per request
-- (language, target role, pasted job description): asking again for the same version reads it here,
-- without a second AI call. A review whose AI part failed (ai_ok false) is asked again next time.
-- The CV deleted, or the account closed (its CVs deleted), its reviews go with it (cascade).

create table career.cv_reviews
(
    id           uuid primary key     default gen_random_uuid(),
    user_id      uuid        not null,
    cv_id        uuid        not null,
    cv_version   int         not null,
    request_key  text        not null check (length(request_key) = 64),
    lang         text        not null check (lang in ('fr', 'en')),
    target_role  text check (length(target_role) <= 120),
    job_excerpt  text check (length(job_excerpt) <= 200),
    ai_ok        boolean     not null,
    result       jsonb       not null check (pg_column_size(result) < 200000),
    decisions    jsonb       not null default '{}'::jsonb check (pg_column_size(decisions) < 50000),
    applied_at   timestamptz,
    created_at   timestamptz not null default now(),
    foreign key (cv_id, user_id) references career.cvs (id, user_id) on delete cascade,
    unique (cv_id, cv_version, request_key)
);
create index cv_reviews_user_idx on career.cv_reviews (user_id);
create index cv_reviews_cv_idx on career.cv_reviews (cv_id, created_at desc);

alter table career.cv_reviews enable row level security;

create policy cv_reviews_own on career.cv_reviews for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');

grant select, insert, update, delete on career.cv_reviews to ${app_role};

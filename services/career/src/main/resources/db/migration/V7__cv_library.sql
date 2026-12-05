-- Lot CV-1 « Mes CV »: several CVs per candidate, each with a name, a target (role, sector), an optional
-- linked application or offer, and its own versions. One primary CV per candidate: /api/career/cv and
-- /internal/cvs/{userId} serve it. The CV a candidate had becomes their primary CV, with its versions.

alter table career.cvs add column id uuid not null default gen_random_uuid();
alter table career.cvs add column name text;
alter table career.cvs add column target_role text check (length(target_role) <= 120);
alter table career.cvs add column sector text check (length(sector) <= 80);
alter table career.cvs add column application_id uuid references career.applications (id) on delete set null;
alter table career.cvs add column job_id uuid references career.jobs (id) on delete set null;
alter table career.cvs add column is_primary boolean not null default false;
alter table career.cvs add column created_at timestamptz not null default now();

-- The existing CV: « Mon CV », primary, aimed at the role of the profile.
update career.cvs c
set name        = 'Mon CV',
    is_primary  = true,
    created_at  = c.updated_at,
    target_role = (select left(nullif(btrim(p.doc ->> 'target'), ''), 120) from career.profiles p where p.user_id = c.user_id);

alter table career.cvs alter column name set not null;
alter table career.cvs add constraint cvs_name_check check (length(name) between 1 and 80);
alter table career.cvs drop constraint cvs_pkey;
alter table career.cvs add primary key (id);
-- A version always belongs to a CV of the same candidate (see the foreign key below).
alter table career.cvs add constraint cvs_id_user_key unique (id, user_id);
create unique index cvs_primary_key on career.cvs (user_id) where is_primary;
create index cvs_user_idx on career.cvs (user_id, updated_at desc);
create index cvs_application_idx on career.cvs (application_id) where application_id is not null;
create index cvs_job_idx on career.cvs (job_id) where job_id is not null;

alter table career.cv_versions add column cv_id uuid;
update career.cv_versions v set cv_id = c.id from career.cvs c where c.user_id = v.user_id;
-- Versions without a CV any more (none expected): nothing to show them in.
delete from career.cv_versions where cv_id is null;
alter table career.cv_versions alter column cv_id set not null;
alter table career.cv_versions add constraint cv_versions_cv_fkey
    foreign key (cv_id, user_id) references career.cvs (id, user_id) on delete cascade;
alter table career.cv_versions drop constraint cv_versions_user_id_n_key;
alter table career.cv_versions add constraint cv_versions_cv_id_n_key unique (cv_id, n);
create index cv_versions_user_idx on career.cv_versions (user_id);

-- Row-level security stays as in V1: cvs_own and cv_versions_own (user_id = platform.uid() or system).

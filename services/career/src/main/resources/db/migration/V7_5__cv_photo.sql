-- Lot CV-2: the candidate's photo for the CV, optional. One per candidate, at most 300 KB, JPEG or PNG.
-- Kept apart from the CV tree: never in a version, never sent to the AI.
create table career.photos
(
    user_id    uuid primary key,
    mime       text        not null check (mime in ('image/jpeg', 'image/png')),
    bytes      bytea       not null check (octet_length(bytes) between 1 and 307200),
    updated_at timestamptz not null default now()
);

alter table career.photos enable row level security;
create policy photos_own on career.photos for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');
grant select, insert, update, delete on career.photos to ${app_role};

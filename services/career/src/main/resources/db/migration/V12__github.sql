-- CV-3 « Progresser », GitHub projects: the public repositories a candidate chose, read through GitHub's
-- REST API from the GitHub account linked to their nextrole account, the project entry offered to the
-- profile (added only once they accept) and the review. Account closing deletes the rows
-- (ProfileRepository.deleteEverythingOf).

create table career.github_repos
(
    user_id         uuid        not null,
    repo_id         bigint      not null check (repo_id > 0),
    name            text        not null check (length(name) between 1 and 100),
    snapshot        jsonb       not null check (pg_column_size(snapshot) < 200000),
    proposal_status text        not null default 'offered' check (proposal_status in ('offered', 'added', 'declined')),
    entry_title     text check (length(entry_title) <= 160),
    in_cv           boolean     not null default false,
    review          jsonb check (pg_column_size(review) < 100000),
    read_at         timestamptz not null default now(),
    reviewed_at     timestamptz,
    primary key (user_id, repo_id)
);
create unique index github_repos_name_key on career.github_repos (user_id, lower(name));

alter table career.github_repos enable row level security;
create policy github_repos_own on career.github_repos for all to ${app_role}
    using (user_id = platform.uid() or platform.role() = 'system')
    with check (user_id = platform.uid() or platform.role() = 'system');

grant select, insert, update, delete on career.github_repos to ${app_role};

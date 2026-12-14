-- Request of 2026-12-14, parts 3 to 5: questions drawn from one offer, an answer read as a recruiter would, and a public
-- GitHub repository as proof. One list of questions per person, still: an offer's question is never asked twice elsewhere.

-- 1. application_id and need: the offer a question comes from, and the words of the offer it is about.
--    thread: the follow-ups of one answer, in order: [{"kind","question","choices":[{"value","label"}],"answer","skipped"}].
--    repo: what was read in the repository given as proof, as shown to the person before they say yes.
alter table career.cv_target_questions
    add column application_id uuid references career.applications (id) on delete set null,
    add column need           text check (length(need) <= 80),
    add column thread         jsonb not null default '[]'::jsonb check (pg_column_size(thread) < 20000),
    add column repo           jsonb check (pg_column_size(repo) < 40000);
create index cv_target_questions_application_idx on career.cv_target_questions (application_id) where application_id is not null;

alter table career.cv_target_questions drop constraint cv_target_questions_kind_check;
alter table career.cv_target_questions add constraint cv_target_questions_kind_check
    check (kind in ('entry', 'skill', 'language', 'fact', 'type'));
-- A proposal now holds the lines written for the CV
alter table career.cv_target_questions drop constraint cv_target_questions_proposal_check;
alter table career.cv_target_questions add constraint cv_target_questions_proposal_check check (pg_column_size(proposal) < 40000);

-- When the questions of an offer were looked for: an offer whose needs the CV already shows has none, and is not asked again.
alter table career.applications
    add column questions_at timestamptz;

-- 2. A repository may belong to someone else (a team, a client): it is proof of a project, never « mon dépôt ».
alter table career.github_repos
    add column own      boolean not null default true,
    add column analysis jsonb check (pg_column_size(analysis) < 40000);
drop index career.github_repos_name_key;
create unique index github_repos_name_key on career.github_repos (user_id, lower(name)) where own;

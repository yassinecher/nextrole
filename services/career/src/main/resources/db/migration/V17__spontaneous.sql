-- « Candidature spontanée »: write to a company that has published no suitable offer, when what it does fits the person.

-- 1. The company: what its own site says it does (activity, technologies, jobs it names), read once and shared by every
--    member; and the addresses found through a web search, kept only with the page that shows them.
alter table career.company_sites
    drop constraint company_sites_site_source_check,
    add constraint company_sites_site_source_check
        check (site_source in ('offer', 'keejob', 'linkedin', 'wikidata', 'name', 'web')),
    -- {"industry": "...", "about": "...", "technologies": [...], "roles": [...], "pages": [...]}
    add column profile    jsonb check (pg_column_size(profile) < 12000),
    add column profile_at timestamptz;
alter table career.company_contacts
    drop constraint company_contacts_source_kind_check,
    add constraint company_contacts_source_kind_check check (source_kind in ('offer', 'site', 'web'));

-- How many web searches were made this month: the provider's free allowance is never passed.
create table career.web_searches
(
    month text primary key check (length(month) = 7),
    n     int not null default 0 check (n >= 0)
);
alter table career.web_searches enable row level security;
create policy web_searches_system on career.web_searches for all to ${app_role}
    using (platform.role() = 'system') with check (platform.role() = 'system');
grant select, insert, update, delete on career.web_searches to ${app_role};

-- 2. The application itself: an answer to a published offer, or a spontaneous one.
alter table career.applications
    drop constraint applications_source_check,
    add constraint applications_source_check check (source in ('pasted', 'search', 'spontaneous'));
alter table career.auto_apply_items
    add column type text not null default 'offer' check (type in ('offer', 'spontaneous'));
-- Off until the person asks for it; even then, a spontaneous mail always waits for their yes.
alter table career.auto_apply
    add column spontaneous boolean not null default false;

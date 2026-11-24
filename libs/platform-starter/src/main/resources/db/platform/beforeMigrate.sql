-- Runs before every migration of every service (Flyway callback), as the database owner.
-- Who the connection works for: set on every connection by RlsDataSource, read by the policies.
-- ${app_role} is the service's application role (NOBYPASSRLS): every policy applies to it.

create schema if not exists platform;
grant usage on schema platform to ${app_role};

create or replace function platform.uid() returns uuid
    language sql stable
as $$ select nullif(current_setting('app.user_id', true), '')::uuid $$;

create or replace function platform.role() returns text
    language sql stable
as $$ select coalesce(nullif(current_setting('app.role', true), ''), 'anon') $$;

grant execute on function platform.uid() to ${app_role};
grant execute on function platform.role() to ${app_role};

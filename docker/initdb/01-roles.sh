#!/bin/sh
# Runs once, when the database volume is created.
# nr_owner owns the schemas and runs the Flyway migrations.
# nr_app is the runtime role: no superuser, no BYPASSRLS, so row-level security applies.
set -eu

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres \
  -v owner_pw="$NR_OWNER_PASSWORD" -v app_pw="$NR_APP_PASSWORD" <<'SQL'
CREATE ROLE nr_owner LOGIN PASSWORD :'owner_pw';
CREATE ROLE nr_app LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD :'app_pw';
CREATE DATABASE nextrole OWNER nr_owner;
CREATE DATABASE nextrole_test OWNER nr_owner;
REVOKE ALL ON DATABASE nextrole FROM PUBLIC;
REVOKE ALL ON DATABASE nextrole_test FROM PUBLIC;
GRANT CONNECT, TEMPORARY ON DATABASE nextrole TO nr_app;
GRANT CONNECT, TEMPORARY ON DATABASE nextrole_test TO nr_app;
SQL

for db in nextrole nextrole_test; do
  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$db" <<'SQL'
ALTER SCHEMA public OWNER TO nr_owner;
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO nr_app;
CREATE EXTENSION IF NOT EXISTS pgcrypto;
SQL
done

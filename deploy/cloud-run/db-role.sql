-- The role the server connects as. Run as the owner of the tables, after the migrations; safe to repeat.
--   psql -v app=<role>, its password in the environment variable APPPW
\set ON_ERROR_STOP on
\getenv pw APPPW
select format('create role %I login', :'app') where not exists (select from pg_roles where rolname = :'app') \gexec
begin;
alter role :"app" password :'pw';
grant usage on schema public to :"app";
grant select, insert, update, delete on all tables in schema public to :"app";
grant usage, select on all sequences in schema public to :"app";
-- Tables of later migrations
alter default privileges in schema public grant select, insert, update, delete on tables to :"app";
alter default privileges in schema public grant usage, select on sequences to :"app";
-- The audit log is only added to and read; the migration history is none of the server's business
revoke all on audit_log, flyway_schema_history from :"app";
grant select, insert on audit_log to :"app";
-- Refuse to go on if the role could still get around this
select (has_table_privilege(:'app', 'audit_log', 'update') or has_table_privilege(:'app', 'audit_log', 'delete')
     or has_table_privilege(:'app', 'audit_log', 'truncate') or has_schema_privilege(:'app', 'public', 'create')
     or (select rolsuper or rolcreaterole or rolcreatedb or rolbypassrls from pg_roles where rolname = :'app')
     or exists (select from pg_auth_members where member = (select oid from pg_roles where rolname = :'app'))
     or exists (select from pg_class where relowner = (select oid from pg_roles where rolname = :'app'))) as too_much \gset
\if :too_much
  \warn 'The server role has more rights than intended'
  rollback;
  select 1/0;
\endif
commit;

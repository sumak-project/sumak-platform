\set ON_ERROR_STOP on

CREATE ROLE identity_owner NOLOGIN;
-- PostgreSQL 16: the non-superuser administrator needs explicit membership to
-- create the database for this owner and to change its default privileges.
GRANT identity_owner TO CURRENT_USER WITH INHERIT TRUE, SET TRUE;
CREATE ROLE identity_migration LOGIN PASSWORD :'identity_migration_password' NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT;
CREATE ROLE identity_runtime LOGIN PASSWORD :'identity_runtime_password' NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT;
CREATE DATABASE sumak_identity OWNER identity_owner;
\connect sumak_identity
REVOKE CONNECT, TEMPORARY ON DATABASE sumak_identity FROM PUBLIC;
GRANT CONNECT ON DATABASE sumak_identity TO identity_migration, identity_runtime;
GRANT identity_owner TO identity_migration;
ALTER DEFAULT PRIVILEGES FOR ROLE identity_owner IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO identity_runtime;
ALTER DEFAULT PRIVILEGES FOR ROLE identity_owner IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO identity_runtime;

\connect postgres
CREATE ROLE config_owner NOLOGIN;
GRANT config_owner TO CURRENT_USER WITH INHERIT TRUE, SET TRUE;
CREATE ROLE config_migration LOGIN PASSWORD :'config_migration_password' NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT;
CREATE ROLE config_runtime LOGIN PASSWORD :'config_runtime_password' NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT;
CREATE DATABASE sumak_config OWNER config_owner;
\connect sumak_config
REVOKE CONNECT, TEMPORARY ON DATABASE sumak_config FROM PUBLIC;
GRANT CONNECT ON DATABASE sumak_config TO config_migration, config_runtime;
GRANT config_owner TO config_migration;
ALTER DEFAULT PRIVILEGES FOR ROLE config_owner IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO config_runtime;
ALTER DEFAULT PRIVILEGES FOR ROLE config_owner IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO config_runtime;

\connect postgres
CREATE ROLE citizen_owner NOLOGIN;
GRANT citizen_owner TO CURRENT_USER WITH INHERIT TRUE, SET TRUE;
CREATE ROLE citizen_migration LOGIN PASSWORD :'citizen_migration_password' NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT;
CREATE ROLE citizen_runtime LOGIN PASSWORD :'citizen_runtime_password' NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT;
CREATE DATABASE sumak_citizen OWNER citizen_owner;
\connect sumak_citizen
REVOKE CONNECT, TEMPORARY ON DATABASE sumak_citizen FROM PUBLIC;
GRANT CONNECT ON DATABASE sumak_citizen TO citizen_migration, citizen_runtime;
GRANT citizen_owner TO citizen_migration;
ALTER DEFAULT PRIVILEGES FOR ROLE citizen_owner IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO citizen_runtime;
ALTER DEFAULT PRIVILEGES FOR ROLE citizen_owner IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO citizen_runtime;


\connect postgres
CREATE ROLE notification_owner NOLOGIN;
GRANT notification_owner TO CURRENT_USER WITH INHERIT TRUE, SET TRUE;
CREATE ROLE notification_migration LOGIN PASSWORD :'notification_migration_password' NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT;
CREATE ROLE notification_runtime LOGIN PASSWORD :'notification_runtime_password' NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT;
CREATE DATABASE sumak_notification OWNER notification_owner;
\connect sumak_notification
REVOKE CONNECT, TEMPORARY ON DATABASE sumak_notification FROM PUBLIC;
GRANT CONNECT ON DATABASE sumak_notification TO notification_migration, notification_runtime;
GRANT notification_owner TO notification_migration;
ALTER DEFAULT PRIVILEGES FOR ROLE notification_owner IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO notification_runtime;
ALTER DEFAULT PRIVILEGES FOR ROLE notification_owner IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO notification_runtime;

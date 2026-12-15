\set ON_ERROR_STOP on
\getenv migrator_password FLOWFORGE_MIGRATION_PASSWORD
\getenv runtime_password FLOWFORGE_DB_PASSWORD

CREATE ROLE flowforge_runtime NOLOGIN;
CREATE ROLE flowforge_migrator LOGIN PASSWORD :'migrator_password';
CREATE ROLE flowforge_app LOGIN PASSWORD :'runtime_password' IN ROLE flowforge_runtime;

SELECT format('REVOKE ALL ON DATABASE %I FROM PUBLIC', current_database()) \gexec
SELECT format('GRANT CONNECT ON DATABASE %I TO flowforge_app, flowforge_migrator', current_database()) \gexec
CREATE SCHEMA flowforge AUTHORIZATION flowforge_migrator;

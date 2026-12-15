\set ON_ERROR_STOP on

SELECT format(
    'SELECT %L || ''|'' || count(*) || ''|'' || md5(coalesce(string_agg(doc, chr(10) ORDER BY doc), ''''))
     FROM (SELECT to_jsonb(r)::text AS doc FROM flowforge.%I r) s',
    tablename, tablename)
FROM pg_tables
WHERE schemaname = 'flowforge'
ORDER BY tablename
\gexec

-- Check expressions can be rendered with extra casts after dump/restore.
-- Compare their identity and validation state, and compare key definitions verbatim.
SELECT concat_ws('|', 'CONSTRAINT', relname, conname, contype, convalidated,
    CASE WHEN contype <> 'c' THEN pg_get_constraintdef(c.oid) END)
FROM pg_constraint c
JOIN pg_class r ON r.oid = c.conrelid
JOIN pg_namespace n ON n.oid = r.relnamespace
WHERE n.nspname = 'flowforge'
ORDER BY relname, conname;

SELECT concat_ws('|', 'GRANT', relname, relowner::regrole, relacl)
FROM pg_class c
JOIN pg_namespace n ON n.oid = c.relnamespace
WHERE n.nspname = 'flowforge' AND relkind IN ('r', 'S')
ORDER BY relname;

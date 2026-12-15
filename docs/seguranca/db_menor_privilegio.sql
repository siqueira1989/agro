-- =====================================================================
-- Usuário de runtime com privilégio mínimo (auditoria de segurança de 15/12/2026)
--
-- A aplicação passa a conectar como "agro_app": só SELECT/INSERT/UPDATE/DELETE nas tabelas e
-- USAGE nas sequências. Sem SUPERUSER, sem CREATEDB/CREATEROLE, sem DDL.
-- As migrações (DDL) rodam com o dono do esquema, via db.migration.user / db.migration.password.
--
-- Uso (como superusuário ou dono do esquema; a senha NÃO fica no script):
--   psql -U postgres -d agro -v senha="'<senha forte>'" -f db_menor_privilegio.sql
-- Depois, em agro.properties:
--   db.user=agro_app           db.password=<senha forte>
--   db.migration.user=postgres db.migration.password=<senha do dono>
-- Idempotente. Em produção, repita os GRANTs quando uma migração criar tabela nova
-- (os DEFAULT PRIVILEGES abaixo já cobrem as tabelas criadas pelo dono atual).
-- =====================================================================
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'agro_app') THEN
        CREATE ROLE agro_app LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT;
    END IF;
END $$;

ALTER ROLE agro_app PASSWORD :senha;

REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT CONNECT ON DATABASE agro TO agro_app;
GRANT USAGE ON SCHEMA public TO agro_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO agro_app;
GRANT USAGE, SELECT, UPDATE ON ALL SEQUENCES IN SCHEMA public TO agro_app;

ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO agro_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT USAGE, SELECT, UPDATE ON SEQUENCES TO agro_app;

-- A tabela de controle das migrações só precisa ser lida/escrita pelo migrador (dono).
REVOKE ALL ON TABLE public.schema_version FROM agro_app;

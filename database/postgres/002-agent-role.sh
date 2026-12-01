#!/bin/sh
set -eu

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" \
    --set=agent_user="$SMARTSHOP_POSTGRES_USER" <<'SQL'
\getenv agent_password SMARTSHOP_POSTGRES_PASSWORD
CREATE ROLE :"agent_user" LOGIN PASSWORD :'agent_password';
GRANT USAGE, CREATE ON SCHEMA public TO :"agent_user";
SQL

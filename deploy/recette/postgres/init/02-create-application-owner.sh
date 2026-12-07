#!/bin/bash
# Cree le compte de connexion du BACKEND au premier demarrage de PostgreSQL (recette, lot 2).
#
# Le super-utilisateur du conteneur (POSTGRES_USER) ne sert qu'a l'initialisation : le backend se
# connecte avec ce compte-ci, qui est proprietaire de la base "agencysuite" mais :
#   - NOSUPERUSER : pas de lecture des autres bases, pas de COPY ... PROGRAM, pas de CREATE EXTENSION
#                   sauf les extensions "de confiance" de PostgreSQL (btree_gist, migration V11) ;
#   - CREATEROLE  : exige par la migration V3, qui cree le role applicatif agencysuite_app (NOLOGIN,
#                   NOBYPASSRLS) puis fait "GRANT agencysuite_app TO CURRENT_USER" pour que le backend
#                   puisse faire SET ROLE a chaque connexion (Row Level Security) ;
#   - ni CREATEDB, ni REPLICATION, ni BYPASSRLS.
# Flyway utilise ce meme compte : les tables, fonctions et politiques lui appartiennent.
#
# Les valeurs passent par des variables psql (:"..." pour un identifiant, :'...' pour un litteral) :
# un mot de passe contenant une apostrophe ne casse pas la commande.
set -euo pipefail

: "${AGENCYSUITE_DB_USER:?AGENCYSUITE_DB_USER manquant}"
: "${AGENCYSUITE_DB_PASSWORD:?AGENCYSUITE_DB_PASSWORD manquant}"

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" \
    -v owner="$AGENCYSUITE_DB_USER" -v pw="$AGENCYSUITE_DB_PASSWORD" -v db="$POSTGRES_DB" <<'EOSQL'
CREATE ROLE :"owner" WITH LOGIN NOSUPERUSER CREATEROLE NOCREATEDB NOREPLICATION NOBYPASSRLS PASSWORD :'pw';
ALTER DATABASE :"db" OWNER TO :"owner";
EOSQL

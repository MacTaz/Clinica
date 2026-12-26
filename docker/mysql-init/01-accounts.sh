#!/bin/sh
# Creates the two database accounts of docs/SECURITY_SPEC.md 7.5 (control 4). Runs once, on an empty data volume.
#   clinica_owner  runs schema.sql: DDL rights, and the right to hand out table privileges
#   clinica_app    the running application: privileges are granted per table by grants.sql after the tables exist
# Passwords come from the environment (root .env, see .env.example); never write them in this file.
# Use letters and digits only in them, they are placed inside SQL text.
set -e

: "${CLINICA_OWNER_PASSWORD:?CLINICA_OWNER_PASSWORD is not set}"
: "${CLINICA_APP_PASSWORD:?CLINICA_APP_PASSWORD is not set}"

mysql -uroot -p"$MYSQL_ROOT_PASSWORD" <<SQL
CREATE USER IF NOT EXISTS 'clinica_owner'@'%' IDENTIFIED BY '${CLINICA_OWNER_PASSWORD}';
CREATE USER IF NOT EXISTS 'clinica_app'@'%' IDENTIFIED BY '${CLINICA_APP_PASSWORD}';

CREATE DATABASE IF NOT EXISTS clinica;
CREATE DATABASE IF NOT EXISTS clinica_test;
GRANT ALL PRIVILEGES ON clinica.* TO 'clinica_owner'@'%' WITH GRANT OPTION;
GRANT ALL PRIVILEGES ON clinica_test.* TO 'clinica_owner'@'%' WITH GRANT OPTION;
SQL

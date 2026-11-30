#!/bin/sh
# One MySQL instance, two logical databases, one user per service with access to its own database only.
set -e
mysql -uroot -p"$MYSQL_ROOT_PASSWORD" <<SQL
CREATE DATABASE IF NOT EXISTS ledgerflow_account DEFAULT CHARACTER SET utf8mb4;
CREATE DATABASE IF NOT EXISTS ledgerflow_transfer DEFAULT CHARACTER SET utf8mb4;
CREATE USER IF NOT EXISTS 'lf_account'@'%' IDENTIFIED BY '${ACCOUNT_DB_PASSWORD}';
CREATE USER IF NOT EXISTS 'lf_transfer'@'%' IDENTIFIED BY '${TRANSFER_DB_PASSWORD}';
GRANT ALL PRIVILEGES ON ledgerflow_account.* TO 'lf_account'@'%';
GRANT ALL PRIVILEGES ON ledgerflow_transfer.* TO 'lf_transfer'@'%';
FLUSH PRIVILEGES;
SQL

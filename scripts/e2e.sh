#!/usr/bin/env bash
# End-to-end checks against the Docker Compose stack (real MySQL, Redis, RocketMQ).
# Usage: docker compose up -d --build && ./scripts/e2e.sh
# Requires: curl, jq. Exits non-zero on the first failed check.
set -euo pipefail

ACC=${ACCOUNT_URL:-http://localhost:8081}
TRF=${TRANSFER_URL:-http://localhost:8082}
RUN=$(date +%s)
pass() { echo "PASS  $*"; }
fail() { echo "FAIL  $*"; exit 1; }

wait_up() {
  for _ in $(seq 1 60); do
    curl -fs "$1/actuator/health" >/dev/null 2>&1 && return 0
    sleep 3
  done
  fail "service $1 not healthy"
}

register_login() {
  curl -fs -X POST "$ACC/api/v1/auth/register" -H 'Content-Type: application/json' \
    -d "{\"username\":\"$1\",\"password\":\"password123\",\"email\":\"$1@example.com\"}" >/dev/null
  curl -fs -X POST "$ACC/api/v1/auth/login" -H 'Content-Type: application/json' \
    -d "{\"username\":\"$1\",\"password\":\"password123\"}" | jq -r .data.accessToken
}

create_account() {
  curl -fs -X POST "$ACC/api/v1/accounts" -H "Authorization: Bearer $1" -H 'Content-Type: application/json' \
    -d '{"accountName":"e2e"}' | jq -r .data.id
}

deposit() {
  curl -fs -X POST "$ACC/api/v1/accounts/$2/deposit" -H "Authorization: Bearer $1" -H 'Content-Type: application/json' \
    -d "{\"amount\":$3,\"requestId\":\"dep-$RUN-$2\"}" >/dev/null
}

balance() {
  curl -fs "$ACC/api/v1/accounts/$2" -H "Authorization: Bearer $1" | jq -r .data.balance
}

transfer() { # token from to amount requestId -> prints transferNo
  curl -s -X POST "$TRF/api/v1/transfers" -H "Authorization: Bearer $1" -H 'Content-Type: application/json' \
    -d "{\"fromAccountId\":$2,\"toAccountId\":$3,\"amount\":$4,\"requestId\":\"$5\"}" | jq -r .data.transferNo
}

wait_status() { # token transferNo expected
  for _ in $(seq 1 60); do
    s=$(curl -fs "$TRF/api/v1/transfers/$2" -H "Authorization: Bearer $1" | jq -r .data.status)
    [ "$s" = "$3" ] && return 0
    sleep 1
  done
  fail "transfer $2 expected $3, last status $s"
}

wait_up "$ACC"; wait_up "$TRF"; pass "both services healthy"

TA=$(register_login "e2ea$RUN"); TB=$(register_login "e2eb$RUN")
A=$(create_account "$TA"); B=$(create_account "$TB")
deposit "$TA" "$A" 100.00
pass "accounts $A/$B created, A funded with 100.00"

NO=$(transfer "$TA" "$A" "$B" 30.00 "trf-$RUN-1")
wait_status "$TA" "$NO" SUCCEEDED
[ "$(balance "$TA" "$A")" = "70.00" ] && [ "$(balance "$TB" "$B")" = "30.00" ] || fail "balances after transfer"
pass "transfer $NO SUCCEEDED, balances 70.00 / 30.00"

NO2=$(transfer "$TA" "$A" "$B" 30.00 "trf-$RUN-1")
[ "$NO2" = "$NO" ] || fail "duplicate requestId created a new transfer"
pass "duplicate requestId returned the same transfer"

NO3=$(transfer "$TA" "$A" "$B" 1000.00 "trf-$RUN-2")
wait_status "$TA" "$NO3" FAILED
[ "$(balance "$TA" "$A")" = "70.00" ] || fail "balance changed after rejected transfer"
pass "insufficient balance -> FAILED, balance unchanged"

NO4=$(transfer "$TB" "$A" "$B" 1.00 "trf-$RUN-3")
wait_status "$TB" "$NO4" FAILED
pass "transfer from someone else's account -> FAILED"

echo "--- fault: account-service down while a transfer is submitted"
docker compose stop account-service >/dev/null
NO5=$(transfer "$TA" "$A" "$B" 5.00 "trf-$RUN-4")
sleep 5
docker compose start account-service >/dev/null
wait_up "$ACC"
wait_status "$TA" "$NO5" SUCCEEDED
pass "transfer submitted during account-service outage completed after restart"

echo "--- reconciliation (needs an admin)"
docker compose exec -T mysql sh -c 'mysql -uroot -p"$MYSQL_ROOT_PASSWORD" ledgerflow_account' >/dev/null 2>&1 <<SQL
INSERT IGNORE INTO user_roles (user_id, role_id)
SELECT u.id, r.id FROM users u, roles r WHERE u.username = 'e2ea$RUN' AND r.role_code = 'ROLE_ADMIN';
SQL
TADMIN=$(curl -fs -X POST "$ACC/api/v1/auth/login" -H 'Content-Type: application/json' \
  -d "{\"username\":\"e2ea$RUN\",\"password\":\"password123\"}" | jq -r .data.accessToken)
DATE=$(curl -fs "$TRF/api/v1/transfers/$NO" -H "Authorization: Bearer $TA" | jq -r .data.businessDate)
R=$(curl -fs -X POST "$TRF/api/v1/admin/reconciliation/runs?date=$DATE" -H "Authorization: Bearer $TADMIN")
echo "$R" | jq -c '.data | {status, orderCount, postingCount, matchedCount, discrepancyCount}'
[ "$(echo "$R" | jq -r .data.status)" = "COMPLETED" ] || fail "reconciliation did not complete"
pass "reconciliation completed"

echo "All e2e checks passed."

#!/usr/bin/env bash
# LAB 9 Problem 2, Question 7: the test cases for the Payments service (team decision 14).
#
# 1. Create the tokens:   python3 scripts/make_test_tokens.py --private-key jwt-private.pem
# 2. Open a tunnel (separate terminal), either
#      through the gateway:  kubectl port-forward service/gateway-service 8080:8080   -> BASE_URL=http://localhost:8080
#      directly on the Pod:  kubectl port-forward service/payments-service 8085:8085  -> BASE_URL=http://localhost:8085
# 3. Run:                 BASE_URL=http://localhost:8080 ./scripts/test-jwt.sh
#
# Without Orders: deploy k8s/test/fake-orders.yml and run with
#   OWN_ORDER_ID=own-1 OTHER_ORDER_ID=other-1 POST_ORDER_ID=own-2 BASE_URL=http://localhost:8085 ./scripts/test-jwt.sh
# (POST_ORDER_ID: a PENDING_PAYMENT order of the customer; it becomes PAID, so use a new one for each run)
#
# Optional: OWN_ORDER_ID (an order of user-customer-1) and OTHER_ORDER_ID (an order of another user)
# to also test the ownership rule.

BASE_URL="${BASE_URL:-http://localhost:8080}"
TOKENS_DIR="${TOKENS_DIR:-tokens}"
pass=0
fail=0

call() {   # name, expected code(s) separated by "|", token file name (or "-" for none), path
  local name="$1" expected="$2" token="$3" path="$4" code
  if [ "$token" = "-" ]; then
    code=$(curl -s -o /dev/null -w '%{http_code}' "$BASE_URL$path")
  else
    code=$(curl -s -o /dev/null -w '%{http_code}' -H "Authorization: Bearer $(tr -d '\r\n' < "$TOKENS_DIR/$token.jwt")" "$BASE_URL$path")
  fi
  if [[ "|$expected|" == *"|$code|"* ]]; then
    printf 'PASS  %-52s expected %-8s got %s\n' "$name" "$expected" "$code"; pass=$((pass + 1))
  else
    printf 'FAIL  %-52s expected %-8s got %s\n' "$name" "$expected" "$code"; fail=$((fail + 1))
  fi
}

echo "Payments service tests on $BASE_URL"
echo "--- authentication (401)"
call "no token"                          401 -               /api/payments
call "token signed with another key"     401 bad-signature   /api/payments
call "expired token"                     401 expired         /api/payments
call "token for another audience"        401 wrong-audience  /api/payments
echo "--- authorization (403)"
call "CUSTOMER lists all payments"       403 customer        /api/payments
if [ -n "$OTHER_ORDER_ID" ]; then
  call "CUSTOMER reads a payment of another user" 403 customer "/api/payments/order/$OTHER_ORDER_ID"
fi
echo "--- allowed (200)"
call "ADMIN lists all payments"          200 admin           /api/payments
if [ -n "$OWN_ORDER_ID" ]; then
  call "CUSTOMER reads the payment of their own order" "200|404" customer "/api/payments/order/$OWN_ORDER_ID"
fi

if [ -n "$POST_ORDER_ID" ]; then
  echo "--- POST /api/payments"
  post() {   # name, expected code, token file name (or "-"), body
    local name="$1" expected="$2" token="$3" body="$4" code
    if [ "$token" = "-" ]; then
      code=$(curl -s -o /dev/null -w '%{http_code}' -X POST -H 'Content-Type: application/json' -d "$body" "$BASE_URL/api/payments")
    else
      code=$(curl -s -o /dev/null -w '%{http_code}' -X POST -H 'Content-Type: application/json' \
        -H "Authorization: Bearer $(tr -d '\r\n' < "$TOKENS_DIR/$token.jwt")" -d "$body" "$BASE_URL/api/payments")
    fi
    if [ "$code" = "$expected" ]; then
      printf 'PASS  %-52s expected %-8s got %s\n' "$name" "$expected" "$code"; pass=$((pass + 1))
    else
      printf 'FAIL  %-52s expected %-8s got %s\n' "$name" "$expected" "$code"; fail=$((fail + 1))
    fi
  }
  post "POST without token"                       401 -        "{\"orderId\":\"$POST_ORDER_ID\"}"
  if [ -n "$OTHER_ORDER_ID" ]; then
    post "CUSTOMER pays an order of another user"  403 customer "{\"orderId\":\"$OTHER_ORDER_ID\",\"method\":\"CARD\"}"
  fi
  post "CUSTOMER pays their own order"            201 customer "{\"orderId\":\"$POST_ORDER_ID\",\"method\":\"CARD\"}"
  post "CUSTOMER pays the same order again"       409 customer "{\"orderId\":\"$POST_ORDER_ID\",\"method\":\"CARD\"}"
fi

echo
echo "$pass passed, $fail failed"
[ "$fail" -eq 0 ]

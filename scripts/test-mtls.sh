#!/usr/bin/env bash
# LAB 9 Problem 3, Question 10: test the mTLS connection Payments -> Orders (stub), from Git Bash.
#
# Before: Secrets mtls-payments-service, mtls-orders-service and mtls-rogue exist,
#         k8s/test/orders-mtls-stub.yaml and k8s/deployment.yml (image 1.3) are applied,
#         k8s/test/mtls-test-pod.yaml is applied (Pod "mtls-test" Running).
# Run:    NS=default TOKEN_FILE=tokens/customer.jwt ./scripts/test-mtls.sh
# Note:   the token must be accepted by the jwt-public-key ConfigMap used by Payments.

NS="${NS:-default}"
TOKEN_FILE="${TOKEN_FILE:-tokens/customer.jwt}"
PAYMENTS_DEPLOY="${PAYMENTS_DEPLOY:-payments-deployment}"
export MSYS_NO_PATHCONV=1        # Git Bash must not rewrite /certs/... into C:/Program Files/Git/...

K="kubectl -n $NS"
pass=0; fail=0
ok()  { printf 'PASS  %s\n' "$1"; pass=$((pass + 1)); }
bad() { printf 'FAIL  %s\n' "$1"; fail=$((fail + 1)); }

TOKEN=$(tr -d '\r\n' < "$TOKEN_FILE") || exit 1
ORDER="o-pay-$(date +%s)"        # new order id on each run: the stub creates it at the first request

$K port-forward "svc/payments-service" 8085:8085 >/dev/null 2>&1 &
PF=$!
trap 'kill $PF 2>/dev/null' EXIT
sleep 4

echo "== 10a  valid and trusted client certificate (Payments -> Orders through mTLS)"
code1=$(curl -s -o /tmp/pay1.json -w '%{http_code}' -X POST http://localhost:8085/api/payments \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d "{\"orderId\":\"$ORDER\",\"method\":\"CARD\"}")
echo "   first POST  -> $code1  $(cat /tmp/pay1.json)"
[ "$code1" = "201" ] && ok "first payment 201" || bad "first payment expected 201, got $code1"
code2=$(curl -s -o /tmp/pay2.json -w '%{http_code}' -X POST http://localhost:8085/api/payments \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d "{\"orderId\":\"$ORDER\",\"method\":\"CARD\"}")
echo "   second POST -> $code2  $(cat /tmp/pay2.json)"
[ "$code2" = "409" ] && ok "same order again 409" || bad "same order again expected 409, got $code2"

echo "== stub log (must show CN=payments-service, GET then PATCH, token=yes)"
$K logs deploy/orders-mtls-stub --tail=6
$K logs deploy/orders-mtls-stub --tail=20 | grep -q "CN=payments-service PATCH /internal/orders/$ORDER/status token=yes" \
  && ok "stub saw CN=payments-service PATCH with the user's token" || bad "stub did not log the PATCH from payments-service"

echo "== 10b  no client certificate"
out=$($K exec mtls-test -- curl -sS --max-time 10 --cacert /certs/payments/ca.crt \
  "https://orders-service:8444/internal/orders/$ORDER" 2>&1); rc=$?
echo "   curl exit $rc: $out"
[ $rc -ne 0 ] && ok "refused without a client certificate" || bad "answered without a client certificate"

echo "== 10c  untrusted client certificate (same CN, signed by rogue-ca)"
out=$($K exec mtls-test -- curl -sS --max-time 10 --cacert /certs/rogue/ca.crt \
  --cert /certs/rogue/tls.crt --key /certs/rogue/tls.key \
  "https://orders-service:8444/internal/orders/$ORDER" 2>&1); rc=$?
echo "   curl exit $rc: $out"
[ $rc -ne 0 ] && ok "refused with an untrusted certificate" || bad "answered to an untrusted certificate"

echo "== plain HTTP on the mTLS port (encryption)"
out=$($K exec mtls-test -- curl -sS --max-time 10 "http://orders-service:8444/internal/orders/$ORDER" 2>&1); rc=$?
echo "   curl exit $rc: $out"
[ $rc -ne 0 ] && ok "plain HTTP refused" || bad "plain HTTP answered"

echo "== stub log after 10b / 10c (handshake refused lines)"
$K logs deploy/orders-mtls-stub --tail=4

echo
echo "$pass passed, $fail failed"
[ "$fail" -eq 0 ]

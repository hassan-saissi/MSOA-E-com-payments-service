# Payments service – JWT security (LAB 9, Problem 2)

The Payments service now verifies the identity and the role of every caller **by itself**, from the JWT
issued by the Auth service, without contacting Auth for each request. It applies the team decisions
(`LAB9_P2_Team_Decisions.pdf`).

## 1. What was added or changed

| File | Change |
|---|---|
| `src/main/java/com/msoa/payments/security/JwtAuthFilter.java` | JAX-RS filter on **every** request: reads `Authorization: Bearer`, verifies the token, answers **401** if it is not valid |
| `.../security/JwtVerifier.java` | RS256 only, signature checked with the public key (`nimbus-jose-jwt`); `none`, HS256 and any other algorithm are rejected |
| `.../security/ClaimsPolicy.java` | Checks `iss`, `aud`, `exp` (30 s tolerance), `nbf`, `sub`, and the `role` (CUSTOMER or ADMIN) |
| `.../security/PublicKeyLoader.java` | Reads the PEM public key; **refuses a private key** and keys under 2048 bits |
| `.../security/JwtSecurityContext.java` | Gives the resource the user id (`sub`) and the role |
| `.../security/ApiError.java` | The 401 / 403 body shared by all services: `{"error": "...", "message": "..."}` |
| `.../controller/PaymentResource.java` | Role and ownership rules (**403**), and forwards the user's token to the Orders service |
| `pom.xml` | `nimbus-jose-jwt` 9.40, JUnit 5 for the tests |
| `Dockerfile` | The image build skips the compilation of the tests (`-Dmaven.test.skip=true`) |
| `microprofile-config.properties` | `jwt.*` settings |
| `k8s/deployment.yml` | Mounts the ConfigMap `jwt-public-key` in `/etc/jwt`, `JWT_*` variables, image `1.2` |
| `scripts/make_test_tokens.py`, `scripts/test-jwt.sh` | The five test tokens and the test cases of Question 7 |
| `src/test/...` | Unit tests (`ClaimsPolicyTest`, `JwtVerifierTest`) |
| `payments_api_contract.md` | `Authorization` header, roles, 401 / 403 |

## 2. Endpoints and who may call them

No endpoint of Payments is public (decision 6). The only request accepted without a token is the CORS preflight `OPTIONS`.

| Endpoint | CUSTOMER | ADMIN | Notes |
|---|---|---|---|
| `GET /api/payments` | 403 | 200 | all payments of all customers |
| `GET /api/payments/order/{orderId}` | only own order | 200 | ownership is checked with the Orders service |
| `POST /api/payments` | only own order | 200 | the amount always comes from the order, never from the client |

| Situation | Result |
|---|---|
| No token, malformed token, bad signature, other algorithm, wrong issuer, wrong audience, expired | **401** + `WWW-Authenticate: Bearer` |
| Valid token, role not allowed or order of another user | **403** |
| No public key configured on the service | **500** (nothing is accepted: the service fails closed) |

### How ownership is checked
The `payments` table does not store the owner. For a CUSTOMER, Payments calls the Orders service with the
**same Authorization header** (decision 9). Orders applies its own ownership rule and answers 403 / 404, which Payments passes
on. In addition, if the order JSON carries its owner (`userId`, `user_id` or `customerId`), Payments compares it with
`sub` as strings (decision 2). Payments also forwards the token when it sets the order to `PAID`.

## 3. Configuration

| Property | Environment variable | Default |
|---|---|---|
| `jwt.public-key-path` | `JWT_PUBLIC_KEY_PATH` | `/etc/jwt/jwt-public.pem` |
| `jwt.issuer` | `JWT_ISSUER` | `auth-service` |
| `jwt.audience` | `JWT_AUDIENCE` | `payments-service` |
| `jwt.clock-skew-seconds` | `JWT_CLOCK_SKEW_SECONDS` | `30` |

The public key is read on the first request and kept in memory.

## 4. Deployment on the team cluster (namespace `msoa-labs`)

```bash
# once: work in the team namespace
kubectl get namespace msoa-labs || kubectl create namespace msoa-labs
kubectl config set-context --current --namespace=msoa-labs

# once per namespace: the PUBLIC key given by the Auth member (never the private one)
kubectl create configmap jwt-public-key --from-file=jwt-public.pem -n msoa-labs

# build and publish the new version, then deploy
docker build -t hassan514saissi/payments-service:1.2 .
docker push hassan514saissi/payments-service:1.2
kubectl apply -f k8s/deployment.yml -f k8s/service.yml
kubectl rollout status deployment/payments-deployment
```

If the ConfigMap does not exist, the Pods stay in `ContainerCreating`: this is intended (`kubectl describe pod` shows the missing ConfigMap).
CockroachDB (`k8s/cockroachdb`), the gateway and the HPA must be in the same namespace as Payments.

Check that the key is loaded (the log line appears on the first request):
```bash
kubectl logs -l app=payments-service --tail=20 | grep JWT
# [Payments][JWT] Public key loaded from /etc/jwt/jwt-public.pem (issuer=auth-service, audience=payments-service, clock skew=30s)
```

## 5. Tests (Question 7)

**Unit tests** (no cluster needed):
```bash
mvn test
```

**Cases through the gateway and directly on the service:**
```bash
# 1. tokens, signed with the private key of Auth (given to you for the tests; never commit it)
pip install pyjwt cryptography
python3 scripts/make_test_tokens.py --private-key jwt-private.pem

# 2a. through the gateway
kubectl port-forward service/gateway-service 8080:8080         # terminal 1
BASE_URL=http://localhost:8080 ./scripts/test-jwt.sh           # terminal 2

# 2b. directly on the service (the gateway is bypassed)
kubectl port-forward service/payments-service 8085:8085        # terminal 1
BASE_URL=http://localhost:8085 ./scripts/test-jwt.sh           # terminal 2
```
Add `OWN_ORDER_ID=<order of user-customer-1>` and `OTHER_ORDER_ID=<order of another user>` to also test ownership
(the tokens use `sub` = `user-customer-1`; change it with `--customer-id` to match a real user).

| Case | Expected |
|---|---|
| No token | 401 |
| Token signed with another key | 401 |
| Expired token | 401 |
| Token for another audience | 401 |
| CUSTOMER on `GET /api/payments` | 403 |
| CUSTOMER on the order of another user | 403 |
| ADMIN on `GET /api/payments` | 200 |

## 6. Team decisions applied in Payments

| # | Decision | In Payments |
|---|---|---|
| 1, 13 | RS256, algorithm pinned | `JwtVerifier` refuses every other algorithm before verifying |
| 2 | Claims, `sub` as a string | `ClaimsPolicy`; a numeric `sub` is rejected; ids compared as strings |
| 3 | Audience | the token must contain `payments-service` |
| 4 | Lifetime, 30 s tolerance | `exp` checked with `jwt.clock-skew-seconds=30` |
| 5 | Check in the gateway **and** in every service | `JwtAuthFilter` verifies again, even for a direct call |
| 6 | Public / protected | no public endpoint in Payments |
| 7 | Roles and ownership | role read from the token; ownership on `sub` |
| 8 | 401 / 403 and one body | `ApiError` |
| 9 | Forward the token to Orders | done for the order check and for the `PAID` update |
| 10 | Public key in a ConfigMap | mounted read-only in `/etc/jwt`; `*.pem` is in `.gitignore` |
| 11, 12 | Gateway and frontend unchanged | `CorsFilter` already allows the `authorization` header |

## 7. Points to confirm with the team

- **`GET /api/payments` is ADMIN only.** Decision 7 says a customer only sees their own payments; here a customer gets 403 on the full list. If the frontend needs a customer's own list, a new endpoint (or a `user_id` column in `payments`) is needed.
- **Owner field of an order.** The code looks for `userId`, `user_id` or `customerId` in the order returned by Orders; if none exists it relies on Orders answering 403. Check the real field name with the Orders owner.
- **Known weakness (decision 9):** during Problem 2, Orders accepts the `PAID` transition from the owner's forwarded token, so a customer could mark their own order `PAID` by calling Orders directly. It is closed in Problem 3 with mTLS.
- **`/health`** is a public endpoint in decision 6, but Payments has none (the Kubernetes probe is a TCP check).

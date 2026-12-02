# Payments service: registry client (API gateway)

> Module: Microservices Architecture (MSOA), Lab 5: API Gateway and Service Discovery
> Service: Payments (port 8085)

---

## 1. Purpose

On startup, Payments registers its own URL with the API gateway, so the gateway can route `/api/payments` to it without a hardcoded address.

| Item | Value |
|---|---|
| Logical name | `payments-service` |
| Gateway route | `/api/payments` |
| Service address | `http://127.0.0.1:8085` |
| Gateway | `http://127.0.0.1:8080` |

---

## 2. How it works

1. When the application is deployed, a listener starts the registry client in a background thread.
2. The client sends `POST /registry/register` to the gateway with the service `name` and `address`.
3. If the gateway does not confirm (no answer, connection refused, timeout, non-2xx status), the client retries after a random delay of **3 to 5 seconds**, as many times as needed.
4. When the gateway answers `200`, the client stops.

Registration never blocks the startup: Payments works even if the gateway is not running yet.

---

## 3. What was added

| Element | Role |
|---|---|
| `RegistryClient` | Sends the registration request and handles the retries |
| `RegistryStartupListener` | Starts the client at deployment and stops it at undeployment |
| `registry` and `gateway` properties in `microprofile-config.properties` | Name, address, gateway URL, retry delays |

No change is needed in `PaymentResource` or in `pom.xml`.

Configuration (each value can also be set with an environment variable, for example `GATEWAY_URL`):

| Property | Default |
|---|---|
| `service.name` | `payments-service` |
| `service.address` | `http://127.0.0.1:8085` |
| `gateway.url` | `http://127.0.0.1:8080` |
| `registry.retry.min-ms` / `registry.retry.max-ms` | `3000` / `5000` |
| `registry.request-timeout-ms` | `3000` |

---

## 4. Compatibility with the gateway (`server.js`)

| Point | Result |
|---|---|
| `POST /registry/register` with `name` and `address`, `200` on success | Matches what the client sends |
| Gateway looks up `payments-service` | Matches `service.name` |
| Route `/api/payments` | Matches the existing Payments path |
| `express.json()` only on the register route | POST bodies reach Payments intact |
| No CORS middleware in the gateway | No duplicate CORS headers |

The `orders.service.url` property in Payments is still a direct URL to Orders (`http://localhost:8084/api/orders`). To go through the gateway, set it to `http://127.0.0.1:8080/api/orders` once the gateway resolves `orders-service`.

---

## 5. How to test

1. Start Payments. The log shows `Registration attempt N failed ... Retrying in ... ms` while the gateway is down.
2. Start the gateway (`node server.js`). Within 5 seconds the log shows `Registered 'payments-service'` and the retries stop.
3. Check the registry: `GET http://localhost:8080/registry/services` returns `payments-service`.
4. Check the routing: `GET http://localhost:8080/api/payments` returns the same data as `GET http://localhost:8085/api/payments`.

The order does not matter: starting the gateway first works too.

---

## 6. Limitations

- The gateway registry is in memory. If the gateway restarts, Payments is forgotten and must be restarted to register again.
- The retry loop has no limit: it keeps trying until the gateway confirms.
- Tested with a mock gateway and API stand-ins, not inside Payara Micro.

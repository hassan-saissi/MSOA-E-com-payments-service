# Payments
* **Base URL (direct):** `http://localhost:8085/api`
* **Base URL (through the API Gateway):** `http://<gateway-host>:8080/api` (the gateway forwards `/api/payments/**` to this service and does not change the `Authorization` header)
* **Format:** every request body and response body is JSON (`application/json`).
* **Authentication:** **every endpoint is protected**. Send the JWT issued by the Auth service in the header `Authorization: Bearer <token>`. The service verifies the token itself (RS256 signature with the public key of Auth, `iss` = `auth-service`, `aud` contains `payments-service`, `exp` with a 30 s tolerance) and never contacts Auth. The former `X-API-KEY` header is no longer used.
* **Roles:** read from the `role` claim of the token: `CUSTOMER` or `ADMIN`. The user id is the `sub` claim.
* **Payment object**
```json
{
  "id": "string (e.g. pay-1a2b3c4d)",
  "orderId": "string",
  "amount": "number (double)",
  "method": "string (CARD | CASH)",
  "status": "string (SUCCESS | FAILED | PENDING | REFUNDED)",
  "createdAt": "string (ISO 8601 instant, e.g. 2026-11-26T13:13:58.200086100Z)"
}
```
Currently the service only produces the statuses `SUCCESS` and `FAILED`. `PENDING` and `REFUNDED` are accepted by the database but are not set by any endpoint.

* **Business error object** (400, 404, 409, 500, 502)
```json
{ "message": "string" }
```
* **Security error object** (401, 403; same body in every service of the platform)
```json
{ "error": "unauthorized | forbidden", "message": "string" }
```
  * **401 Unauthorized**: no token, malformed token, invalid signature, algorithm other than RS256, wrong issuer, audience that does not contain `payments-service`, expired token, or no subject. The response has the header `WWW-Authenticate: Bearer`.
  * **403 Forbidden**: the token is valid but the role is not allowed, or the order belongs to another user.
  * **500** `{ "error": "server_error", ... }`: the service has no public key configured (nothing is accepted in that case).

| Endpoint | Public? | Who may call it |
|---|---|---|
| `GET /payments` | No | `ADMIN` |
| `GET /payments/order/:orderId` | No | `ADMIN`, or the `CUSTOMER` who owns the order |
| `POST /payments` | No | The `CUSTOMER` who owns the order, or `ADMIN` |

The only request answered without a token is the CORS preflight `OPTIONS`.

**GET /payments**
----
  Returns all payments in the system. **ADMIN only.**
* **URL Params**  
  None
* **Data Params**  
  None
* **Headers**  
  `Authorization: Bearer <token>` (required)  
  `Content-Type: application/json`
* **Success Response:**  
  * **Code:** 200  
  **Content:** array of payment objects (empty array `[]` if there is none)  
```json
[
  { "<payment_object>" },
  { "<payment_object>" }
]
```
* **Error Response:**  
  * **Code:** 401  
  **Content:** `{ "error": "unauthorized", "message": "..." }`  
  OR  
  * **Code:** 403  
  **Content:** `{ "error": "forbidden", "message": "Only an administrator can list all payments" }`  
  OR  
  * **Code:** 500  
  **Content:** server error (for example the database is unreachable)

**GET /payments/order/:orderId**
----
  Returns the payment associated with the specified order ID. **ADMIN**, or the **CUSTOMER** who owns the order (checked with the Orders service, to which the user's token is forwarded).
* **URL Params**  
  *Required:* `orderId=[string]`
* **Data Params**  
  None
* **Headers**  
  `Authorization: Bearer <token>` (required)  
  `Content-Type: application/json`
* **Success Response:**  
  * **Code:** 200  
  **Content:** `{ "<payment_object>" }`
* **Error Response:**  
  * **Code:** 401  
  **Content:** `{ "error": "unauthorized", "message": "..." }`  
  OR  
  * **Code:** 403  
  **Content:** `{ "error": "forbidden", "message": "..." }` (role other than CUSTOMER/ADMIN, or the order belongs to another user)  
  OR  
  * **Code:** 404  
  **Content:** `{ "message": "Order not found" }` or `{ "message": "Payment not found for order <orderId>" }`  
  OR  
  * **Code:** 502  
  **Content:** `{ "message": "Orders service error" }`

**POST /payments**
----
  Pays an order. **CUSTOMER** who owns the order, or **ADMIN**. The service asks the Orders service for the order (forwarding the user's token), checks that it is awaiting payment, saves the payment, sets the order to `PAID` (token forwarded again), then publishes a `ShipmentRequested` message (RabbitMQ queue `shipping_requests`).  
  The amount is **always taken from the order total** (`total` field of the Orders service). Any `amount` or `status` sent by the client is ignored.
* **URL Params**  
  None
* **Headers**  
  `Authorization: Bearer <token>` (required)  
  `Content-Type: application/json`
* **Data Params**  
```json
{
  "orderId": "string (required)",
  "method": "string (optional, CARD or CASH, case-insensitive, default CARD)"
}
```
* **Success Response:**  
  * **Code:** 201 (Created)  
  **Content:** `{ "<payment_object>" }` with `status` = `SUCCESS`
* **Error Response:**  
  * **Code:** 401  
  **Content:** `{ "error": "unauthorized", "message": "..." }`  
  OR  
  * **Code:** 403  
  **Content:** `{ "error": "forbidden", "message": "..." }` (role other than CUSTOMER/ADMIN, or the order belongs to another user)  
  OR  
  * **Code:** 400  
  **Content:** `{ "message": "orderId is required" }`  
  OR  
  * **Code:** 400  
  **Content:** `{ "message": "Invalid payment method" }`  
  OR  
  * **Code:** 404  
  **Content:** `{ "message": "Order not found" }`  
  OR  
  * **Code:** 409  
  **Content:** `{ "message": "Order is not awaiting payment (status: <order status>)" }` (the order is not in `PENDING_PAYMENT`, for example it is already `PAID`)  
  OR  
  * **Code:** 502  
  **Content:** `{ "message": "Orders service error" }` (the Orders service answered with an unexpected status)  
  OR  
  * **Code:** 502  
  **Content:** `{ "message": "Could not update order to PAID. Payment marked FAILED." }` (the payment was saved, then set to `FAILED`)  
  OR  
  * **Code:** 500  
  **Content:** `{ "message": "Internal error: <details>" }`
* **Notes:**  
  * *Idempotency per `orderId`:* there is at most one payment per order. Paying an order that is already `PAID` is refused with 409. If an earlier attempt left the payment as `FAILED` while the order is still `PENDING_PAYMENT`, a new request reuses that payment, sets it to `SUCCESS` and returns it.  
  * *Dependencies:* the Orders service (`GET {orders}/{orderId}` must return `status` and `total`, and its owner as `userId`, `user_id` or `customerId` when it exposes one; `PATCH {orders}/{orderId}/status` with `{"status":"PAID"}`) and RabbitMQ. A RabbitMQ failure never makes the payment fail.  
  * *Known weakness (team decision 9):* the `PAID` transition is accepted by Orders from the owner's forwarded token during Problem 2. It moves to mTLS in Problem 3.

---
**Removed from the previous versions of this contract (not implemented in the code):**
`GET /payments/:id` and `POST /payments/:id/refund`.

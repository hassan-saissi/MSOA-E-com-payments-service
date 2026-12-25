# Payments service – migration from SQLite to CockroachDB (LAB 8, Q6–Q8)

This document describes how the data of the Payments service moves from the local SQLite file
(`data/payments.db`) to CockroachDB, and how to check that nothing was lost.

## 1. What changes and what does not

| | Before | After |
|---|---|---|
| Database | SQLite file `data/payments.db` (one file per Pod) | CockroachDB, shared by all Pods |
| JDBC driver | `org.xerial:sqlite-jdbc` (now commented out in `pom.xml`) | `org.postgresql:postgresql` 42.7.5 (CockroachDB speaks the PostgreSQL protocol) |
| Connection URL | `jdbc:sqlite:data/payments.db` | `jdbc:postgresql://cockroachdb:26257/payments_db?user=root&sslmode=disable` |
| Table | `payments` | `payments` (same name, same columns) |
| REST endpoints | `/api/payments`, `/api/payments/order/{orderId}`, `POST /api/payments` | **unchanged** |

The data access layer (`PaymentRepository`) already uses the PostgreSQL driver and plain SQL
(`INSERT`, `SELECT`, `UPDATE`), so no endpoint or business logic changes.

### Column mapping

| Column | SQLite type | CockroachDB type | Note |
|---|---|---|---|
| `id` | TEXT, primary key | TEXT, primary key | ids like `pay-a17e2293` are kept as they are |
| `order_id` | TEXT, NOT NULL, UNIQUE | TEXT, NOT NULL, UNIQUE | one payment per order |
| `amount` | REAL, CHECK(amount >= 0) | DOUBLE PRECISION, CHECK(amount >= 0) | |
| `method` | TEXT, NOT NULL | TEXT, NOT NULL | |
| `status` | TEXT, CHECK in (SUCCESS, FAILED, PENDING, REFUNDED) | same | |
| `created_at` | TEXT, NOT NULL | TEXT, NOT NULL | kept as an ISO-8601 string, because the Java model stores it as a `String` |

## 2. Files involved

| File | Role |
|---|---|
| `src/main/resources/META-INF/microprofile-config.properties` | `db.url` used when running on your PC (`localhost:26257`) |
| `k8s/deployment.yml` | `DB_URL` environment variable, overrides `db.url` inside the cluster |
| `k8s/cockroachdb/cockroachdb.yml` | Service, single-node StatefulSet with a persistent volume, and a Job creating `payments_db` and the `payments` table |
| `migration/sqlite_to_cockroach.py` | Exports the SQLite table to a SQL script |
| `migration/payments_data.sql` | The generated script (6 rows in the current `data/payments.db`) |

The SQLite file is **not** inside the Docker image (`data/` is in `.dockerignore`), so the migration
is done once, from the file on your computer. It is not done from inside a Pod.

## 3. Migration steps

### Step 1 – Start CockroachDB with persistent storage

On Kubernetes:

```bash
kubectl apply -f k8s/cockroachdb/cockroachdb.yml
kubectl rollout status statefulset/cockroachdb
kubectl wait --for=condition=complete job/cockroachdb-init --timeout=120s
kubectl get pvc          # datadir-cockroachdb-0 must be Bound
```

With plain Docker instead (LAB 8 Q6), with a named volume so the data survives restarts and re-creation:

```bash
docker run -d --name cockroachdb -p 26257:26257 -p 8081:8080 \
  -v cockroach-data:/cockroach/cockroach-data \
  cockroachdb/cockroach:v24.1.0 start-single-node --insecure
```

### Step 2 – Keep a backup of the SQLite file

```bash
cp data/payments.db data/payments.db.bak
```

### Step 3 – Export the SQLite data to SQL

From the repository root (Python 3, no extra package needed):

```bash
python3 migration/sqlite_to_cockroach.py
# -> 6 row(s) exported from data/payments.db to migration/payments_data.sql
```

The script opens the SQLite file read-only. It also stops with an error if a row would be rejected by
the `CHECK` constraints (invalid status, negative amount), so problems are found before loading.

The generated file creates the database and the table if they do not exist, then inserts the rows with
`ON CONFLICT (id) DO NOTHING`. **It can be run several times without creating duplicates.**

### Step 4 – Load the data into CockroachDB

On Kubernetes:

```bash
kubectl exec -i cockroachdb-0 -- cockroach sql --insecure < migration/payments_data.sql
```

With plain Docker:

```bash
docker exec -i cockroachdb ./cockroach sql --insecure < migration/payments_data.sql
```

The last line of the output is the row count (`payments_in_cockroachdb`).

### Step 5 – Verify the data

Row count and content, compared with the SQLite file:

```bash
# SQLite side
python3 -c "import sqlite3; print(sqlite3.connect('data/payments.db').execute('select count(*) from payments').fetchone()[0])"

# CockroachDB side
kubectl exec -it cockroachdb-0 -- cockroach sql --insecure -d payments_db \
  -e "SELECT count(*) FROM payments; SELECT id, order_id, amount, method, status, created_at FROM payments ORDER BY created_at;"
```

Both counts must be equal. The admin UI is also available:
`kubectl port-forward svc/cockroachdb 8081:8080`, then open http://localhost:8081.

### Step 6 – Run the service on CockroachDB and test the endpoints

```bash
kubectl apply -f k8s/deployment.yml -f k8s/service.yml
kubectl rollout status deployment/payments-deployment
kubectl port-forward service/api-gateway 8080:8080      # in a separate terminal
```

```bash
curl http://localhost:8080/api/payments                        # returns the migrated payments
curl http://localhost:8080/api/payments/order/order-002        # one migrated order
```

The migrated payments must be returned exactly as before, with the same JSON fields.
Then create a new payment (`POST /api/payments`) and check that it appears in CockroachDB:

```bash
kubectl exec -it cockroachdb-0 -- cockroach sql --insecure -d payments_db \
  -e "SELECT count(*) FROM payments;"
```

Finally, check that **all replicas see the same data** (this was the problem with one SQLite file per Pod):
call `GET /api/payments` several times through the gateway. Every call, whichever Pod answers, must
return the same list.

## 4. Troubleshooting

| Symptom | Likely cause and fix |
|---|---|
| `database "payments_db" does not exist` | The init Job did not run. Run `kubectl get jobs`, or load `migration/payments_data.sql`, which creates the database. |
| `HTTP 500` on `/api/payments`, log shows `No suitable driver` | `DB_URL` still starts with `jdbc:sqlite:`. Check `k8s/deployment.yml`, re-apply it and restart the Pods. |
| `Connection refused` / `UnknownHostException: cockroachdb` | Service name wrong, or CockroachDB not Ready: `kubectl get pods,svc`. Inside a Pod, `localhost` is the Pod itself, so the host must be `cockroachdb`. |
| `duplicate key ... order_id` when loading | The same order was already inserted with another `id`. Check with `SELECT * FROM payments WHERE order_id = '...'`. |
| `stat C:/Program Files/Git/cockroach/cockroach: no such file` | Git Bash rewrites paths that start with `/`. Use `cockroach sql ...` (no path), or prefix the command with `MSYS_NO_PATHCONV=1`. |
| `kubectl exec -it` fails or hangs in Git Bash | Prefix the command with `winpty`. |
| `kubectl exec ... < file` does nothing on Windows | Use Git Bash, or run `type migration\payments_data.sql \| kubectl exec -i cockroachdb-0 -- cockroach sql --insecure` in cmd. |
| Data lost after stopping the Docker Desktop cluster | Stopping that cluster removes its resources, including the volume. Re-apply `k8s/cockroachdb/cockroachdb.yml` and reload `migration/payments_data.sql`. |

## 5. Limitations and points to know

- **Single-node CockroachDB**: enough for the lab and persistent across Pod restarts, but with no replication.
  A production setup uses at least 3 nodes (this is where CockroachDB's consensus-based replication helps).
- **Insecure mode** (`--insecure`, user `root`, no password) matches the current URL and is only acceptable
  for a local lab. For anything else, enable TLS and use a dedicated user with a password stored in a Kubernetes Secret.
- **No transaction retry in the code**: CockroachDB uses serializable isolation and can answer with a retryable error
  (SQLSTATE `40001`) under heavy concurrent writes to the same rows. The service only runs single statements,
  so this is rare, but a retry loop would be needed if multi-statement transactions are added.
- **`created_at` stays a string.** Converting it to `TIMESTAMPTZ` would be cleaner, but it would require changing
  the Java model and the repository, which this migration avoids to keep the API unchanged.
- **Rollback**: the SQLite driver is no longer in the application, so going back means redeploying the previous
  image. The backup `data/payments.db.bak` keeps the original data.

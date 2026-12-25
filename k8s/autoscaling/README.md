# LAB 9 – Autoscaling of the Payments service (Questions 2 and 3)

Files
- `../deployment.yml`  : CPU request is now **200m** (lab value), 3 initial replicas, readiness probe
- `hpa.yml`            : HPA, min 1 / max 6, target 70 % CPU
- `load-regular.yml`   : light traffic (regular hours)
- `load-flash.yml`     : heavy traffic (flash sale)

Theoretical values (Question 1): `desired = ceil(current × utilization / target)`

| Scenario | Usage / request | Utilization | Desired replicas (from 3) |
|---|---|---|---|
| Regular hours | 40m / 200m | 20 % | ceil(3 × 20 / 70) = **1** |
| Flash sale | 180m / 200m | 90 % | ceil(3 × 90 / 70) = **4** |

All commands are run from the repository root.

---

## 0. One-time preparation

The HPA reads CPU usage from **metrics-server**, which is not installed by default in a kind cluster.

```bash
kubectl apply -f https://github.com/kubernetes-sigs/metrics-server/releases/latest/download/components.yaml
# kind uses self-signed kubelet certificates: allow them
kubectl patch -n kube-system deployment metrics-server --type=json \
  -p '[{"op":"add","path":"/spec/template/spec/containers/0/args/-","value":"--kubelet-insecure-tls"}]'
kubectl rollout status -n kube-system deployment/metrics-server

kubectl top nodes          # must print numbers (wait ~1 minute if it says "metrics not available")
```

Deploy the database first, then the application (the cluster was emptied when it was stopped):

```bash
kubectl apply -f k8s/cockroachdb/cockroachdb.yml
kubectl rollout status statefulset/cockroachdb
kubectl wait --for=condition=complete job/cockroachdb-init --timeout=120s   # creates payments_db

kubectl apply -f k8s/deployment.yml -f k8s/service.yml
kubectl rollout status deployment/payments-deployment
kubectl get pods -l app=payments-service        # 3 Pods, READY 1/1
```

---

## 1. Calibrate the two workloads (before creating the HPA)

Do this first, without the HPA, so the number of Pods stays at 3.

Regular hours: aim for about **40m per Pod**
```bash
kubectl apply -f k8s/autoscaling/load-regular.yml
# wait ~1-2 minutes, then:
kubectl top pods -l app=payments-service
```

Flash sale: aim for about **180m per Pod**
```bash
kubectl delete -f k8s/autoscaling/load-regular.yml
kubectl apply  -f k8s/autoscaling/load-flash.yml
kubectl top pods -l app=payments-service
kubectl scale deployment load-flash --replicas=8     # more loaders = more CPU
kubectl scale deployment load-flash --replicas=3     # fewer loaders = less CPU
```
Write down the number of loaders that gives the right CPU in each scenario. The exact numbers
depend on your computer, so do not expect to hit 40m / 180m exactly. Report the values you really
observed and compare them with the theory.

Stop the load when done: `kubectl delete -f k8s/autoscaling/load-flash.yml`

---

## 2. Create the HPA

```bash
kubectl apply -f k8s/autoscaling/hpa.yml
kubectl get hpa payments-hpa
```

---

## 3. Scenario A – regular hours (expected: scale down to 1)

Terminal 1 – watch the HPA (CPU %, replicas):
```bash
kubectl get hpa payments-hpa -w
```
Terminal 2 – watch the Pods and their CPU:
```bash
kubectl get pods -l app=payments-service -w
# or every 5 seconds:
kubectl top pods -l app=payments-service
```
Terminal 3 – start the light load (with the loader count found in step 1):
```bash
kubectl apply -f k8s/autoscaling/load-regular.yml
```
After about 1–2 minutes (stabilization window 60 s) the replicas go from 3 down to **1**.

---

## 4. Scenario B – flash sale (expected: scale up to 4)

```bash
kubectl delete -f k8s/autoscaling/load-regular.yml
kubectl apply  -f k8s/autoscaling/load-flash.yml       # with the loader count found in step 1
kubectl get hpa payments-hpa -w
```
The HPA adds Pods (up to the maximum of 6). Pods start in `0/1` and become `1/1` after about
30–60 s (Payara Micro start-up).

Useful to explain the decisions:
```bash
kubectl describe hpa payments-hpa          # "Events" show every scale up / scale down and why
kubectl get deployment payments-deployment # desired vs available replicas
```

---

## 5. Table to fill in for Question 3

| Scenario | Theoretical utilization | Observed utilization (HPA TARGETS) | Theoretical replicas | Observed replicas |
|---|---|---|---|---|
| Regular hours | 20 % | … | 1 | … |
| Flash sale | 90 % | … | 4 | … |

Reasons why observed values may differ from the theory:
- The theory uses fixed averages (40m / 180m); real CPU fluctuates, and the JVM uses extra CPU while a new Pod starts.
- The HPA works in steps, with a stabilization window (60 s here, 300 s by default) before scaling down.
- Once new Pods share the load, the average per Pod drops (e.g. 4 Pods → about 67 %), so the HPA stops at 4 instead of going up to 6.
- Readiness delay: a new Pod only counts once it is Ready.

## Clean up

```bash
kubectl delete -f k8s/autoscaling/load-flash.yml --ignore-not-found
kubectl delete -f k8s/autoscaling/load-regular.yml --ignore-not-found
kubectl delete -f k8s/autoscaling/hpa.yml
```

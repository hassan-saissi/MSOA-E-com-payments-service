# Kubernetes NGINX files for Payments

This folder adds NGINX as a weighted reverse proxy in front of the three
Payments Pods for LAB 7, Questions 5 and 6.

## Where to copy

Copy the `k8s/nginx/` directory into the root of your existing repository:

`MSOA-E-com-payments-service-main/k8s/nginx/`

Keep your existing files:
- `k8s/deployment.yml`
- `k8s/service.yml`

Do not replace the existing Payments Deployment or Service.

## IMPORTANT: update the Pod IPs before applying

The files currently contain the Pod IPs observed earlier in this conversation
(10.244.0.5, 10.244.0.6, 10.244.0.7). Pod IPs are ephemeral and can change.

From the repository root, run:

```bash
kubectl get pods -l app=payments-service -o wide
```

Edit BOTH files:
- `k8s/nginx/nginx.conf`
- `k8s/nginx/configmap.yaml`

Replace the three IPs in each file with the current IPs of the three Payments Pods.
Keep the corresponding weights `1`, `2`, and `3`.

The 1:2:3 weights are a lab demonstration only. The three Pods currently have
identical resource requests/limits, so these weights do not represent measured
capacity differences.

## Deploy NGINX

Run from the repository root:

```bash
kubectl apply -f k8s/nginx/configmap.yaml
kubectl apply -f k8s/nginx/deployment.yaml
kubectl apply -f k8s/nginx/service.yaml
```

Check resources:

```bash
kubectl get configmap nginx-config
kubectl get deployment nginx-deployment
kubectl get pods -l app=nginx-lb -o wide
kubectl get service nginx-service
```

Wait until NGINX is ready:

```bash
kubectl rollout status deployment/nginx-deployment
```

## Test from Windows / Git Bash

In one terminal:

```bash
kubectl port-forward service/nginx-service 8080:80
```

In another terminal, send several requests:

```bash
for i in {1..12}; do
  curl -s -o /dev/null -w "%{http_code}\n" \
    http://localhost:8080/payments-service/api/payments
done
```

A 404 response here can still mean the request reached Payara; it does NOT
prove the NGINX load balancer is broken. Your earlier direct-Pod test also
returned 404, so the REST route/context path still needs separate investigation.

Inspect which Pod IP handled each request:

```bash
kubectl logs deployment/nginx-deployment --tail=50
```

The NGINX access log includes `upstream=<Pod-IP>:8085`. With enough requests,
the weighted round-robin distribution should trend toward 1:2:3 (not necessarily
show that exact ratio in a small sample).

## Important limitation for Question 7

This configuration uses static Pod IP addresses because Question 6 explicitly
asks you to retrieve and configure the three Pod IPs. If Kubernetes replaces a
Pod, its IP may change and this static NGINX configuration will not automatically
discover the replacement. This is the issue to demonstrate and explain in
Question 7(e), then propose dynamic service discovery or a Kubernetes Service
as the solution.

## Cleanup (only if needed)

```bash
kubectl delete -f k8s/nginx/service.yaml
kubectl delete -f k8s/nginx/deployment.yaml
kubectl delete -f k8s/nginx/configmap.yaml
```

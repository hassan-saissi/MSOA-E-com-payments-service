const express = require("express");
const { createProxyMiddleware } = require("http-proxy-middleware");
const app = express();
const PORT = 8080;
const registry = new Map();

app.post("/registry/register", express.json(), (req, res) => {
    const { name, address } = req.body || {};
    if (!name || !address) {
        return res.status(400).json({
            error: "Service name and address are required"
        });
    }
    registry.set(name, address);
    res.status(200).json({
        message: "Service registered successfully",
        name,
        address
    });
});

app.get("/registry/services", (req, res) => {
    res.json(Object.fromEntries(registry));
});

for (const serviceName of ["auth", "products", "inventory", "orders", "payments", "shipments"]) {
    let routePrefix;
    if (serviceName == "products") routePrefix = serviceName;
    else routePrefix = "api/" + serviceName;

    app.use(`/${routePrefix}`, (req, res, next) => {
        const address = registry.get(`${serviceName}-service`);
        if (!address) {
            return res.status(503).json({
                error: `${serviceName[0].toUpperCase() + serviceName.slice(1)} service is not registered`
            });
        }
        createProxyMiddleware({
            target: address,
            changeOrigin: true,
            pathRewrite: (path) => `/${routePrefix}` + path
        })(req, res, next);
    });
}

app.listen(PORT, () => {
    console.log(`API Gateway running on http://localhost:${PORT}`);
}); 
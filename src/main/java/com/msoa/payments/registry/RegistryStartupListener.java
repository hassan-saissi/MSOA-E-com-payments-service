package com.msoa.payments.registry;

import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import jakarta.servlet.annotation.WebListener;
import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.config.ConfigProvider;

/**
 * Starts the registry client when the Payments application is deployed and stops it
 * when it is undeployed.
 *
 * Logical name : payments-service
 * Gateway route: /api/payments
 *
 * Every value can be overridden in microprofile-config.properties or with an environment
 * variable (GATEWAY_URL, SERVICE_NAME, SERVICE_ADDRESS, REGISTRY_RETRY_MIN_MS, ...).
 */
@WebListener
public class RegistryStartupListener implements ServletContextListener {

    private RegistryClient client;

    @Override
    public void contextInitialized(ServletContextEvent sce) {
        Config config = ConfigProvider.getConfig();

        RegistryClient.Settings settings = new RegistryClient.Settings(
                config.getOptionalValue("gateway.url", String.class).orElse("http://127.0.0.1:8080"),
                config.getOptionalValue("service.name", String.class).orElse("payments-service"),
                config.getOptionalValue("service.address", String.class).orElse("http://127.0.0.1:8085"),
                config.getOptionalValue("registry.retry.min-ms", Long.class).orElse(3000L),
                config.getOptionalValue("registry.retry.max-ms", Long.class).orElse(5000L),
                config.getOptionalValue("registry.request-timeout-ms", Long.class).orElse(3000L));

        client = new RegistryClient(settings);
        client.start();
    }

    @Override
    public void contextDestroyed(ServletContextEvent sce) {
        if (client != null) {
            client.stop();
        }
    }
}
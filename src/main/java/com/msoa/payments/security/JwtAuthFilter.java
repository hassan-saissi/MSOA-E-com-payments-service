package com.msoa.payments.security;

import jakarta.annotation.Priority;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.ext.Provider;
import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.config.ConfigProvider;

import java.io.IOException;
import java.nio.file.Path;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Authentication of every request of the Payments service (team decisions 5, 7 and 8).
 *
 * The token is checked here again even when the request came through the API Gateway, so a request
 * that reaches the Pod directly gets the same result. No endpoint of this service is public.
 *
 *  - no / malformed / invalid / expired token, wrong issuer or audience  -> 401
 *  - valid token                                                          -> identity available in the
 *    SecurityContext; the role and ownership rules (403) are applied by PaymentResource
 *
 * Configuration (microprofile-config.properties or environment variables):
 *   jwt.public-key-path     JWT_PUBLIC_KEY_PATH     default /etc/jwt/jwt-public.pem
 *   jwt.issuer              JWT_ISSUER              default auth-service
 *   jwt.audience            JWT_AUDIENCE            default payments-service
 *   jwt.clock-skew-seconds  JWT_CLOCK_SKEW_SECONDS  default 30
 */
@Provider
@Priority(Priorities.AUTHENTICATION)
public class JwtAuthFilter implements ContainerRequestFilter {

    private static final Logger LOG = Logger.getLogger(JwtAuthFilter.class.getName());
    private static final String BEARER = "Bearer ";

    private volatile JwtVerifier verifier;

    @Override
    public void filter(ContainerRequestContext ctx) throws IOException {
        // CORS preflight requests never carry credentials
        if ("OPTIONS".equalsIgnoreCase(ctx.getMethod())) {
            return;
        }

        String header = ctx.getHeaderString("Authorization");
        if (header == null || !header.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
            ctx.abortWith(ApiError.unauthorized("Missing or malformed Authorization header (expected: Bearer <token>)"));
            return;
        }
        String token = header.substring(BEARER.length()).trim();

        JwtVerifier v;
        try {
            v = verifier();
        } catch (Exception e) {
            // Fail closed: without the public key nothing is accepted
            LOG.log(Level.SEVERE, "[Payments][JWT] Cannot load the public key: " + e, e);
            ctx.abortWith(ApiError.serverError("Token verification is not configured on this service"));
            return;
        }

        try {
            AuthenticatedUser user = v.verify(token);
            ctx.setSecurityContext(new JwtSecurityContext(user, ctx.getSecurityContext().isSecure()));
        } catch (JwtException e) {
            LOG.fine("[Payments][JWT] Token rejected: " + e.getMessage());
            ctx.abortWith(ApiError.unauthorized(e.getMessage()));
        }
    }

    /** The public key is read once, on the first request, so the service can start before the file exists. */
    private JwtVerifier verifier() throws Exception {
        JwtVerifier v = verifier;
        if (v == null) {
            synchronized (this) {
                v = verifier;
                if (v == null) {
                    Config config = ConfigProvider.getConfig();
                    Path keyFile = Path.of(config.getOptionalValue("jwt.public-key-path", String.class)
                            .orElse("/etc/jwt/jwt-public.pem"));
                    String issuer = config.getOptionalValue("jwt.issuer", String.class).orElse("auth-service");
                    String audience = config.getOptionalValue("jwt.audience", String.class).orElse("payments-service");
                    long skew = config.getOptionalValue("jwt.clock-skew-seconds", Long.class).orElse(30L);

                    v = new JwtVerifier(PublicKeyLoader.load(keyFile), new ClaimsPolicy(issuer, audience, skew));
                    verifier = v;
                    LOG.info("[Payments][JWT] Public key loaded from " + keyFile
                            + " (issuer=" + issuer + ", audience=" + audience + ", clock skew=" + skew + "s)");
                }
            }
        }
        return v;
    }
}

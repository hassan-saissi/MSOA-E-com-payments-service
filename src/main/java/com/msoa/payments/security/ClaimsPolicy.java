package com.msoa.payments.security;

import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Rules applied to the claims of a token whose signature has already been
 * verified
 * (team decisions 2, 3 and 4). It only works on plain values, so it has no
 * dependency on the
 * JWT library and can be tested on its own.
 *
 * <ul>
 * <li>iss must be the expected issuer (auth-service)</li>
 * <li>aud must contain the name of this service (payments-service)</li>
 * <li>exp is required; a clock tolerance (30 s by default) is accepted</li>
 * <li>nbf, when present, must not be in the future (same tolerance)</li>
 * <li>sub is required (string)</li>
 * <li>role must be exactly CUSTOMER or ADMIN; otherwise the user has no role
 * (403 later, not 401)</li>
 * </ul>
 * LAB9 Problem 4 - partner token (token_use = "client", OAuth 2.0 client
 * credentials):
 * <ul>
 * <li>client_id is required and equal to sub</li>
 * <li>scope is required (a string, space separated, may be empty)</li>
 * <li>role must be absent: a partner application is never a CUSTOMER or an
 * ADMIN</li>
 * </ul>
 * Any other value of token_use is rejected. A token without token_use is a user
 * token (Problem 2).
 */
public final class ClaimsPolicy {
    public static final Set<String> ROLES = Set.of("CUSTOMER", "ADMIN");
    public static final String USER_TOKEN = "user";
    public static final String CLIENT_TOKEN = "client";

    /** Claims in plain Java types; times are in seconds since 1970. */
    public record Claims(String issuer,
            List<String> audience,
            Long expiresAt,
            Long notBefore,
            String subject,
            String role,
            String email,
            String jti,
            String tokenUse,
            String clientId,
            String scope) {
        /** User token of Problem 2 (no token_use, client_id or scope). */
        public Claims(String issuer, List<String> audience, Long expiresAt, Long notBefore,
                String subject, String role, String email, String jti) {
            this(issuer, audience, expiresAt, notBefore, subject, role, email, jti, null, null, null);
        }
    }

    private final String expectedIssuer;
    private final String expectedAudience;
    private final long clockSkewSeconds;

    public ClaimsPolicy(String expectedIssuer, String expectedAudience, long clockSkewSeconds) {
        this.expectedIssuer = expectedIssuer;
        this.expectedAudience = expectedAudience;
        this.clockSkewSeconds = clockSkewSeconds;
    }

    public AuthenticatedUser check(Claims c, Instant now) throws JwtException {
        long nowSeconds = now.getEpochSecond();
        if (!expectedIssuer.equals(c.issuer())) {
            throw new JwtException("Invalid token issuer");
        }
        if (c.audience() == null || !c.audience().contains(expectedAudience)) {
            throw new JwtException("Invalid token audience");
        }
        if (c.expiresAt() == null) {
            throw new JwtException("Token has no expiration time");
        }
        if (nowSeconds > c.expiresAt() + clockSkewSeconds) {
            throw new JwtException("Token expired");
        }
        if (c.notBefore() != null && nowSeconds + clockSkewSeconds < c.notBefore()) {
            throw new JwtException("Token not yet valid");
        }
        if (c.subject() == null || c.subject().isBlank()) {
            throw new JwtException("Token has no subject");
        }
        // LAB9 Problem 4: partner application (client credentials)
        if (CLIENT_TOKEN.equals(c.tokenUse())) {
            if (c.clientId() == null || !c.clientId().equals(c.subject())) {
                throw new JwtException("Invalid client token: client_id must be equal to sub");
            }
            if (c.scope() == null) {
                throw new JwtException("Invalid client token: scope is missing");
            }
            if (c.role() != null) {
                throw new JwtException("Invalid client token: a partner token cannot carry a role");
            }
            Set<String> scopes = new LinkedHashSet<>(Arrays.asList(c.scope().trim().split("\\s+")));
            scopes.remove("");
            return new AuthenticatedUser(c.subject(), null, null, c.jti(), scopes, true);
        }
        if (c.tokenUse() != null && !USER_TOKEN.equals(c.tokenUse())) {
            throw new JwtException("Invalid token_use");
        }
        String role = (c.role() != null && ROLES.contains(c.role())) ? c.role() : null;
        return new AuthenticatedUser(c.subject(), c.email(), role, c.jti());
    }
}

package com.msoa.payments.security;
import java.util.Set;
/**
 * Identity read from a verified JWT.
 *
 * @param sub    user id, always compared as a String (team decision 2); for a partner application
 *               (LAB9 Problem 4) it is the client_id
 * @param email  user email (informative); null for a partner application
 * @param role   CUSTOMER or ADMIN; null when the token has no valid role (every role check then fails with
 *               403) and always null for a partner application
 * @param jti    unique token id
 * @param scopes OAuth 2.0 scopes of a partner token (LAB9 Problem 4); empty for a user token
 * @param client true for a partner token (token_use = "client")
 */
public record AuthenticatedUser(String sub, String email, String role, String jti,
                                Set<String> scopes, boolean client) {
    public AuthenticatedUser {
        scopes = scopes == null ? Set.of() : Set.copyOf(scopes);
    }
    /** User token (Problem 2). */
    public AuthenticatedUser(String sub, String email, String role, String jti) {
        this(sub, email, role, jti, Set.of(), false);
    }
    public boolean hasScope(String scope) {
        return client && scopes.contains(scope);
    }
}

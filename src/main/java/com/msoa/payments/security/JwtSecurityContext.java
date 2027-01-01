package com.msoa.payments.security;
import jakarta.ws.rs.core.SecurityContext;
import java.security.Principal;
/**
 * Makes the verified identity available to the REST resources:
 * {@code sc.getUserPrincipal().getName()} is the user id (sub) and {@code sc.isUserInRole("ADMIN")}
 * reads the role of the token (never a database).
 *
 * LAB9 Problem 4: the resources may receive a proxy of this object, so the partner information is read
 * through isUserInRole too: {@code isUserInRole(PARTNER)} is true for a partner application and
 * {@code isUserInRole(SCOPE_PREFIX + "payments:read")} is true when its token has that scope.
 * A user token never matches them (a partner token never has a role).
 */
public final class JwtSecurityContext implements SecurityContext {
    public static final String PARTNER = "PARTNER";
    public static final String SCOPE_PREFIX = "SCOPE_";
    private final AuthenticatedUser user;
    private final boolean secure;
    public JwtSecurityContext(AuthenticatedUser user, boolean secure) {
        this.user = user;
        this.secure = secure;
    }
    @Override
    public Principal getUserPrincipal() {
        return user::sub;
    }
    @Override
    public boolean isUserInRole(String role) {
        if (role == null) {
            return false;
        }
        if (PARTNER.equals(role)) {
            return user.client();
        }
        if (role.startsWith(SCOPE_PREFIX)) {
            return user.hasScope(role.substring(SCOPE_PREFIX.length()));
        }
        return role.equals(user.role());
    }
    @Override
    public boolean isSecure() {
        return secure;
    }
    @Override
    public String getAuthenticationScheme() {
        return "Bearer";
    }
}
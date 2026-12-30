package com.msoa.payments.security;

import jakarta.ws.rs.core.SecurityContext;

import java.security.Principal;

/**
 * Makes the verified identity available to the REST resources:
 * {@code sc.getUserPrincipal().getName()} is the user id (sub) and {@code sc.isUserInRole("ADMIN")}
 * reads the role of the token (never a database).
 */
public final class JwtSecurityContext implements SecurityContext {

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
        return role != null && role.equals(user.role());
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

package com.msoa.payments.security;

/**
 * Identity read from a verified JWT.
 *
 * @param sub   user id, always compared as a String (team decision 2)
 * @param email user email (informative)
 * @param role  CUSTOMER or ADMIN; null when the token has no valid role (every role check then fails with 403)
 * @param jti   unique token id
 */
public record AuthenticatedUser(String sub, String email, String role, String jti) {
}

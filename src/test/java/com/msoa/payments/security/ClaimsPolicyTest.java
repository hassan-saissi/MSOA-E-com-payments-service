package com.msoa.payments.security;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ClaimsPolicyTest {

    private static final Instant NOW = Instant.parse("2026-12-30T12:00:00Z");
    private static final long NOW_S = NOW.getEpochSecond();

    private final ClaimsPolicy policy = new ClaimsPolicy("auth-service", "payments-service", 30);

    private static ClaimsPolicy.Claims claims(String issuer, List<String> audience, Long exp, Long nbf,
                                              String sub, String role) {
        return new ClaimsPolicy.Claims(issuer, audience, exp, nbf, sub, role, "a@b.c", "jti-1");
    }

    private static ClaimsPolicy.Claims valid(String role) {
        return claims("auth-service", List.of("api-gateway", "payments-service"), NOW_S + 3600, null, "user-1", role);
    }

    private void assertRejected(ClaimsPolicy.Claims c, String message) {
        JwtException e = assertThrows(JwtException.class, () -> policy.check(c, NOW));
        assertEquals(message, e.getMessage());
    }

    @Test
    void validCustomerIsAccepted() throws Exception {
        AuthenticatedUser user = policy.check(valid("CUSTOMER"), NOW);
        assertEquals("user-1", user.sub());
        assertEquals("CUSTOMER", user.role());
    }

    @Test
    void validAdminIsAccepted() throws Exception {
        assertEquals("ADMIN", policy.check(valid("ADMIN"), NOW).role());
    }

    @Test
    void wrongIssuerIsRejected() {
        assertRejected(claims("someone-else", List.of("payments-service"), NOW_S + 3600, null, "u", "ADMIN"),
                "Invalid token issuer");
    }

    @Test
    void audienceWithoutThisServiceIsRejected() {
        assertRejected(claims("auth-service", List.of("orders-service"), NOW_S + 3600, null, "u", "ADMIN"),
                "Invalid token audience");
    }

    @Test
    void emptyAudienceIsRejected() {
        assertRejected(claims("auth-service", List.of(), NOW_S + 3600, null, "u", "ADMIN"),
                "Invalid token audience");
    }

    @Test
    void singleServiceAudienceIsAccepted() throws Exception {
        // partner tokens of Problem 4 carry only the target service
        policy.check(claims("auth-service", List.of("payments-service"), NOW_S + 3600, null, "u", "ADMIN"), NOW);
    }

    @Test
    void expiredTokenIsRejected() {
        assertRejected(claims("auth-service", List.of("payments-service"), NOW_S - 60, null, "u", "ADMIN"),
                "Token expired");
    }

    @Test
    void expiredWithinClockToleranceIsAccepted() throws Exception {
        policy.check(claims("auth-service", List.of("payments-service"), NOW_S - 10, null, "u", "ADMIN"), NOW);
    }

    @Test
    void missingExpirationIsRejected() {
        assertRejected(claims("auth-service", List.of("payments-service"), null, null, "u", "ADMIN"),
                "Token has no expiration time");
    }

    @Test
    void tokenNotYetValidIsRejected() {
        assertRejected(claims("auth-service", List.of("payments-service"), NOW_S + 3600, NOW_S + 600, "u", "ADMIN"),
                "Token not yet valid");
    }

    @Test
    void missingOrBlankSubjectIsRejected() {
        assertRejected(claims("auth-service", List.of("payments-service"), NOW_S + 3600, null, null, "ADMIN"),
                "Token has no subject");
        assertRejected(claims("auth-service", List.of("payments-service"), NOW_S + 3600, null, "  ", "ADMIN"),
                "Token has no subject");
    }

    @Test
    void unknownOrMissingRoleGivesNoRole() throws Exception {
        // the token is authentic: the request is not refused here, every role check later answers 403
        assertNull(policy.check(valid("SUPERUSER"), NOW).role());
        assertNull(policy.check(valid(null), NOW).role());
        assertNull(policy.check(valid("customer"), NOW).role()); // roles are uppercase (decision 2)
    }
}

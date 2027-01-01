package com.msoa.payments.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * LAB9 Problem 4: partner tokens issued by Auth with the client credentials
 * grant.
 */
class PartnerTokenTest {
    private static KeyPair authKeys;
    private static JwtVerifier verifier;

    @BeforeAll
    static void keys() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        authKeys = generator.generateKeyPair();
        verifier = new JwtVerifier((RSAPublicKey) authKeys.getPublic(),
                new ClaimsPolicy("auth-service", "payments-service", 30));
    }

    /** The token of accounting-client, as Auth issues it. */
    private static JWTClaimsSet.Builder accounting() {
        return new JWTClaimsSet.Builder()
                .subject("accounting-client")
                .issuer("auth-service")
                .audience(List.of("api-gateway", "payments-service"))
                .claim("client_id", "accounting-client")
                .claim("scope", "payments:read")
                .claim("token_use", "client")
                .jwtID("jti-p1")
                .issueTime(new Date())
                .expirationTime(Date.from(Instant.now().plusSeconds(900)));
    }

    private static String sign(JWTClaimsSet claims) throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
        jwt.sign(new RSASSASigner(authKeys.getPrivate()));
        return jwt.serialize();
    }

    private static void assertRejected(JWTClaimsSet claims, String message) throws Exception {
        String token = sign(claims);
        JwtException e = assertThrows(JwtException.class, () -> verifier.verify(token));
        assertEquals(message, e.getMessage());
    }

    @Test
    void accountingTokenIsAcceptedWithItsScope() throws Exception {
        AuthenticatedUser client = verifier.verify(sign(accounting().build()));
        assertEquals("accounting-client", client.sub());
        assertTrue(client.client());
        assertNull(client.role());
        assertEquals(Set.of("payments:read"), client.scopes());
        assertTrue(client.hasScope("payments:read"));
        assertFalse(client.hasScope("payments:write"));
    }

    @Test
    void securityContextExposesPartnerAndScopesButNoRole() throws Exception {
        JwtSecurityContext sc = new JwtSecurityContext(verifier.verify(sign(accounting().build())), false);
        assertTrue(sc.isUserInRole(JwtSecurityContext.PARTNER));
        assertTrue(sc.isUserInRole("SCOPE_payments:read"));
        assertFalse(sc.isUserInRole("ADMIN"));
        assertFalse(sc.isUserInRole("CUSTOMER"));
        assertEquals("accounting-client", sc.getUserPrincipal().getName());
    }

    @Test
    void userTokensAreNeverPartners() throws Exception {
        AuthenticatedUser admin = new ClaimsPolicy("auth-service", "payments-service", 30).check(
                new ClaimsPolicy.Claims("auth-service", List.of("payments-service"),
                        Instant.now().getEpochSecond() + 60, null, "u1", "ADMIN", "a@b.c", "j", "user", null,
                        "payments:read"),
                Instant.now());
        JwtSecurityContext sc = new JwtSecurityContext(admin, false);
        assertTrue(sc.isUserInRole("ADMIN"));
        assertFalse(sc.isUserInRole(JwtSecurityContext.PARTNER));
        assertFalse(sc.isUserInRole("SCOPE_payments:read"));
    }

    @Test
    void emptyScopeGivesNoScope() throws Exception {
        AuthenticatedUser client = verifier.verify(sign(accounting().claim("scope", "").build()));
        assertTrue(client.client());
        assertTrue(client.scopes().isEmpty());
    }

    @Test
    void clientIdDifferentFromSubIsRejected() throws Exception {
        assertRejected(accounting().claim("client_id", "supplier-a").build(),
                "Invalid client token: client_id must be equal to sub");
    }

    @Test
    void missingScopeIsRejected() throws Exception {
        assertRejected(accounting().claim("scope", null).build(), "Invalid client token: scope is missing");
    }

    @Test
    void partnerTokenWithARoleIsRejected() throws Exception {
        assertRejected(accounting().claim("role", "ADMIN").build(),
                "Invalid client token: a partner token cannot carry a role");
    }

    @Test
    void scopeThatIsNotAStringIsRejected() throws Exception {
        assertRejected(accounting().claim("scope", List.of("payments:read")).build(), "Malformed token claims");
    }

    @Test
    void unknownTokenUseIsRejected() throws Exception {
        assertRejected(accounting().claim("token_use", "refresh").build(), "Invalid token_use");
    }

    @Test
    void tokenOfAnotherPartnerServiceIsRejected() throws Exception {
        assertRejected(accounting().audience(List.of("api-gateway", "inventory-service")).build(),
                "Invalid token audience");
    }
}

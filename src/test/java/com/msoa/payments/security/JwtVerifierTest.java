package com.msoa.payments.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The five cases of Question 7, plus the algorithm attacks of decision 13. */
class JwtVerifierTest {

    private static KeyPair authKeys; // the key pair of the Auth service
    private static KeyPair otherKeys; // a key pair that is NOT the one of Auth
    private static JwtVerifier verifier;

    @BeforeAll
    static void keys() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        authKeys = generator.generateKeyPair();
        otherKeys = generator.generateKeyPair();
        verifier = new JwtVerifier((RSAPublicKey) authKeys.getPublic(),
                new ClaimsPolicy("auth-service", "payments-service", 30));
    }

    private static JWTClaimsSet.Builder claims() {
        return new JWTClaimsSet.Builder()
                .subject("user-1")
                .issuer("auth-service")
                .audience(List.of("api-gateway", "orders-service", "payments-service"))
                .claim("role", "CUSTOMER")
                .claim("email", "customer@example.com")
                .jwtID("jti-1")
                .expirationTime(Date.from(Instant.now().plusSeconds(3600)));
    }

    private static String rs256(KeyPair keys, JWTClaimsSet claims) throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
        jwt.sign(new RSASSASigner(keys.getPrivate()));
        return jwt.serialize();
    }

    private static void assertRejected(String token, String message) {
        JwtException e = assertThrows(JwtException.class, () -> verifier.verify(token));
        assertEquals(message, e.getMessage());
    }

    @Test
    void validCustomerToken() throws Exception {
        AuthenticatedUser user = verifier.verify(rs256(authKeys, claims().build()));
        assertEquals("user-1", user.sub());
        assertEquals("CUSTOMER", user.role());
        assertEquals("customer@example.com", user.email());
    }

    @Test
    void validAdminToken() throws Exception {
        AuthenticatedUser user = verifier.verify(rs256(authKeys, claims().claim("role", "ADMIN").build()));
        assertEquals("ADMIN", user.role());
    }

    @Test
    void tokenSignedWithAnotherKeyIsRejected() throws Exception {
        assertRejected(rs256(otherKeys, claims().build()), "Invalid token signature");
    }

    @Test
    void expiredTokenIsRejected() throws Exception {
        String token = rs256(authKeys, claims().expirationTime(Date.from(Instant.now().minusSeconds(3600))).build());
        assertRejected(token, "Token expired");
    }

    @Test
    void tokenForAnotherAudienceIsRejected() throws Exception {
        String token = rs256(authKeys, claims().audience(List.of("orders-service")).build());
        assertRejected(token, "Invalid token audience");
    }

    @Test
    void hs256TokenIsRejected() throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims().build());
        jwt.sign(new MACSigner("0123456789abcdef0123456789abcdef".getBytes()));
        assertRejected(jwt.serialize(), "Unsupported signing algorithm");
    }

    @Test
    void unsignedTokenIsRejected() {
        assertRejected(new PlainJWT(claims().build()).serialize(), "Malformed token");
    }

    @Test
    void garbageIsRejected() {
        assertRejected("not-a-jwt", "Malformed token");
    }

    @Test
    void numericSubjectIsRejected() throws Exception {
        String token = rs256(
                authKeys,
                claims().claim("sub", 12345).build());

        System.out.println(
                SignedJWT.parse(token).getPayload().toString());

        assertRejected(token, "Malformed token claims");
    }
}

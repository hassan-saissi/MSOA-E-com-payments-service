package com.msoa.payments.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.security.interfaces.RSAPublicKey;
import java.text.ParseException;
import java.time.Instant;
import java.util.Date;
import java.util.List;

/**
 * Verifies a JWT without calling the Authentication service (team decisions 1,
 * 5 and 13):
 * <ol>
 * <li>the token must announce RS256 (a token announcing none, HS256 or any
 * other algorithm is rejected
 * before any verification, so the header written by the sender is never
 * trusted)</li>
 * <li>the signature is checked with the public key of Auth</li>
 * <li>the claims are checked by {@link ClaimsPolicy}</li>
 * </ol>
 */
public final class JwtVerifier {
    private final RSAPublicKey publicKey;
    private final ClaimsPolicy policy;

    public JwtVerifier(RSAPublicKey publicKey, ClaimsPolicy policy) {
        this.publicKey = publicKey;
        this.policy = policy;
    }

    public AuthenticatedUser verify(String token) throws JwtException {
        return verify(token, Instant.now());
    }

    public AuthenticatedUser verify(String token, Instant now) throws JwtException {
        SignedJWT jwt;
        try {
            jwt = SignedJWT.parse(token);
        } catch (ParseException e) {
            throw new JwtException("Malformed token");
        }
        if (!JWSAlgorithm.RS256.equals(jwt.getHeader().getAlgorithm())) {
            throw new JwtException("Unsupported signing algorithm");
        }
        try {
            if (!jwt.verify(new RSASSAVerifier(publicKey))) {
                throw new JwtException("Invalid token signature");
            }
        } catch (JOSEException e) {
            throw new JwtException("Invalid token signature");
        }
        JWTClaimsSet claims;
        String role;
        String email;
        String tokenUse;
        String clientId;
        String scope;
        try {
            // Read the raw JWT payload
            Object rawSubject = jwt.getPayload()
                    .toJSONObject()
                    .get("sub");
            // Subject must be a non-empty String
            if (!(rawSubject instanceof String) ||
                    ((String) rawSubject).isBlank()) {
                throw new JwtException("Malformed token claims");
            }
            claims = jwt.getJWTClaimsSet();
            role = claims.getStringClaim("role");
            email = claims.getStringClaim("email");
            // LAB9 Problem 4: partner tokens (a claim of the wrong type is a malformed
            // token)
            tokenUse = claims.getStringClaim("token_use");
            clientId = claims.getStringClaim("client_id");
            scope = claims.getStringClaim("scope");
        } catch (ParseException e) {
            throw new JwtException("Malformed token claims");
        }
        List<String> audience = claims.getAudience();
        return policy.check(new ClaimsPolicy.Claims(
                claims.getIssuer(),
                audience,
                seconds(claims.getExpirationTime()),
                seconds(claims.getNotBeforeTime()),
                claims.getSubject(),
                role,
                email,
                claims.getJWTID(),
                tokenUse,
                clientId,
                scope), now);
    }

    private static Long seconds(Date date) {
        return date == null ? null : date.getTime() / 1000;
    }
}

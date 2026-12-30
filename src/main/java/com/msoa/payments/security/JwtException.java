package com.msoa.payments.security;

/** The token must be rejected with HTTP 401. The message is safe to send to the client. */
public class JwtException extends Exception {

    private static final long serialVersionUID = 1L;

    public JwtException(String message) {
        super(message);
    }
}

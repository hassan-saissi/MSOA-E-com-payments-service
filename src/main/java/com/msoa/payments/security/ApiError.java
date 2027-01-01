package com.msoa.payments.security;

import jakarta.json.Json;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

/**
 * Security errors, with the same body in every service (team decision 8):
 * {"error": "unauthorized" | "forbidden", "message": "..."}.
 */
public final class ApiError {
    private ApiError() {
    }

    /**
     * 401: no token, invalid signature, wrong issuer or audience, expired token.
     */
    public static Response unauthorized(String message) {
        return Response.status(Response.Status.UNAUTHORIZED)
                .header("WWW-Authenticate", "Bearer")
                .type(MediaType.APPLICATION_JSON)
                .entity(body("unauthorized", message))
                .build();
    }

    /** 403: valid token, but missing role or not the owner of the resource. */
    public static Response forbidden(String message) {
        return Response.status(Response.Status.FORBIDDEN)
                .type(MediaType.APPLICATION_JSON)
                .entity(body("forbidden", message))
                .build();
    }

    /**
     * LAB9 Problem 4 - 403 for a partner token without the scope of the operation
     * (RFC 6750 section 3.1),
     * same header and message as Catalog.
     */
    public static Response insufficientScope(String scope) {
        return Response.status(Response.Status.FORBIDDEN)
                .header("WWW-Authenticate", "Bearer error=\"insufficient_scope\", scope=\"" + scope + "\"")
                .type(MediaType.APPLICATION_JSON)
                .entity(body("forbidden", "The access token does not have the required scope: " + scope))
                .build();
    }

    /**
     * 500: the service itself is badly configured (for example the public key is
     * missing).
     */
    public static Response serverError(String message) {
        return Response.status(Response.Status.INTERNAL_SERVER_ERROR)
                .type(MediaType.APPLICATION_JSON)
                .entity(body("server_error", message))
                .build();
    }

    private static String body(String error, String message) {
        return Json.createObjectBuilder()
                .add("error", error)
                .add("message", message)
                .build()
                .toString();
    }
}
package com.msoa.payments.controller;

import com.msoa.payments.messaging.ShipmentPublisher;
import com.msoa.payments.model.Payment;
import com.msoa.payments.security.ApiError;
import com.msoa.payments.security.MtlsHttpClient;
import com.msoa.payments.service.PaymentService;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.SecurityContext;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.io.StringReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

/**
 * Every request has already been authenticated by JwtAuthFilter (no public endpoint).
 * Authorization rules of this class (team decision 7):
 *  - GET /payments                : ADMIN only
 *  - GET /payments/order/{id}     : ADMIN, or the CUSTOMER who owns the order
 *  - POST /payments               : CUSTOMER who owns the order, or ADMIN
 * Ownership of an order is checked with the Orders service, to which the user's token is forwarded
 * (team decision 9), and again here when the order carries its owner.
 */
@Path("/payments")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class PaymentResource {

    /** Names under which the Orders service may expose the owner of an order. */
    private static final List<String> ORDER_OWNER_FIELDS = List.of("userId", "user_id", "customerId");

    @Inject
    private PaymentService paymentService;

    @Inject
    private ShipmentPublisher shipmentPublisher;

    @Inject
    @ConfigProperty(name = "orders.service.url", defaultValue = "http://localhost:8084/api/orders")
    private String ordersServiceUrl;

    // LAB 9 Problem 3: mTLS client (plain HTTP when MTLS_ENABLED is not true)
    private final HttpClient httpClient = MtlsHttpClient.get();
    
    private Response error(Response.Status status, String message) {
        String body = Json.createObjectBuilder().add("message", message).build().toString();
        return Response.status(status).entity(body).build();
    }

    private static boolean isAdmin(SecurityContext sc) {
        return sc.isUserInRole("ADMIN");
    }

    private static boolean isCustomerOrAdmin(SecurityContext sc) {
        return sc.isUserInRole("CUSTOMER") || sc.isUserInRole("ADMIN");
    }

    /** The Authorization header of the incoming request, forwarded unchanged to the Orders service. */
    private static String authorization(HttpHeaders headers) {
        return headers.getHeaderString(HttpHeaders.AUTHORIZATION);
    }

    private HttpRequest.Builder ordersRequest(String path, String authorization) {
        HttpRequest.Builder builder = HttpRequest.newBuilder().uri(URI.create(ordersServiceUrl + path));
        if (authorization != null) {
            builder.header("Authorization", authorization);
        }
        return builder;
    }

    /**
     * Decides from the answer of the Orders service whether the caller may use this order.
     * @return null when access is allowed, otherwise the response to send
     */
    private Response orderAccessDenied(HttpResponse<String> orderResponse, SecurityContext sc) {
        int status = orderResponse.statusCode();
        if (status == 404) {
            return error(Response.Status.NOT_FOUND, "Order not found");
        }
        if (status == 403) {
            return ApiError.forbidden("You are not allowed to use this order");
        }
        if (status != 200) {
            return error(Response.Status.BAD_GATEWAY, "Orders service error");
        }
        if (!isAdmin(sc)) {
            JsonObject order = Json.createReader(new StringReader(orderResponse.body())).readObject();
            for (String field : ORDER_OWNER_FIELDS) {
                JsonValue owner = order.get(field);
                if (owner != null && owner.getValueType() != JsonValue.ValueType.NULL) {
                    String ownerId = (owner instanceof JsonString s) ? s.getString() : owner.toString();
                    if (!ownerId.equals(sc.getUserPrincipal().getName())) {
                        return ApiError.forbidden("This order belongs to another user");
                    }
                    break;
                }
            }
        }
        return null;
    }

    // Récupérer tous les paiements (ADMIN only)
    @GET
    public Response getAllPayments(@Context SecurityContext sc) {
        if (!isAdmin(sc)) {
            return ApiError.forbidden("Only an administrator can list all payments");
        }
        List<Payment> payments = paymentService.getAllPayments();
        return Response.ok(payments).build();
    }

    // Récupérer un paiement par l'ID de sa commande (ADMIN, or the CUSTOMER who owns the order)
    @GET
    @Path("order/{orderId}")
    public Response getPaymentById(@PathParam("orderId") String orderId,
                                   @Context SecurityContext sc,
                                   @Context HttpHeaders headers) {
        if (!isCustomerOrAdmin(sc)) {
            return ApiError.forbidden("Role CUSTOMER or ADMIN required");
        }
        if (!isAdmin(sc)) {
            try {
                HttpResponse<String> orderResponse = httpClient.send(
                        ordersRequest("/" + orderId, authorization(headers)).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                Response denied = orderAccessDenied(orderResponse, sc);
                if (denied != null) {
                    return denied;
                }
            } catch (Exception e) {
                return error(Response.Status.INTERNAL_SERVER_ERROR, "Internal error: " + e.getMessage());
            }
        }
        return paymentService.getPaymentByOrderId(orderId)
                .map(p -> Response.ok(p).build())
                .orElseGet(() -> error(Response.Status.NOT_FOUND, "Payment not found for order " + orderId));
    }

    // Créer un paiement avec intégration réelle Orders-Service (CUSTOMER who owns the order, or ADMIN)
    @POST
    public Response createPayment(Payment payment,
                                  @Context SecurityContext sc,
                                  @Context HttpHeaders headers) {
        if (!isCustomerOrAdmin(sc)) {
            return ApiError.forbidden("Role CUSTOMER or ADMIN required");
        }
        String authorization = authorization(headers);
        try {
            if (payment == null || payment.getOrderId() == null || payment.getOrderId().isBlank()) {
                return error(Response.Status.BAD_REQUEST, "orderId is required");
            }
            String method = payment.getMethod() == null ? "CARD" : payment.getMethod().toUpperCase();
            if (!List.of("CARD", "CASH").contains(method)) {
                return error(Response.Status.BAD_REQUEST, "Invalid payment method");
            }
            String orderId = payment.getOrderId();

            // 1. Verify the order (the user's token is forwarded: Orders also applies its own rules)
            HttpResponse<String> checkResponse = httpClient.send(
                    ordersRequest("/" + orderId, authorization).GET().build(),
                    HttpResponse.BodyHandlers.ofString());

            Response denied = orderAccessDenied(checkResponse, sc);
            if (denied != null) {
                return denied;
            }

            JsonObject order = Json.createReader(new StringReader(checkResponse.body())).readObject();
            String status = order.getString("status", "");
            if (!"PENDING_PAYMENT".equals(status)) {
                return error(Response.Status.CONFLICT, "Order is not awaiting payment (status: " + status + ")");
            }

            // 2. Server-side values only: ignore anything the client sent
            Payment toSave = new Payment();
            toSave.setOrderId(orderId);
            toSave.setAmount(order.getJsonNumber("total").doubleValue());
            toSave.setMethod(method);
            Payment created = paymentService.createPayment(toSave);

            // 3. Mark the order PAID (token forwarded)
            HttpRequest patch = ordersRequest("/" + orderId + "/status", authorization)
                    .header("Content-Type", "application/json")
                    .method("PATCH", HttpRequest.BodyPublishers.ofString("{\"status\":\"PAID\"}"))
                    .build();
            HttpResponse<String> patchResponse = httpClient.send(patch, HttpResponse.BodyHandlers.ofString());

            if (patchResponse.statusCode() != 200 && patchResponse.statusCode() != 204) {
                paymentService.markAsFailed(created.getId());
                return error(Response.Status.BAD_GATEWAY, "Could not update order to PAID. Payment marked FAILED.");
            }

            shipmentPublisher.publishShipmentRequested(created);

            return Response.status(Response.Status.CREATED).entity(created).build();

        } catch (Exception e) {
            return error(Response.Status.INTERNAL_SERVER_ERROR, "Internal error: " + e.getMessage());
        }
    }
}

package com.binaq.composition_layer.controller;

import com.binaq.proto.common.v1.RequestContext;
import com.binaq.proto.lms.v1.*;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;

import static com.binaq.composition_layer.utils.CompositeLayerUtils.buildContext;

@RestController
@RequestMapping("/api/v1")
public class PaymentController {

    public record CreateCheckoutPayload(
            String itemType,   // "COURSE_ONE_TIME", "COURSE_SUBSCRIPTION", "OFFICE_HOUR_SLOT"
            String courseId,
            String slotId,
            String provider,   // "STRIPE", "APPLE_PAY", "GOOGLE_PAY", "PAYPAL"
            String agenda
    ) {}

    public record CheckoutSessionResponse(
            String orderId,
            String itemType,
            String itemTitle,
            String billingInterval,
            long amountCents,
            String currency,
            String provider,
            String checkoutUrl,
            boolean sandboxMode
    ) {}

    private final LmsCoreServiceGrpc.LmsCoreServiceBlockingStub lmsStub;
    private final RabbitTemplate rabbitTemplate;
    private final WebClient webClient;
    private final ObjectMapper objectMapper;

    private final String publicBaseUrl;
    private final String stripeSecretKey;
    private final String stripeWebhookSecret;
    private final String paypalClientId;
    private final String paypalSecret;
    private final String paypalBaseUrl;

    public PaymentController(
            LmsCoreServiceGrpc.LmsCoreServiceBlockingStub lmsStub,
            RabbitTemplate rabbitTemplate,
            ObjectMapper objectMapper,
            @Value("${PUBLIC_BASE_URL:http://localhost}") String publicBaseUrl,
            @Value("${stripe-secret-key:}") String stripeSecretKey,
            @Value("${stripe-webhook-secret:}") String stripeWebhookSecret,
            @Value("${paypal-client-id:}") String paypalClientId,
            @Value("${paypal-secret:}") String paypalSecret,
            @Value("${PAYPAL_BASE_URL:https://paypal.com}") String paypalBaseUrl) {
        this.lmsStub = lmsStub;
        this.rabbitTemplate = rabbitTemplate;
        this.objectMapper = objectMapper;
        this.webClient = WebClient.builder().build();
        this.publicBaseUrl = publicBaseUrl.replaceAll("/+$", "");
        this.stripeSecretKey = stripeSecretKey != null ? stripeSecretKey.trim() : "";
        this.stripeWebhookSecret = stripeWebhookSecret != null ? stripeWebhookSecret.trim() : "";
        this.paypalClientId = paypalClientId != null ? paypalClientId.trim() : "";
        this.paypalSecret = paypalSecret != null ? paypalSecret.trim() : "";
        this.paypalBaseUrl = paypalBaseUrl.replaceAll("/+$", "");
    }

    @PostMapping("/payments/checkout")
    public Mono<ResponseEntity<CheckoutSessionResponse>> createCheckout(
            @AuthenticationPrincipal Jwt jwt,
            @RequestBody CreateCheckoutPayload body) {

        RequestContext ctx = buildContext(jwt);
        String studentName = resolveDisplayName(jwt);
        String studentEmail = jwt != null && jwt.getClaimAsString("email") != null
                ? jwt.getClaimAsString("email") : "";
        String provider = body.provider() != null && !body.provider().isBlank()
                ? body.provider().trim().toUpperCase() : "STRIPE";

        return Mono.fromCallable(() -> {
                    try {
                        return lmsStub.createCheckoutOrder(CreateCheckoutOrderRequest.newBuilder()
                                .setCtx(ctx)
                                .setItemType(body.itemType() != null ? body.itemType() : "COURSE_ONE_TIME")
                                .setCourseId(body.courseId() != null ? body.courseId() : "")
                                .setSlotId(body.slotId() != null ? body.slotId() : "")
                                .setProvider(provider)
                                .setStudentName(studentName)
                                .setStudentEmail(studentEmail)
                                .setAgenda(body.agenda() != null ? body.agenda() : "")
                                .build());
                    } catch (io.grpc.StatusRuntimeException ex) {
                        if (ex.getStatus().getCode() == io.grpc.Status.Code.ALREADY_EXISTS) {
                            throw new ResponseStatusException(HttpStatus.CONFLICT, ex.getStatus().getDescription());
                        }
                        if (ex.getStatus().getCode() == io.grpc.Status.Code.NOT_FOUND) {
                            throw new ResponseStatusException(HttpStatus.NOT_FOUND, ex.getStatus().getDescription());
                        }
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getStatus().getDescription());
                    }
                }).subscribeOn(Schedulers.boundedElastic())
                .flatMap(order -> buildProviderSession(order, body.courseId(), studentEmail));
    }

    private Mono<ResponseEntity<CheckoutSessionResponse>> buildProviderSession(
            CheckoutOrderItem order,
            String courseId,
            String studentEmail) {

        String returnPath = (courseId != null && !courseId.isBlank())
                ? "/courses/" + courseId + "?payment=success&orderId=" + order.getOrderId()
                : "/dashboard?payment=success&orderId=" + order.getOrderId();
        String cancelPath = (courseId != null && !courseId.isBlank())
                ? "/courses/" + courseId + "?payment=cancelled"
                : "/courses?payment=cancelled";

        // 1. PayPal Checkout Session
        if ("PAYPAL".equals(order.getProvider()) && !paypalClientId.isEmpty() && !paypalSecret.isEmpty()) {
            return createPayPalCheckout(order, returnPath, cancelPath);
        }

        // 2. Stripe Checkout Session (supports Card, Apple Pay, and Google Pay automatically)
        if (!stripeSecretKey.isEmpty() && !"PAYPAL".equals(order.getProvider())) {
            return createStripeCheckout(order, studentEmail, returnPath, cancelPath);
        }

        // 3. Local Dev Sandbox Fallback when Stripe/PayPal keys are not configured in Vault
        return Mono.just(ResponseEntity.ok(new CheckoutSessionResponse(
                order.getOrderId(),
                order.getItemType(),
                order.getItemTitle(),
                order.getBillingInterval(),
                order.getAmountCents(),
                order.getCurrency(),
                order.getProvider(),
                "",
                true
        )));
    }

    private Mono<ResponseEntity<CheckoutSessionResponse>> createStripeCheckout(
            CheckoutOrderItem order,
            String studentEmail,
            String returnPath,
            String cancelPath) {

        boolean isSub = "COURSE_SUBSCRIPTION".equals(order.getItemType());
        var form = BodyInserters.fromFormData("mode", isSub ? "subscription" : "payment")
                .with("success_url", publicBaseUrl + returnPath)
                .with("cancel_url", publicBaseUrl + cancelPath)
                .with("client_reference_id", order.getOrderId())
                .with("metadata[order_id]", order.getOrderId())
                .with("line_items[0][quantity]", "1")
                .with("line_items[0][price_data][currency]", order.getCurrency().toLowerCase())
                .with("line_items[0][price_data][unit_amount]", String.valueOf(order.getAmountCents()))
                .with("line_items[0][price_data][product_data][name]", order.getItemTitle());

        if (!studentEmail.isBlank()) {
            form = form.with("customer_email", studentEmail);
        }

        if (isSub) {
            String interval = switch (order.getBillingInterval()) {
                case "YEARLY" -> "year";
                default -> "month";
            };
            int intervalCount = switch (order.getBillingInterval()) {
                case "QUARTERLY" -> 3;
                case "SEMI_ANNUAL" -> 6;
                default -> 1;
            };
            form = form
                    .with("line_items[0][price_data][recurring][interval]", interval)
                    .with("line_items[0][price_data][recurring][interval_count]", String.valueOf(intervalCount));
        }

        return webClient.post()
                .uri("https://stripe.com")
                .headers(h -> h.setBearerAuth(stripeSecretKey))
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .bodyToMono(String.class)
                .map(raw -> {
                    JsonNode json = objectMapper.readTree(raw);
                    String checkoutUrl = json.path("url").asString("");
                    return ResponseEntity.ok(new CheckoutSessionResponse(
                            order.getOrderId(),
                            order.getItemType(),
                            order.getItemTitle(),
                            order.getBillingInterval(),
                            order.getAmountCents(),
                            order.getCurrency(),
                            order.getProvider(),
                            checkoutUrl,
                            false
                    ));
                });
    }

    private Mono<ResponseEntity<CheckoutSessionResponse>> createPayPalCheckout(
            CheckoutOrderItem order,
            String returnPath,
            String cancelPath) {

        String basicAuth = Base64.getEncoder()
                .encodeToString((paypalClientId + ":" + paypalSecret).getBytes(StandardCharsets.UTF_8));
        String formattedAmount = String.format("%.2f", order.getAmountCents() / 100.0);

        return webClient.post()
                .uri(paypalBaseUrl + "/v1/oauth2/token")
                .header("Authorization", "Basic " + basicAuth)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(BodyInserters.fromFormData("grant_type", "client_credentials"))
                .retrieve()
                .bodyToMono(String.class)
                .flatMap(tokenRaw -> {
                    String accessToken = objectMapper.readTree(tokenRaw).path("access_token").asString("");
                    Map<String, Object> payload = Map.of(
                            "intent", "CAPTURE",
                            "purchase_units", java.util.List.of(Map.of(
                                    "reference_id", order.getOrderId(),
                                    "custom_id", order.getOrderId(),
                                    "description", order.getItemTitle(),
                                    "amount", Map.of(
                                            "currency_code", order.getCurrency(),
                                            "value", formattedAmount
                                    )
                            )),
                            "application_context", Map.of(
                                    "return_url", publicBaseUrl + returnPath,
                                    "cancel_url", publicBaseUrl + cancelPath
                            )
                    );

                    return webClient.post()
                            .uri(paypalBaseUrl + "/v2/checkout/orders")
                            .headers(h -> h.setBearerAuth(accessToken))
                            .contentType(MediaType.APPLICATION_JSON)
                            .bodyValue(payload)
                            .retrieve()
                            .bodyToMono(String.class)
                            .map(orderRaw -> {
                                JsonNode node = objectMapper.readTree(orderRaw);
                                String approveUrl = "";
                                for (JsonNode link : node.path("links")) {
                                    if ("approve".equals(link.path("rel").asString())) {
                                        approveUrl = link.path("href").asString("");
                                        break;
                                    }
                                }
                                return ResponseEntity.ok(new CheckoutSessionResponse(
                                        order.getOrderId(),
                                        order.getItemType(),
                                        order.getItemTitle(),
                                        order.getBillingInterval(),
                                        order.getAmountCents(),
                                        order.getCurrency(),
                                        "PAYPAL",
                                        approveUrl,
                                        false
                                ));
                            });
                });
    }

    /**
     * Local dev / sandbox confirmation endpoint (disabled when live Stripe/PayPal keys are active).
     */
    @PostMapping("/payments/checkout/{orderId}/sandbox-complete")
    public Mono<ResponseEntity<Map<String, Object>>> completeSandboxOrder(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String orderId) {

        boolean hasLiveKeys = !stripeSecretKey.isEmpty() || !paypalClientId.isEmpty();
        if (hasLiveKeys) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Sandbox completion disabled when live keys are active");
        }

        RequestContext ctx = buildContext(jwt);

        return Mono.fromCallable(() -> {
            var res = lmsStub.confirmPaymentOrder(ConfirmPaymentOrderRequest.newBuilder()
                    .setOrderId(orderId)
                    .setProvider("SANDBOX")
                    .setProviderSessionId("sbx_" + orderId)
                    .setProviderSubscriptionId("sub_sbx_" + orderId)
                    .build());

            if ("OFFICE_HOUR_SLOT".equals(res.getItemType())) {
                publishEvent("office_hours.booked", Map.of(
                        "tenant_id", ctx.getTenantId(),
                        "user_id", ctx.getUserId(),
                        "course_id", res.getCourseId(),
                        "room_url", "/live/" + res.getRoomId()
                ));
            }

            return ResponseEntity.ok(Map.<String, Object>of(
                    "success", res.getSuccess(),
                    "itemType", res.getItemType(),
                    "courseId", res.getCourseId(),
                    "appointmentId", res.getAppointmentId(),
                    "roomId", res.getRoomId(),
                    "accessExpiresAt", res.getAccessExpiresAt()
            ));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    /**
     * Unauthenticated webhook endpoint for Stripe & PayPal asynchronous payment & subscription renewal events.
     */
    @PostMapping("/public/payments/webhook/{provider}")
    public Mono<ResponseEntity<Map<String, Boolean>>> handleProviderWebhook(
            @PathVariable String provider,
            @RequestHeader(value = "Stripe-Signature", required = false) String stripeSig,
            @RequestBody String rawPayload) {

        return Mono.fromCallable(() -> {
            String normalized = provider.trim().toUpperCase();
            JsonNode event = objectMapper.readTree(rawPayload);

            if ("STRIPE".equals(normalized)) {
                if (!stripeWebhookSecret.isEmpty() && !verifyStripeSignature(rawPayload, stripeSig, stripeWebhookSecret)) {
                    throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid Stripe webhook signature");
                }

                String type = event.path("type").asString("");
                JsonNode obj = event.path("data").path("object");

                if ("checkout.session.completed".equals(type)) {
                    String orderId = obj.path("metadata").path("order_id")
                            .asString(obj.path("client_reference_id").asString(""));
                    String sessionId = obj.path("id").asString("");
                    String subscriptionId = obj.path("subscription").asString("");

                    if (!orderId.isBlank()) {
                        lmsStub.confirmPaymentOrder(ConfirmPaymentOrderRequest.newBuilder()
                                .setOrderId(orderId)
                                .setProvider("STRIPE")
                                .setProviderSessionId(sessionId)
                                .setProviderSubscriptionId(subscriptionId)
                                .build());
                    }
                } else if ("invoice.paid".equals(type)) {
                    String subId = obj.path("subscription").asString("");
                    if (!subId.isBlank()) {
                        lmsStub.renewCourseSubscription(RenewSubscriptionRequest.newBuilder()
                                .setProviderSubscriptionId(subId)
                                .build());
                    }
                }
            } else if ("PAYPAL".equals(normalized)) {
                String eventType = event.path("event_type").asString("");
                JsonNode resource = event.path("resource");

                if ("CHECKOUT.ORDER.APPROVED".equals(eventType) || "PAYMENT.CAPTURE.COMPLETED".equals(eventType)) {
                    String orderId = resource.path("custom_id").asString("");
                    if (orderId.isBlank() && resource.path("purchase_units").isArray() && !resource.path("purchase_units").isEmpty()) {
                        orderId = resource.path("purchase_units").get(0).path("custom_id").asString("");
                    }
                    String captureId = resource.path("id").asString("");
                    if (!orderId.isBlank()) {
                        lmsStub.confirmPaymentOrder(ConfirmPaymentOrderRequest.newBuilder()
                                .setOrderId(orderId)
                                .setProvider("PAYPAL")
                                .setProviderSessionId(captureId)
                                .build());
                    }
                } else if ("PAYMENT.SALE.COMPLETED".equals(eventType)) {
                    String billingAgreementId = resource.path("billing_agreement_id").asString("");
                    if (!billingAgreementId.isBlank()) {
                        lmsStub.renewCourseSubscription(RenewSubscriptionRequest.newBuilder()
                                .setProviderSubscriptionId(billingAgreementId)
                                .build());
                    }
                }
            }

            return ResponseEntity.ok(Map.of("received", true));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private boolean verifyStripeSignature(String payload, String sigHeader, String secret) {
        if (sigHeader == null || sigHeader.isBlank()) return false;
        try {
            String timestamp = null;
            String v1 = null;
            for (String part : sigHeader.split(",")) {
                String[] kv = part.trim().split("=", 2);
                if (kv.length == 2) {
                    if ("t".equals(kv[0])) timestamp = kv[1];
                    if ("v1".equals(kv[0])) v1 = kv[1];
                }
            }
            if (timestamp == null || v1 == null) return false;

            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal((timestamp + "." + payload).getBytes(StandardCharsets.UTF_8));
            String expected = HexFormat.of().formatHex(digest);
            return expected.equalsIgnoreCase(v1);
        } catch (Exception e) {
            return false;
        }
    }

    private String resolveDisplayName(Jwt jwt) {
        if (jwt == null) return "Learner";
        String name = jwt.getClaimAsString("name");
        if (name != null && !name.isBlank()) return name;
        String username = jwt.getClaimAsString("preferred_username");
        return (username != null && !username.isBlank()) ? username : jwt.getSubject();
    }

    private void publishEvent(String routingKey, Map<String, Object> payload) {
        try {
            rabbitTemplate.convertAndSend("binaq.events", routingKey, payload);
        } catch (Exception ignored) {
        }
    }
}




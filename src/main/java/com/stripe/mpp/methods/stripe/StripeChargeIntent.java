package com.stripe.mpp.methods.stripe;

import com.stripe.mpp.Credential;
import com.stripe.mpp.Receipt;
import com.stripe.mpp.error.InvalidChallengeException;
import com.stripe.mpp.error.PaymentExpiredException;
import com.stripe.mpp.error.VerificationFailedException;
import com.stripe.mpp.server.Intent;
import com.stripe.mpp.store.MemoryStore;
import com.stripe.mpp.store.Store;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Server-side intent that verifies Stripe payments using Shared Payment Granted Tokens (SPT).
 *
 * <p>The client credential payload must contain:
 * <ul>
 *   <li>{@code "spt"} — the Shared Payment Granted Token from Stripe</li>
 *   <li>{@code "externalId"} — optional external tracking identifier</li>
 * </ul>
 *
 * <p>Create the intent once and reuse it across requests.
 *
 * <pre>{@code
 * // At startup:
 * StripeChargeIntent intent = Stripe.chargeIntent(secretKey);
 *
 * // In your HTTP handler:
 * VerifyResult result = server.charge(
 *     request.getHeader("Authorization"),
 *     intent,
 *     "10.00", "usd", networkId
 * );
 * }</pre>
 */
public class StripeChargeIntent implements Intent {

    private static final String REPLAY_KEY_PREFIX = "stripe:payment-intent:";
    private static final String ALREADY_PROCESSED = "Payment has already been processed";

    private final String secretKey;
    private final int decimals;
    private final StripeApi stripeApi;
    private final Store store;

    /** Constructs an intent with a process-local replay store. */
    public StripeChargeIntent(String secretKey) {
        this(secretKey, new MemoryStore());
    }

    /** Constructs an intent with a replay store. Use a durable, shared store in production. */
    public StripeChargeIntent(String secretKey, Store store) {
        this(secretKey, StripeDefaults.DEFAULT_DECIMALS, new StripeApi(), store);
    }

    StripeChargeIntent(String secretKey, int decimals, StripeApi stripeApi, Store store) {
        this.secretKey = secretKey;
        this.decimals = decimals;
        this.stripeApi = stripeApi;
        this.store = Objects.requireNonNull(store, "store");
    }

    @Override
    public String name() { return "charge"; }

    @Override
    @SuppressWarnings("unchecked")
    public Receipt verify(Credential credential, Map<String, Object> request) {
        if (!(credential.payload() instanceof Map<?, ?>)) {
            throw new VerificationFailedException("missing or invalid payload");
        }
        Map<String, Object> payload = (Map<String, Object>) credential.payload();

        String spt = (String) payload.get("spt");
        if (spt == null) {
            throw new VerificationFailedException("missing spt in payload");
        }
        String credentialExternalId = stringValue(payload.get("externalId"), "externalId");
        String requestExternalId = stringValue(request.get("externalId"), "externalId");
        if (requestExternalId != null && !Objects.equals(credentialExternalId, requestExternalId)) {
            throw new InvalidChallengeException(
                credential.challenge().id(),
                "credential externalId does not match request externalId"
            );
        }

        String expires = credential.challenge().expires();
        if (expires != null) {
            try {
                if (Instant.parse(expires).isBefore(Instant.now())) {
                    throw new PaymentExpiredException(expires);
                }
            } catch (DateTimeParseException e) {
                throw new VerificationFailedException("invalid expiry format");
            }
        }

        String amount   = (String) request.get("amount");
        String currency = (String) request.get("currency");

        long amountMinorUnits;
        try {
            amountMinorUnits = new BigDecimal(amount)
                .multiply(BigDecimal.TEN.pow(decimals))
                .setScale(0, RoundingMode.UNNECESSARY)
                .longValueExact();
        } catch (Exception e) {
            throw new VerificationFailedException("invalid amount: " + amount);
        }

        Map<String, Object> methodDetails = methodDetails(request);
        List<String> paymentMethodTypes = paymentMethodTypes(methodDetails);
        Map<String, String> metadata = extractMetadata(methodDetails);
        String challengeId = credential.challenge().id();
        StripeApi.Result result = stripeApi.createAndConfirm(
            secretKey, amountMinorUnits, currency, spt, paymentMethodTypes, metadata, challengeId);

        if (result.replayed()) {
            throw new VerificationFailedException(ALREADY_PROCESSED);
        }
        if ("requires_action".equals(result.status())) {
            throw new com.stripe.mpp.error.PaymentActionRequiredException(
                "PaymentIntent " + result.id() + " requires action");
        }
        if (!"succeeded".equals(result.status())) {
            throw new VerificationFailedException(
                "PaymentIntent " + result.id() + " has status: " + result.status());
        }

        String paymentIntentId = result.id();
        if (paymentIntentId == null || paymentIntentId.isBlank()) {
            throw new VerificationFailedException("missing PaymentIntent ID");
        }
        if (!store.tryClaim(REPLAY_KEY_PREFIX + paymentIntentId)) {
            throw new VerificationFailedException(ALREADY_PROCESSED);
        }
        return Receipt.success(paymentIntentId, "stripe", requestExternalId);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> methodDetails(Map<String, Object> request) {
        Object methodDetails = request.get("methodDetails");
        if (!(methodDetails instanceof Map<?, ?>)) {
            throw new VerificationFailedException("missing or invalid methodDetails");
        }
        return (Map<String, Object>) methodDetails;
    }

    @SuppressWarnings("unchecked")
    private static List<String> paymentMethodTypes(Map<String, Object> methodDetails) {
        Object value = methodDetails.get("paymentMethodTypes");
        if (!(value instanceof List<?>)) {
            throw new VerificationFailedException("missing methodDetails.paymentMethodTypes");
        }
        try {
            return StripeMethod.requirePaymentMethodTypes((List<String>) value);
        } catch (ClassCastException | IllegalArgumentException e) {
            throw new VerificationFailedException("invalid methodDetails.paymentMethodTypes");
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> extractMetadata(Map<String, Object> methodDetails) {
        Object meta = methodDetails.get("metadata");
        if (!(meta instanceof Map<?, ?>)) return null;
        return (Map<String, String>) meta;
    }

    private static String stringValue(Object value, String field) {
        if (value == null) return null;
        if (!(value instanceof String)) {
            throw new VerificationFailedException(field + " must be a string");
        }
        return (String) value;
    }
}

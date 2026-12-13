package com.stripe.mpp.methods.stripe;

import com.stripe.mpp.server.Intent;
import com.stripe.mpp.server.Method;
import com.stripe.mpp.store.MemoryStore;
import com.stripe.mpp.store.Store;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * MPP payment method for Stripe.
 *
 * <pre>{@code
 * StripeMethod stripe = StripeMethod.of(secretKey, networkId).build();
 *
 * StripeMethod stripe = StripeMethod.of(secretKey, networkId)
 *     .paymentMethods(List.of("card", "link"))
 *     .metadata(Map.of("source", "mpp"))
 *     .build();
 * }</pre>
 */
public class StripeMethod implements Method {

    private final String networkId;
    private final List<String> paymentMethods;
    private final Map<String, String> metadata;
    private final String externalId;
    private final StripeChargeIntent chargeIntent;

    private StripeMethod(
        String secretKey,
        String networkId,
        List<String> paymentMethods,
        Map<String, String> metadata,
        String externalId,
        Store store
    ) {
        this.networkId      = networkId;
        this.paymentMethods = requirePaymentMethodTypes(paymentMethods);
        this.metadata       = metadata;
        this.externalId     = externalId;
        this.chargeIntent   = new StripeChargeIntent(secretKey, store);
    }

    /**
     * Starts a builder for a Stripe payment method.
     *
     * @param secretKey Stripe secret API key
     * @param networkId Stripe profile/network identifier sent to the client in the challenge
     */
    public static Builder of(String secretKey, String networkId) {
        return new Builder(secretKey, networkId);
    }

    public static final class Builder {
        private final String secretKey;
        private final String networkId;
        private List<String> paymentMethods = List.of("card");
        private Map<String, String> metadata;
        private String externalId;
        private Store store;

        private Builder(String secretKey, String networkId) {
            this.secretKey = secretKey;
            this.networkId = networkId;
        }

        /** Restrict which Stripe payment method types the client may use (e.g. {@code "card"}, {@code "link"}). */
        public Builder paymentMethods(List<String> paymentMethods) {
            this.paymentMethods = paymentMethods;
            return this;
        }

        /** Metadata attached to created Stripe PaymentIntents. */
        public Builder metadata(Map<String, String> metadata) {
            this.metadata = metadata;
            return this;
        }

        /** External ID bound into the challenge request for receipt attribution. */
        public Builder externalId(String externalId) {
            this.externalId = externalId;
            return this;
        }

        /** Configures the replay store. Use a durable store shared across servers in production. */
        public Builder store(Store store) {
            this.store = Objects.requireNonNull(store, "store");
            return this;
        }

        public StripeMethod build() {
            return new StripeMethod(secretKey, networkId, paymentMethods, metadata, externalId,
                store != null ? store : new MemoryStore());
        }
    }

    @Override public String name() { return "stripe"; }

    @Override
    public List<Class<? extends Intent>> intents() {
        return List.of(StripeChargeIntent.class);
    }

    /** Returns the pre-configured charge intent to pass to {@link com.stripe.mpp.server.MppHandler#charge}. */
    public StripeChargeIntent chargeIntent() { return chargeIntent; }

    @Override
    public Map<String, Object> transformRequest(Map<String, Object> request) {
        Map<String, Object> methodDetails = new LinkedHashMap<>();
        methodDetails.put("networkId", networkId);
        methodDetails.put("paymentMethodTypes", paymentMethods);
        if (metadata       != null) methodDetails.put("metadata", metadata);

        Map<String, Object> result = new LinkedHashMap<>(request);
        result.put("methodDetails", methodDetails);
        if (externalId != null && !result.containsKey("externalId")) result.put("externalId", externalId);
        return result;
    }

    static List<String> requirePaymentMethodTypes(List<String> paymentMethodTypes) {
        if (paymentMethodTypes == null) {
            return List.of("card");
        }
        if (paymentMethodTypes.isEmpty()) {
            throw new IllegalArgumentException("paymentMethods must be a non-empty list");
        }
        for (String type : paymentMethodTypes) {
            if (type == null || type.trim().isEmpty()) {
                throw new IllegalArgumentException("paymentMethods must contain non-empty strings");
            }
        }
        return List.copyOf(paymentMethodTypes);
    }
}

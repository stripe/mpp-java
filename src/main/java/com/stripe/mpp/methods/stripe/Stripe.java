package com.stripe.mpp.methods.stripe;

import com.stripe.mpp.store.Store;

import java.util.List;
import java.util.Map;

/**
 * Factory for Stripe payment objects.
 *
 * <pre>{@code
 * StripeMethod stripe = Stripe.method(secretKey, networkId);
 *
 * MppHandler server = Mpp.create(stripe, "api.example.com", mppSecretKey);
 *
 * // In your HTTP handler:
 * VerifyResult result = server.charge(
 *     request.getHeader("Authorization"),
 *     stripe.chargeIntent(),
 *     "10.00", "usd", networkId
 * );
 * }</pre>
 */
public final class Stripe {
    private Stripe() {}

    /**
     * Returns a {@link StripeMethod} with default settings.
     *
     * @param secretKey Stripe secret API key
     * @param networkId Stripe profile/network identifier sent to the client in the challenge
     */
    public static StripeMethod method(String secretKey, String networkId) {
        return method(secretKey, networkId, List.of("card"), null);
    }

    /**
     * Returns a {@link StripeMethod} with full configuration.
     *
     * @param secretKey      Stripe secret API key
     * @param networkId      Stripe network identifier sent to the client in the challenge
     * @param paymentMethods allowed payment method types (e.g. {@code List.of("card", "link")}); defaults to card if null
     * @param metadata       optional metadata attached to created PaymentIntents; may be null
     */
    public static StripeMethod method(
        String secretKey,
        String networkId,
        List<String> paymentMethods,
        Map<String, String> metadata
    ) {
        return method(secretKey, networkId, paymentMethods, metadata, null);
    }

    /**
     * Returns a {@link StripeMethod} with full configuration and a request-bound external ID.
     */
    public static StripeMethod method(
        String secretKey,
        String networkId,
        List<String> paymentMethods,
        Map<String, String> metadata,
        String externalId
    ) {
        return StripeMethod.of(secretKey, networkId)
            .paymentMethods(paymentMethods)
            .metadata(metadata)
            .externalId(externalId)
            .build();
    }

    /**
     * Returns a standalone {@link StripeChargeIntent} for use when you manage
     * the {@link StripeMethod} yourself.
     */
    public static StripeChargeIntent chargeIntent(String secretKey) {
        return new StripeChargeIntent(secretKey);
    }

    /** Returns a standalone charge intent with a custom replay store. */
    public static StripeChargeIntent chargeIntent(String secretKey, Store store) {
        return new StripeChargeIntent(secretKey, store);
    }
}

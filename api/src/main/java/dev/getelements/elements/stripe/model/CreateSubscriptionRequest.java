package dev.getelements.elements.stripe.model;

import java.util.List;
import java.util.Map;

/**
 * Request body for creating a Stripe subscription.
 *
 * @param priceId        Stripe price ID ({@code price_...}); the customer must already have a default
 *                       payment method on file (attached via {@code createSetupIntent})
 * @param description    optional description stored on the subscription for dashboard reconciliation
 * @param metadata       optional key-value pairs stored on the subscription (e.g. {@code org_id},
 *                       {@code addon_id}) for reconciliation in the Stripe dashboard
 * @param idempotencyKey optional caller-supplied idempotency key; retrying the same key is a no-op —
 *                       Stripe returns the original result without creating a duplicate subscription
 * @param priceIds       multi-item form: create the subscription with one item per price. Exactly one
 *                       of {@code priceId} / {@code priceIds} must be set. Use this for plan
 *                       subscriptions that carry several metered products on one invoice; all prices
 *                       must share the subscription's currency.
 */
public record CreateSubscriptionRequest(
        String priceId,
        String description,
        Map<String, String> metadata,
        String idempotencyKey,
        List<String> priceIds) {

    /** Compatibility constructor for callers predating the multi-item form (single price). */
    public CreateSubscriptionRequest(
            String priceId,
            String description,
            Map<String, String> metadata,
            String idempotencyKey) {
        this(priceId, description, metadata, idempotencyKey, null);
    }

    /** Convenience factory for the common case where only a price ID is needed. */
    public static CreateSubscriptionRequest of(String priceId) {
        return new CreateSubscriptionRequest(priceId, null, null, null);
    }

    /** Convenience factory for the multi-item form (one item per price, no metadata). */
    public static CreateSubscriptionRequest ofPrices(List<String> priceIds) {
        return new CreateSubscriptionRequest(null, null, null, null, priceIds);
    }

}

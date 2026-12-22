package dev.getelements.elements.stripe.model;

import java.util.List;

/**
 * Current status of a Stripe subscription.
 *
 * @param subscriptionId   Stripe subscription ID ({@code sub_...})
 * @param status            Stripe subscription status (e.g. {@code "active"}, {@code "canceled"})
 * @param currentPeriodEnd  ISO-8601 timestamp when the current billing period ends
 * @param items             the subscription's item lines, keyed by price id — lets callers reconcile
 *                          a live subscription against a desired price catalog (e.g. the metered
 *                          products a plan subscription must cover)
 */
public record SubscriptionStatusResponse(
        String subscriptionId,
        String status,
        String currentPeriodEnd,
        List<SubscriptionItemSummary> items) {

    /** Compatibility constructor for callers predating the items component (empty items). */
    public SubscriptionStatusResponse(String subscriptionId, String status, String currentPeriodEnd) {
        this(subscriptionId, status, currentPeriodEnd, List.of());
    }

}

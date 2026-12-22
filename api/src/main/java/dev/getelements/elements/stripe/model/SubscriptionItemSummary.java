package dev.getelements.elements.stripe.model;

/**
 * One item line on a Stripe subscription.
 *
 * @param id      the Stripe SubscriptionItem id ({@code si_...})
 * @param priceId the Stripe Price id ({@code price_...}) the item bills
 */
public record SubscriptionItemSummary(String id, String priceId) {
}

package dev.getelements.elements.stripe.model;

import java.util.List;

/**
 * Request body for replacing a subscription's items.
 *
 * @param priceIds the desired price set ({@code price_...}); the subscription's items are reconciled
 *                 to exactly this list — items on listed prices are kept, missing prices are added,
 *                 and items on unlisted prices are deleted. Idempotent when the items already match.
 */
public record UpdateSubscriptionItemsRequest(List<String> priceIds) {
}

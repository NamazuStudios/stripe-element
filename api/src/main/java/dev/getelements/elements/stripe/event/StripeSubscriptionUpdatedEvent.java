package dev.getelements.elements.stripe.event;

import dev.getelements.elements.sdk.Event;
import dev.getelements.elements.stripe.StripeEvents;
import dev.getelements.elements.stripe.model.SubscriptionItemSummary;

import java.util.Arrays;
import java.util.List;

public record StripeSubscriptionUpdatedEvent(
        String subscriptionId,
        String customerId,
        String status,
        String orgId,
        List<SubscriptionItemSummary> items) implements Event {

    /** Compatibility constructor for consumers predating the items component (empty items). */
    public StripeSubscriptionUpdatedEvent(String subscriptionId, String customerId, String status, String orgId) {
        this(subscriptionId, customerId, status, orgId, List.of());
    }

    @Override
    public String getEventName() {
        return StripeEvents.SUBSCRIPTION_UPDATED;
    }

    @Override
    public List<Object> getEventArguments() {
        // Arrays.asList, not List.of — orgId is nullable, and List.of NPEs on null elements.
        return Arrays.asList(subscriptionId, customerId, status, orgId, items);
    }

}

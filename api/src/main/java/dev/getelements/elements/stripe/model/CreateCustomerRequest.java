package dev.getelements.elements.stripe.model;

/**
 * Request body for creating a Stripe customer.
 *
 * @param email   customer email address (optional)
 * @param name    customer display name (optional)
 * @param orgId   platform org ID stored in the customer's Stripe metadata under the standard org
 *                key, so find-or-create lookups ({@code GET /stripe/customers/search?key=orgId})
 *                and webhook reverse-lookups resolve back to the org
 */
public record CreateCustomerRequest(
        String email,
        String name,
        String orgId) {

    /** Convenience factory for the common case where only the org association is needed. */
    public static CreateCustomerRequest forOrg(String orgId) {
        return new CreateCustomerRequest(null, null, orgId);
    }

}

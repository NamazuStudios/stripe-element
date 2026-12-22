package dev.getelements.elements.stripe.service;

import dev.getelements.elements.stripe.model.CreateCheckoutSessionRequest;
import dev.getelements.elements.stripe.model.CreateCheckoutSessionResponse;
import dev.getelements.elements.stripe.model.CreateCustomerResponse;
import dev.getelements.elements.stripe.model.CreateSubscriptionRequest;
import dev.getelements.elements.stripe.model.ChargeSummary;
import dev.getelements.elements.stripe.model.CustomerListResponse;
import dev.getelements.elements.stripe.model.CustomerSummary;
import dev.getelements.elements.stripe.model.CustomerUsageRollup;
import dev.getelements.elements.stripe.model.CustomerUsageTotal;
import dev.getelements.elements.stripe.model.InvoiceSummary;
import dev.getelements.elements.stripe.model.PaymentIntentSummary;
import dev.getelements.elements.stripe.model.UpcomingInvoiceSummary;
import dev.getelements.elements.stripe.model.CreatePaymentIntentRequest;
import dev.getelements.elements.stripe.model.CreatePaymentIntentResponse;
import dev.getelements.elements.stripe.model.CreateSetupIntentResponse;
import dev.getelements.elements.stripe.model.MeterSummary;
import dev.getelements.elements.stripe.model.MeterUsageSummary;
import dev.getelements.elements.stripe.model.MeterUsageSummary;
import dev.getelements.elements.stripe.model.PaymentMethodSummary;
import dev.getelements.elements.stripe.model.PriceSummary;
import dev.getelements.elements.stripe.model.ProductSummary;
import dev.getelements.elements.stripe.model.StripeMode;
import dev.getelements.elements.stripe.model.SubscriptionListResponse;
import dev.getelements.elements.stripe.model.SubscriptionStatusResponse;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Every method that talks to Stripe has a mode-aware overload taking a trailing
 * {@link StripeMode}, so a caller can pin a request to sandbox (test-mode) or production
 * (live-mode) regardless of which account this Element's deployment defaults to. The original
 * no-mode overloads are preserved for backwards compatibility as {@code default} methods that
 * delegate to the mode-aware overload via {@link #defaultMode()} — implementations only need to
 * provide the mode-aware methods and {@link #defaultMode()}.
 */
public interface StripeService {

    /** Metadata key used to associate a Stripe customer/payment with a platform user. */
    String METADATA_USER_ID = "userId";

    /** Metadata key used to associate a Stripe customer/subscription with an org. */
    String METADATA_ORG_ID = "orgId";

    /**
     * Resolves which mode a no-mode call should use: production if configured, sandbox otherwise.
     */
    StripeMode defaultMode();

    /**
     * Creates a Stripe Customer and returns its ID. The {@code orgId} is stored in the customer's
     * metadata under {@link #METADATA_ORG_ID} so subsequent webhook events can be reverse-looked-up
     * to the correct org.
     *
     * @param email  customer email address
     * @param name   customer display name
     * @param orgId  platform org ID to store in Stripe metadata
     */
    default CreateCustomerResponse createCustomer(String email, String name, String orgId) {
        return createCustomer(email, name, orgId, defaultMode());
    }

    /** Mode-aware variant of {@link #createCustomer(String, String, String)}. */
    CreateCustomerResponse createCustomer(String email, String name, String orgId, StripeMode mode);

    /**
     * Creates a Stripe SetupIntent for the given customer and returns the client secret.
     * The frontend passes this secret to Stripe.js ({@code stripe.confirmCardSetup}) to
     * collect and attach a payment method without an immediate charge. Use this before
     * {@link #createSubscription} or any deferred payment flow.
     *
     * @param customerId Stripe customer ID
     */
    default CreateSetupIntentResponse createSetupIntent(String customerId) {
        return createSetupIntent(customerId, defaultMode());
    }

    /** Mode-aware variant of {@link #createSetupIntent(String)}. */
    CreateSetupIntentResponse createSetupIntent(String customerId, StripeMode mode);

    /**
     * Lists the card payment methods currently attached to a customer. Useful for displaying
     * saved cards or checking whether a customer has a payment method on file before
     * creating a subscription.
     *
     * @param customerId Stripe customer ID
     */
    default List<PaymentMethodSummary> listPaymentMethods(String customerId) {
        return listPaymentMethods(customerId, defaultMode());
    }

    /** Mode-aware variant of {@link #listPaymentMethods(String)}. */
    List<PaymentMethodSummary> listPaymentMethods(String customerId, StripeMode mode);

    /**
     * Checks whether {@code customerId} has at least one payment method on file, without
     * materializing the full list. Prefer this over {@code !listPaymentMethods(customerId).isEmpty()}
     * for billing-readiness checks that only need a boolean.
     *
     * @param customerId Stripe customer ID
     */
    default boolean hasPaymentMethod(String customerId) {
        return hasPaymentMethod(customerId, defaultMode());
    }

    /** Mode-aware variant of {@link #hasPaymentMethod(String)}. */
    boolean hasPaymentMethod(String customerId, StripeMode mode);

    /**
     * Creates a Stripe PaymentIntent for a <strong>one-off purchase</strong> and returns the
     * client secret. The frontend passes this secret to Stripe.js ({@code stripe.confirmCardPayment})
     * to complete the charge. For recurring charges use {@link #createSubscription} instead.
     *
     * @param request charge parameters including amount (in smallest currency unit), currency,
     *                and the Stripe customer ID
     */
    default CreatePaymentIntentResponse createPaymentIntent(CreatePaymentIntentRequest request) {
        return createPaymentIntent(request, defaultMode());
    }

    /** Mode-aware variant of {@link #createPaymentIntent(CreatePaymentIntentRequest)}. */
    CreatePaymentIntentResponse createPaymentIntent(CreatePaymentIntentRequest request, StripeMode mode);

    /**
     * Creates a <strong>recurring subscription</strong> for the given customer at the given price.
     * The customer must already have a default payment method on file (attached via
     * {@link #createSetupIntent}). Stripe will charge the customer immediately and then on each
     * renewal interval defined by the price.
     *
     * @param customerId Stripe customer ID
     * @param request    subscription parameters including price, optional metadata, and idempotency key
     */
    default SubscriptionStatusResponse createSubscription(String customerId, CreateSubscriptionRequest request) {
        return createSubscription(customerId, request, defaultMode());
    }

    /** Mode-aware variant of {@link #createSubscription(String, CreateSubscriptionRequest)}. */
    SubscriptionStatusResponse createSubscription(String customerId, CreateSubscriptionRequest request, StripeMode mode);

    /**
     * Replaces the subscription's items so they bill exactly {@code priceIds}: items already on a
     * listed price are kept, missing prices are added as new items, and items on unlisted prices
     * are deleted. Use for reconciling a live subscription against a desired price catalog — e.g.
     * adding a newly metered product to an existing plan subscription — without cancel-and-recreate
     * (which would lose period continuity). Idempotent when the items already match the list.
     *
     * <p>Hard invariant for callers: a metered price must exist on <strong>at most one live
     * subscription per customer</strong> — a duplicate subscription carrying the same metered price
     * double-bills every meter event posted against that meter.</p>
     *
     * @param subscriptionId Stripe subscription ID ({@code sub_...})
     * @param priceIds       the desired price set ({@code price_...}); must be non-empty
     * @param idempotencyKey optional caller-supplied idempotency key for the update call
     */
    default SubscriptionStatusResponse updateSubscriptionItems(String subscriptionId, List<String> priceIds, String idempotencyKey) {
        return updateSubscriptionItems(subscriptionId, priceIds, idempotencyKey, defaultMode());
    }

    /** Mode-aware variant of {@link #updateSubscriptionItems(String, List, String)}. */
    SubscriptionStatusResponse updateSubscriptionItems(String subscriptionId, List<String> priceIds, String idempotencyKey, StripeMode mode);

    /**
     * Retrieves the current status of a single Stripe subscription.
     *
     * @param subscriptionId Stripe subscription ID ({@code sub_...})
     */
    default SubscriptionStatusResponse getSubscriptionStatus(String subscriptionId) {
        return getSubscriptionStatus(subscriptionId, defaultMode());
    }

    /** Mode-aware variant of {@link #getSubscriptionStatus(String)}. */
    SubscriptionStatusResponse getSubscriptionStatus(String subscriptionId, StripeMode mode);

    /**
     * Lists subscriptions for the given Stripe customer ID, newest first.
     *
     * @param customerId    Stripe customer ID
     * @param status        Stripe status filter (e.g. {@code "active"}, {@code "canceled"},
     *                      {@code "all"}); {@code null} uses Stripe's default (non-canceled only)
     * @param limit         maximum results to return (1–100)
     * @param startingAfter subscription ID cursor for the next page; {@code null} for the first page
     */
    default SubscriptionListResponse listSubscriptionsByCustomer(String customerId, String status, int limit, String startingAfter) {
        return listSubscriptionsByCustomer(customerId, status, limit, startingAfter, defaultMode());
    }

    /** Mode-aware variant of {@link #listSubscriptionsByCustomer(String, String, int, String)}. */
    SubscriptionListResponse listSubscriptionsByCustomer(String customerId, String status, int limit, String startingAfter, StripeMode mode);

    /**
     * Lists products from the Stripe catalogue.
     *
     * @param activeOnly if {@code true}, only active (non-archived) products are returned
     * @param limit      maximum number of products to return (1–100)
     */
    default List<ProductSummary> listProducts(boolean activeOnly, int limit) {
        return listProducts(activeOnly, limit, defaultMode());
    }

    /** Mode-aware variant of {@link #listProducts(boolean, int)}. */
    List<ProductSummary> listProducts(boolean activeOnly, int limit, StripeMode mode);

    /**
     * Retrieves a single Stripe product by its ID, including its default price. Returns
     * {@link Optional#empty()} if no product with that ID exists (rather than throwing), so callers
     * that already treat a missing product as a normal (if unwanted) precondition failure don't need
     * to catch an exception. Prefer this over paging through {@link #listProducts} and filtering by
     * ID — it also avoids missing a product that falls outside the requested page.
     *
     * @param productId Stripe product ID ({@code prod_...})
     */
    default Optional<ProductSummary> getProduct(String productId) {
        return getProduct(productId, defaultMode());
    }

    /** Mode-aware variant of {@link #getProduct(String)}. */
    Optional<ProductSummary> getProduct(String productId, StripeMode mode);

    /**
     * Lists prices from the Stripe product catalogue. Results are cached in memory for
     * {@code dev.getelements.elements.stripe.price.cache.ttl.ms} milliseconds (default 5 minutes)
     * to avoid redundant Stripe API calls on every page load.
     *
     * @param productId  optional Stripe product ID to filter by ({@code prod_...});
     *                   {@code null} returns prices across all products
     * @param activeOnly if {@code true}, only active (non-archived) prices are returned
     * @param limit      maximum number of prices to return (1–100)
     */
    default List<PriceSummary> listPrices(String productId, boolean activeOnly, int limit) {
        return listPrices(productId, activeOnly, limit, defaultMode());
    }

    /** Mode-aware variant of {@link #listPrices(String, boolean, int)}. */
    List<PriceSummary> listPrices(String productId, boolean activeOnly, int limit, StripeMode mode);

    /**
     * Retrieves a single Stripe price by its ID. Use this to look up current pricing without
     * knowing the product ID — useful for displaying the cost of an existing subscription or SKU.
     *
     * @param priceId Stripe price ID ({@code price_...})
     */
    default PriceSummary retrievePrice(String priceId) {
        return retrievePrice(priceId, defaultMode());
    }

    /** Mode-aware variant of {@link #retrievePrice(String)}. */
    PriceSummary retrievePrice(String priceId, StripeMode mode);

    /**
     * Lists Billing Meters from the Stripe account. A meter's {@link MeterSummary#eventName()} is
     * the value catalogue configuration (e.g. a metered SKU's meter event name) should store to
     * associate a billable unit with usage recorded via {@link #recordMeterEvent}.
     *
     * @param activeOnly if {@code true}, only active meters are returned
     * @param limit      maximum number of meters to return (1–100)
     */
    default List<MeterSummary> listMeters(boolean activeOnly, int limit) {
        return listMeters(activeOnly, limit, defaultMode());
    }

    /** Mode-aware variant of {@link #listMeters(boolean, int)}. */
    List<MeterSummary> listMeters(boolean activeOnly, int limit, StripeMode mode);

    /**
     * Lists aggregated meter usage for the given meter event name and customer. This is the
     * read-side counterpart to {@link #recordMeterEvent}: Stripe's v1 REST API deliberately
     * exposes no listing of raw meter events (the meter-event object is write-only), so verifying
     * that recorded usage actually landed is done against these aggregates — sum
     * {@link MeterUsageSummary#aggregatedValue()} over the window(s) of interest and compare
     * against the quantity the caller's own ledger recorded for the same customer, meter, and
     * time range.
     *
     * <p>Both {@code customerId} and a meter for {@code eventName} are required by Stripe:
     * a missing/blank customer ID is rejected up front, and an unknown or inactive event name
     * raises {@link NoSuchMeterException} without a network call. Unresolvable time ranges are
     * defaulted to the trailing 24 hours; boundaries are aligned per {@code window} (Stripe
     * requires minute alignment generally and hour alignment for {@code "hour"}).
     *
     * @param eventName  the meter event name (as passed to {@link #recordMeterEvent}); required
     * @param customerId Stripe customer ID ({@code cus_...}); required by Stripe's summaries API
     * @param startTime  window start (inclusive), or {@code null} for {@code endTime} minus 24 hours
     * @param endTime    window end (exclusive), or {@code null} for now
     * @param window     {@code "hour"} to bucket the results, or {@code null} for a single
     *                   aggregate over the whole range (Stripe's API also supports {@code "day"};
     *                   the bundled stripe-java version's generated params don't yet)
     */
    default List<MeterUsageSummary> listMeterUsage(
            String eventName,
            String customerId,
            Instant startTime,
            Instant endTime,
            String window) {
        return listMeterUsage(eventName, customerId, startTime, endTime, window, defaultMode());
    }

    /** Mode-aware variant of {@link #listMeterUsage(String, String, Instant, Instant, String)}. */
    List<MeterUsageSummary> listMeterUsage(
            String eventName,
            String customerId,
            Instant startTime,
            Instant endTime,
            String window,
            StripeMode mode);

    /**
     * Resolves the active recurring Price billing usage for the given meter event name — i.e. the
     * same join {@link #listMeters} performs per-meter, but targeted at a single, known event name
     * rather than fetching the whole catalogue. Intended for callers that already know which meter
     * event name they care about (e.g. resolving a display price for one metered unit) and don't
     * need the rest of the meter catalogue. Returns {@link Optional#empty()} if no meter with that
     * event name exists, or it has no recurring Price configured yet.
     *
     * <p>Equivalent to {@link #resolvePriceForMeterEventName(String, String)} with a {@code null}
     * subscription ID.
     *
     * @param eventName the meter event name (as passed to {@link #recordMeterEvent})
     */
    default Optional<PriceSummary> resolvePriceForMeterEventName(String eventName) {
        return resolvePriceForMeterEventName(eventName, null, defaultMode());
    }

    /** Mode-aware variant of {@link #resolvePriceForMeterEventName(String)}. */
    default Optional<PriceSummary> resolvePriceForMeterEventName(String eventName, StripeMode mode) {
        return resolvePriceForMeterEventName(eventName, null, mode);
    }

    /**
     * Resolves the recurring Price billing usage for the given meter event name, scoped to a
     * specific subscription. If more than one active Price references the same meter (e.g. a
     * customer on a legacy tier vs. the current one), the catalogue-wide {@link #listMeters}/
     * {@link #resolvePriceForMeterEventName(String)} join can only return an arbitrary match.
     * Passing {@code subscriptionId} disambiguates by looking at the Price actually attached to
     * that subscription's line items instead.
     *
     * <p>If {@code subscriptionId} is {@code null} or blank, this behaves exactly like
     * {@link #resolvePriceForMeterEventName(String)}. Otherwise it bypasses the shared price
     * cache — the subscription lookup is per-call — and returns {@link Optional#empty()} if the
     * meter doesn't exist or the subscription has no item priced against it.
     *
     * @param eventName      the meter event name (as passed to {@link #recordMeterEvent})
     * @param subscriptionId Stripe subscription ID ({@code sub_...}) to scope the lookup to, or
     *                        {@code null} to fall back to the catalogue-wide lookup
     */
    default Optional<PriceSummary> resolvePriceForMeterEventName(String eventName, String subscriptionId) {
        return resolvePriceForMeterEventName(eventName, subscriptionId, defaultMode());
    }

    /** Mode-aware variant of {@link #resolvePriceForMeterEventName(String, String)}. */
    Optional<PriceSummary> resolvePriceForMeterEventName(String eventName, String subscriptionId, StripeMode mode);

    /**
     * Searches for a Stripe customer by a metadata key-value pair using the Stripe Customer Search API.
     * Returns the customer's Stripe ID if exactly one match is found, or an empty {@link Optional} if
     * no customer has that metadata. Use {@code metadataKey = }{@link #METADATA_ORG_ID} to prevent
     * creating duplicate customers when an org is deleted and recreated.
     *
     * <p><strong>Note:</strong> key and value must not contain single-quote characters.
     *
     * @param metadataKey   the metadata field name (e.g. {@code "orgId"})
     * @param metadataValue the value to search for
     * @return the Stripe customer ID, or empty if none found
     */
    default Optional<String> findCustomerByMetadata(String metadataKey, String metadataValue) {
        return findCustomerByMetadata(metadataKey, metadataValue, defaultMode());
    }

    /** Mode-aware variant of {@link #findCustomerByMetadata(String, String)}. */
    Optional<String> findCustomerByMetadata(String metadataKey, String metadataValue, StripeMode mode);

    /**
     * Lists this account's own Stripe customers — the discovery side of the billing-posture
     * view: which customers exist in a given mode, rather than what the consumer's bookkeeping
     * believes. Customers found here in a mode are, by definition, billing-enabled in it.
     *
     * @param limit         maximum results to return (1–100)
     * @param startingAfter customer ID cursor for the next page; {@code null} for the first page
     */
    default CustomerListResponse listCustomers(int limit, String startingAfter) {
        return listCustomers(limit, startingAfter, defaultMode());
    }

    /** Mode-aware variant of {@link #listCustomers(int, String)}. */
    CustomerListResponse listCustomers(int limit, String startingAfter, StripeMode mode);

    /**
     * Computes metered usage totals for <strong>every</strong> customer on the account over a
     * trailing window — the account-wide answer Stripe's API does not provide natively (event
     * summaries require a per-customer query). Backs admin list views so clients need a single
     * request instead of fanning out per customer.
     *
     * <p>The fan-out runs server-side with bounded concurrency, and results are cached briefly
     * per (mode, window) so repeated list loads don't re-query Stripe. A customer whose
     * aggregates could not be fetched reports {@code total = null} (unknown) rather than zero.
     *
     * @param windowDays trailing window in days (1–365)
     */
    default CustomerUsageRollup getCustomerUsageTotals(int windowDays) {
        return getCustomerUsageTotals(windowDays, false, defaultMode());
    }

    /** Variant of {@link #getCustomerUsageTotals(int)} with cache control. */
    default CustomerUsageRollup getCustomerUsageTotals(int windowDays, boolean bypassCache) {
        return getCustomerUsageTotals(windowDays, bypassCache, defaultMode());
    }

    /** Mode-aware variant of {@link #getCustomerUsageTotals(int)}. */
    default CustomerUsageRollup getCustomerUsageTotals(int windowDays, StripeMode mode) {
        return getCustomerUsageTotals(windowDays, false, mode);
    }

    /**
     * Mode-aware variant with cache control: {@code bypassCache = true} recomputes (and
     * re-caches) even if a cached rollup is still fresh.
     */
    CustomerUsageRollup getCustomerUsageTotals(int windowDays, boolean bypassCache, StripeMode mode);

    /**
     * Creates a Stripe-hosted Checkout Session and returns the redirect URL. The customer is sent
     * to this URL where Stripe handles payment method collection and confirmation. After the customer
     * completes or cancels, Stripe redirects to {@code successUrl} or {@code cancelUrl}.
     *
     * <p>If {@link CreateCheckoutSessionRequest#mode()} is {@code null} or absent, defaults to
     * {@code subscription} mode. Use {@code payment} for one-off charges.
     *
     * @param request checkout parameters including customer, price, redirect URLs, and mode
     */
    default CreateCheckoutSessionResponse createCheckoutSession(CreateCheckoutSessionRequest request) {
        return createCheckoutSession(request, defaultMode());
    }

    /** Mode-aware variant of {@link #createCheckoutSession(CreateCheckoutSessionRequest)}. */
    CreateCheckoutSessionResponse createCheckoutSession(CreateCheckoutSessionRequest request, StripeMode mode);

    /**
     * Creates a Stripe Customer Portal session and returns the single-use URL. The customer
     * can use the portal to manage their subscriptions and payment methods without any
     * server-side subscription logic in the game. The URL expires after a short period.
     *
     * @param customerId the Stripe customer ID
     * @param returnUrl  optional URL to redirect the customer back to after leaving the portal;
     *                   {@code null} uses the portal's configured default
     * @return single-use portal session URL
     */
    default String createBillingPortalSession(String customerId, String returnUrl) {
        return createBillingPortalSession(customerId, returnUrl, defaultMode());
    }

    /** Mode-aware variant of {@link #createBillingPortalSession(String, String)}. */
    String createBillingPortalSession(String customerId, String returnUrl, StripeMode mode);

    /**
     * Records a billing meter event for usage-based billing. The {@code idempotencyKey} is
     * passed to Stripe both as the event {@code identifier} (Stripe's native meter-event
     * deduplication) and as the HTTP idempotency key, so retries never produce a double-charge.
     *
     * @param customerId     Stripe customer ID
     * @param eventName      meter name as configured in the Stripe Dashboard
     * @param value          usage quantity to report, e.g. {@code 0.25} (must be &gt; 0)
     * @param idempotencyKey unique key for this event; re-submitting the same key is a no-op
     * @throws NoSuchMeterException if Stripe has no active meter configured for {@code eventName}
     *
     * The attempt is recorded to the posting-record store automatically: POSTED on success,
     * FAILED on error (with the Stripe mode and this key as the ledger identifier). Callers
     * only need to record decisions that never reach this method (skips) via
     * {@link dev.getelements.elements.stripe.service.MeterPostingService}.
     */
    default void recordMeterEvent(String customerId, String eventName, BigDecimal value, String idempotencyKey) {
        recordMeterEvent(customerId, eventName, value, idempotencyKey, defaultMode());
    }

    /** Mode-aware variant of {@link #recordMeterEvent(String, String, BigDecimal, String)}. */
    void recordMeterEvent(String customerId, String eventName, BigDecimal value, String idempotencyKey, StripeMode mode);

    /**
     * Updates a Stripe customer's contact details. Fields that are {@code null} are left unchanged.
     *
     * @param customerId Stripe customer ID
     * @param email      new email address, or {@code null} to leave unchanged
     * @param name       new display name, or {@code null} to leave unchanged
     */
    default void updateCustomer(String customerId, String email, String name) {
        updateCustomer(customerId, email, name, defaultMode());
    }

    /** Mode-aware variant of {@link #updateCustomer(String, String, String)}. */
    void updateCustomer(String customerId, String email, String name, StripeMode mode);

    /**
     * Sets the customer's default payment method
     * ({@code invoice_settings.default_payment_method}). Required before
     * {@link #createSubscription} can bill the customer: attaching a payment method via a
     * confirmed SetupIntent alone does <strong>not</strong> set it (the billing portal sets it
     * automatically; this call covers the SetupIntent card-entry flow).
     *
     * @param customerId     Stripe customer ID
     * @param paymentMethodId the payment method ID ({@code pm_...}) to make the default
     */
    default void setDefaultPaymentMethod(String customerId, String paymentMethodId) {
        setDefaultPaymentMethod(customerId, paymentMethodId, defaultMode());
    }

    /** Mode-aware variant of {@link #setDefaultPaymentMethod(String, String)}. */
    void setDefaultPaymentMethod(String customerId, String paymentMethodId, StripeMode mode);

    /**
     * Immediately cancels a Stripe subscription and returns its final status.
     * The customer loses access at the moment of cancellation. For end-of-period cancellation,
     * use the Customer Portal instead.
     *
     * @param subscriptionId Stripe subscription ID ({@code sub_...})
     */
    default SubscriptionStatusResponse cancelSubscription(String subscriptionId) {
        return cancelSubscription(subscriptionId, defaultMode());
    }

    /** Mode-aware variant of {@link #cancelSubscription(String)}. */
    SubscriptionStatusResponse cancelSubscription(String subscriptionId, StripeMode mode);

    /**
     * Lists invoices for the given Stripe customer, newest first.
     *
     * @param customerId    Stripe customer ID
     * @param limit         maximum results to return (1–100)
     * @param startingAfter invoice ID cursor for the next page; {@code null} for the first page
     */
    default List<InvoiceSummary> listInvoices(String customerId, int limit, String startingAfter) {
        return listInvoices(customerId, limit, startingAfter, defaultMode());
    }

    /** Mode-aware variant of {@link #listInvoices(String, int, String)}. */
    List<InvoiceSummary> listInvoices(String customerId, int limit, String startingAfter, StripeMode mode);

    /**
     * Lists charges against the given Stripe customer, newest first — the ground truth of
     * money movement for one-time purchases. Includes succeeded and failed charges, with
     * refund state and the Stripe-hosted receipt URL.
     *
     * @param customerId    Stripe customer ID
     * @param limit         maximum results to return (1–100)
     * @param startingAfter charge ID cursor for the next page; {@code null} for the first page
     */
    default List<ChargeSummary> listCharges(String customerId, int limit, String startingAfter) {
        return listCharges(customerId, limit, startingAfter, defaultMode());
    }

    /** Mode-aware variant of {@link #listCharges(String, int, String)}. */
    List<ChargeSummary> listCharges(String customerId, int limit, String startingAfter, StripeMode mode);

    /**
     * Previews the customer's <strong>next invoice</strong> — the point where metered usage
     * becomes money: pending meter events for the current period appear as usage line items.
     * Returns {@link Optional#empty()} when the customer has nothing pending (no subscription
     * and no usage against a metered price); that is a normal state, not an error.
     *
     * @param customerId Stripe customer ID
     */
    default java.util.Optional<UpcomingInvoiceSummary> getUpcomingInvoice(String customerId) {
        return getUpcomingInvoice(customerId, defaultMode());
    }

    /** Mode-aware variant of {@link #getUpcomingInvoice(String)}. */
    java.util.Optional<UpcomingInvoiceSummary> getUpcomingInvoice(String customerId, StripeMode mode);

    /**
     * Lists PaymentIntents for the given Stripe customer, newest first. Unlike
     * {@link #listCharges}, this includes attempts that never produced a charge (failed,
     * requires-payment-method, canceled) — the right view for debugging failed purchases.
     *
     * @param customerId    Stripe customer ID
     * @param limit         maximum results to return (1–100)
     * @param startingAfter intent ID cursor for the next page; {@code null} for the first page
     */
    default List<PaymentIntentSummary> listPaymentIntents(String customerId, int limit, String startingAfter) {
        return listPaymentIntents(customerId, limit, startingAfter, defaultMode());
    }

    /** Mode-aware variant of {@link #listPaymentIntents(String, int, String)}. */
    List<PaymentIntentSummary> listPaymentIntents(String customerId, int limit, String startingAfter, StripeMode mode);

    /**
     * Records a receipt for a confirmed payment in the platform receipt store. Called internally
     * from the webhook handler after Stripe fires {@code payment_intent.succeeded} or
     * {@code invoice.payment_succeeded}. Silently skips if {@code userId} is {@code null} or blank.
     *
     * <p>Has no mode-aware overload: this only writes to the platform's own receipt store and
     * never calls Stripe, so it has no notion of sandbox vs. production.
     *
     * @param transactionId Stripe payment intent or invoice ID
     * @param amount        amount in the smallest currency unit (e.g. cents)
     * @param currency      ISO 4217 currency code
     * @param userId        platform user ID to attach the receipt to
     */
    void recordPaymentReceipt(String transactionId, long amount, String currency, String userId);

    /**
     * Resolves the PaymentIntent id a paid invoice was settled with, by retrieving the invoice with
     * its payments expanded. Stripe API 2025-03-31.basil removed the invoice-level
     * {@code payment_intent} field — the mapping now lives in the invoice's {@code payments}
     * collection, which is not guaranteed to be present in webhook payloads.
     *
     * @param invoiceId Stripe invoice ID ({@code in_...})
     * @return the most recent payment-intent-type payment's id, or {@code null} when the invoice
     *         has no payment-intent payment (e.g. paid out of band)
     */
    default String resolveInvoicePaymentIntent(String invoiceId) {
        return resolveInvoicePaymentIntent(invoiceId, defaultMode());
    }

    /** Mode-aware variant of {@link #resolveInvoicePaymentIntent(String)}. */
    String resolveInvoicePaymentIntent(String invoiceId, StripeMode mode);

}

package dev.getelements.elements.stripe.rest;

import com.stripe.exception.EventDataObjectDeserializationException;
import com.stripe.exception.SignatureVerificationException;
import com.stripe.model.Event;
import com.stripe.model.Invoice;
import com.stripe.model.PaymentIntent;
import com.stripe.model.PaymentMethod;
import com.stripe.model.SetupIntent;
import com.stripe.model.Subscription;
import com.stripe.model.checkout.Session;
import com.stripe.net.Webhook;
import dev.getelements.elements.sdk.Element;
import dev.getelements.elements.sdk.ElementRegistry;
import dev.getelements.elements.sdk.ElementRegistrySupplier;
import dev.getelements.elements.sdk.ElementSupplier;
import dev.getelements.elements.sdk.annotation.ElementEventProducer;
import dev.getelements.elements.stripe.StripeApplication;
import dev.getelements.elements.stripe.StripeEvents;
import dev.getelements.elements.stripe.event.StripeInvoicePaymentFailedEvent;
import dev.getelements.elements.stripe.event.StripeInvoicePaymentSucceededEvent;
import dev.getelements.elements.stripe.event.StripePaymentFailedEvent;
import dev.getelements.elements.stripe.event.StripePaymentSucceededEvent;
import dev.getelements.elements.stripe.event.StripeCheckoutSessionCompletedEvent;
import dev.getelements.elements.stripe.event.StripeRawEvent;
import dev.getelements.elements.stripe.event.StripePaymentCanceledEvent;
import dev.getelements.elements.stripe.event.StripePaymentMethodAttachedEvent;
import dev.getelements.elements.stripe.event.StripeSetupIntentSucceededEvent;
import dev.getelements.elements.stripe.event.StripeSubscriptionCancelledEvent;
import dev.getelements.elements.stripe.event.StripeSubscriptionCreatedEvent;
import dev.getelements.elements.stripe.event.StripeSubscriptionTrialWillEndEvent;
import dev.getelements.elements.stripe.event.StripeSubscriptionUpdatedEvent;
import dev.getelements.elements.stripe.model.StripeConfig;
import dev.getelements.elements.stripe.model.StripeMode;
import dev.getelements.elements.stripe.model.SubscriptionItemSummary;

import java.util.List;
import dev.getelements.elements.stripe.service.StripeConfigService;
import dev.getelements.elements.stripe.service.StripeEventLogService;
import dev.getelements.elements.stripe.service.StripeInvoiceCompat;
import dev.getelements.elements.stripe.service.StripeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.time.Instant;

import static dev.getelements.elements.stripe.StripeApplication.OPENAPI_TAG;

@Tag(name = OPENAPI_TAG)
@Path("/stripe/webhook")
@ElementEventProducer(
        value = StripeEvents.PAYMENT_SUCCEEDED,
        description = "Published when a Stripe payment_intent.succeeded webhook is received.")
@ElementEventProducer(
        value = StripeEvents.PAYMENT_FAILED,
        description = "Published when a Stripe payment_intent.payment_failed webhook is received.")
@ElementEventProducer(
        value = StripeEvents.PAYMENT_CANCELED,
        description = "Published when a Stripe payment_intent.canceled webhook is received.")
@ElementEventProducer(
        value = StripeEvents.INVOICE_PAYMENT_SUCCEEDED,
        description = "Published when a Stripe invoice.payment_succeeded webhook is received.")
@ElementEventProducer(
        value = StripeEvents.INVOICE_PAYMENT_FAILED,
        description = "Published when a Stripe invoice.payment_failed webhook is received.")
@ElementEventProducer(
        value = StripeEvents.SUBSCRIPTION_CREATED,
        description = "Published when a Stripe customer.subscription.created webhook is received.")
@ElementEventProducer(
        value = StripeEvents.SUBSCRIPTION_UPDATED,
        description = "Published when a Stripe customer.subscription.updated webhook is received.")
@ElementEventProducer(
        value = StripeEvents.SUBSCRIPTION_CANCELLED,
        description = "Published when a Stripe customer.subscription.deleted webhook is received.")
@ElementEventProducer(
        value = StripeEvents.SUBSCRIPTION_TRIAL_WILL_END,
        description = "Published when a Stripe customer.subscription.trial_will_end webhook is received.")
@ElementEventProducer(
        value = StripeEvents.SETUP_INTENT_SUCCEEDED,
        description = "Published when a Stripe setup_intent.succeeded webhook is received.")
@ElementEventProducer(
        value = StripeEvents.PAYMENT_METHOD_ATTACHED,
        description = "Published when a Stripe payment_method.attached webhook is received.")
@ElementEventProducer(
        value = StripeEvents.CHECKOUT_SESSION_COMPLETED,
        description = "Published when a Stripe checkout.session.completed webhook is received.")
@ElementEventProducer(
        value = StripeEvents.RAW_WEBHOOK,
        description = "Published for every verified Stripe webhook, regardless of type.")
public class StripeWebhookEndpoint {

    private static final org.slf4j.Logger logger =
            org.slf4j.LoggerFactory.getLogger(StripeWebhookEndpoint.class);

    private final ElementRegistry elementRegistry;
    private final StripeConfigService configService;
    private final StripeService stripeService;
    private final StripeEventLogService eventLogService;

    /** Used by the JAX-RS container at runtime. */
    public StripeWebhookEndpoint() {
        final var el = ElementSupplier.getElementLocal(StripeWebhookEndpoint.class).get();
        this.elementRegistry = ElementRegistrySupplier.getElementLocal(StripeWebhookEndpoint.class).get();
        final var locator = el.getServiceLocator();
        this.configService = locator.getInstance(StripeConfigService.class);
        this.stripeService = locator.getInstance(StripeService.class);
        this.eventLogService = locator.getInstance(StripeEventLogService.class);
    }

    /**
     * Package-private — used by unit tests to supply dependencies without the service locator.
     */
    public StripeWebhookEndpoint(ElementRegistry elementRegistry, String webhookSecret, StripeService stripeService, StripeEventLogService eventLogService) {
        this.elementRegistry = elementRegistry;
        this.configService = new StripeConfigService() {
            @Override public StripeConfig getConfig() { return new StripeConfig("", webhookSecret); }
            @Override public StripeConfig getConfig(StripeMode mode) { return getConfig(); }
            @Override public StripeConfig getRawConfig(StripeMode mode) { return getConfig(); }
            @Override public StripeMode resolveDefaultMode() { return StripeMode.PRODUCTION; }
            @Override public void saveConfig(StripeConfig c) {}
            @Override public void saveConfig(StripeConfig c, StripeMode mode) {}
        };
        this.stripeService = stripeService;
        this.eventLogService = eventLogService;
    }

    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(
            summary = "Stripe webhook receiver",
            description = "Receives and verifies Stripe webhook events, then publishes typed internal events. " +
                    "Uses production's webhook secret if configured, sandbox's otherwise. Prefer the mode-scoped " +
                    "/stripe/webhook/{mode} endpoints when running both accounts side by side."
    )
    public Response receiveWebhook(
            String payload,
            @HeaderParam("Stripe-Signature") String sigHeader) {
        // The unscoped route serves whichever account the default mode resolves to — the
        // mode-scoped /{mode} routes are the recommended wiring for dual-account setups.
        return processWebhook(payload, sigHeader, configService.getConfig().webhookSecret(), configService.resolveDefaultMode());
    }

    @POST
    @Path("/{mode}")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(
            summary = "Stripe webhook receiver (mode-scoped)",
            description = "Receives and verifies Stripe webhook events for a specific mode. Configure this as a " +
                    "distinct webhook endpoint (with its own signing secret) per Stripe account in each " +
                    "dashboard, e.g. .../stripe/webhook/production and .../stripe/webhook/sandbox."
    )
    public Response receiveWebhook(
            String payload,
            @HeaderParam("Stripe-Signature") String sigHeader,
            @PathParam("mode") String modePathParam) {

        final StripeMode mode;

        try {
            mode = StripeMode.valueOf(modePathParam.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity("{\"error\":\"Invalid mode: " + modePathParam + "\"}")
                    .build();
        }

        return processWebhook(payload, sigHeader, configService.getConfig(mode).webhookSecret(), mode);
    }

    private Response processWebhook(String payload, String sigHeader, String secret, final StripeMode mode) {

        if (secret == null || secret.isBlank()) {
            return Response.status(503)
                    .entity("{\"error\":\"Webhook secret not configured\"}")
                    .build();
        }

        final Event event;

        try {
            event = Webhook.constructEvent(payload, sigHeader, secret);
        } catch (SignatureVerificationException e) {
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity("{\"error\":\"Invalid signature\"}")
                    .build();
        }

        // Always publish the raw event and log it, regardless of type.
        elementRegistry.publish(new StripeRawEvent(event.getType(), event.getId(), payload));
        eventLogService.logEvent(event.getId(), event.getType());

        try {
            dispatchTypedEvent(event, mode);
        } catch (EventDataObjectDeserializationException e) {
            // API version mismatch between this SDK and the incoming event — raw event was
            // already published above so consumers relying on RAW_WEBHOOK still fire.
            return Response.ok("{\"received\":true,\"typed\":false}").build();
        }

        return Response.ok("{\"received\":true}").build();
    }

    private void dispatchTypedEvent(Event event, final StripeMode mode) throws EventDataObjectDeserializationException {

        switch (event.getType()) {

            case StripeEvents.PAYMENT_SUCCEEDED -> {

                final var pi = (PaymentIntent) event.getDataObjectDeserializer().deserializeUnsafe();

                elementRegistry.publish(new StripePaymentSucceededEvent(
                        pi.getId(),
                        pi.getAmount(),
                        pi.getCurrency(),
                        pi.getCustomer()
                ));

                final var piMeta = pi.getMetadata();
                stripeService.recordPaymentReceipt(pi.getId(), pi.getAmount(), pi.getCurrency(),
                        piMeta != null ? piMeta.get(StripeService.METADATA_USER_ID) : null);
            }

            case StripeEvents.PAYMENT_FAILED -> {

                final var pi = (PaymentIntent) event.getDataObjectDeserializer().deserializeUnsafe();

                final var failureMessage = pi.getLastPaymentError() != null
                        ? pi.getLastPaymentError().getMessage()
                        : "Unknown failure";

                elementRegistry.publish(new StripePaymentFailedEvent(pi.getId(), failureMessage, pi.getCustomer()));
            }

            case StripeEvents.PAYMENT_CANCELED -> {

                final var pi = (PaymentIntent) event.getDataObjectDeserializer().deserializeUnsafe();

                elementRegistry.publish(new StripePaymentCanceledEvent(pi.getId(), pi.getCustomer()));
            }

            case StripeEvents.INVOICE_PAYMENT_SUCCEEDED -> {

                final var invoice = (Invoice) event.getDataObjectDeserializer().deserializeUnsafe();

                // basil+ invoices carry the payment link in the payments collection, which is not
                // guaranteed to be present in webhook payloads; fall back to a retrieve-with-expand.
                final var paymentIntentId = StripeInvoiceCompat.paymentIntentId(invoice) != null
                        ? StripeInvoiceCompat.paymentIntentId(invoice)
                        : resolveInvoicePaymentIntentQuietly(invoice.getId(), mode);

                elementRegistry.publish(new StripeInvoicePaymentSucceededEvent(
                        invoice.getId(),
                        paymentIntentId,
                        invoice.getAmountPaid(),
                        invoice.getCurrency()
                ));

                final var invMeta = invoice.getMetadata();
                stripeService.recordPaymentReceipt(paymentIntentId, invoice.getAmountPaid(),
                        invoice.getCurrency(), invMeta != null ? invMeta.get(StripeService.METADATA_USER_ID) : null);
            }

            case StripeEvents.INVOICE_PAYMENT_FAILED -> {

                final var invoice = (Invoice) event.getDataObjectDeserializer().deserializeUnsafe();

                final var failureMessage = invoice.getLastFinalizationError() != null
                        ? invoice.getLastFinalizationError().getMessage()
                        : "Payment failed";

                elementRegistry.publish(new StripeInvoicePaymentFailedEvent(
                        invoice.getId(),
                        StripeInvoiceCompat.subscriptionId(invoice),
                        invoice.getCustomer(),
                        failureMessage
                ));
            }

            case StripeEvents.SUBSCRIPTION_CREATED -> {

                final var sub = (Subscription) event.getDataObjectDeserializer().deserializeUnsafe();

                final var meta = sub.getMetadata();
                elementRegistry.publish(new StripeSubscriptionCreatedEvent(
                        sub.getId(),
                        sub.getCustomer(),
                        sub.getStatus(),
                        meta != null ? meta.get(StripeService.METADATA_ORG_ID) : null,
                        subscriptionItems(sub)
                ));
            }

            case StripeEvents.SUBSCRIPTION_UPDATED -> {

                final var sub = (Subscription) event.getDataObjectDeserializer().deserializeUnsafe();

                final var meta = sub.getMetadata();
                elementRegistry.publish(new StripeSubscriptionUpdatedEvent(
                        sub.getId(),
                        sub.getCustomer(),
                        sub.getStatus(),
                        meta != null ? meta.get(StripeService.METADATA_ORG_ID) : null,
                        subscriptionItems(sub)
                ));
            }

            case StripeEvents.SUBSCRIPTION_CANCELLED -> {

                final var sub = (Subscription) event.getDataObjectDeserializer().deserializeUnsafe();

                final var meta = sub.getMetadata();
                elementRegistry.publish(new StripeSubscriptionCancelledEvent(
                        sub.getId(),
                        sub.getCustomer(),
                        meta != null ? meta.get(StripeService.METADATA_ORG_ID) : null
                ));
            }

            case StripeEvents.SUBSCRIPTION_TRIAL_WILL_END -> {

                final var sub = (Subscription) event.getDataObjectDeserializer().deserializeUnsafe();

                final var meta = sub.getMetadata();
                final var trialEnd = sub.getTrialEnd() != null
                        ? Instant.ofEpochSecond(sub.getTrialEnd()).toString()
                        : null;

                elementRegistry.publish(new StripeSubscriptionTrialWillEndEvent(
                        sub.getId(),
                        sub.getCustomer(),
                        trialEnd,
                        meta != null ? meta.get(StripeService.METADATA_ORG_ID) : null
                ));
            }

            case StripeEvents.SETUP_INTENT_SUCCEEDED -> {

                final var si = (SetupIntent) event.getDataObjectDeserializer().deserializeUnsafe();

                // A confirmed SetupIntent attaches its payment method to the customer, but
                // attaching alone leaves invoice_settings.default_payment_method unset — which
                // createSubscription requires. The billing portal sets it automatically; this
                // covers the SetupIntent card-entry flow so both paths leave the customer
                // subscription-ready. Best-effort: a failure here is logged and never fails the
                // webhook dispatch (the readiness flip downstream is unaffected).
                if (si.getPaymentMethod() != null && si.getCustomer() != null) {
                    try {
                        stripeService.setDefaultPaymentMethod(si.getCustomer(), si.getPaymentMethod(), mode);
                    } catch (RuntimeException e) {
                        logger.error("Failed to set the default payment method for customer {} "
                                + "from setup_intent {} — subscriptions for this customer will fail "
                                + "until a default payment method is set",
                                si.getCustomer(), si.getId(), e);
                    }
                }

                elementRegistry.publish(new StripeSetupIntentSucceededEvent(si.getId(), si.getCustomer()));
            }

            case StripeEvents.PAYMENT_METHOD_ATTACHED -> {

                final var pm = (PaymentMethod) event.getDataObjectDeserializer().deserializeUnsafe();

                elementRegistry.publish(new StripePaymentMethodAttachedEvent(pm.getId(), pm.getCustomer()));
            }

            case StripeEvents.CHECKOUT_SESSION_COMPLETED -> {

                final var session = (Session) event.getDataObjectDeserializer().deserializeUnsafe();

                elementRegistry.publish(new StripeCheckoutSessionCompletedEvent(
                        session.getId(),
                        session.getCustomer(),
                        session.getPaymentIntent(),
                        session.getSubscription(),
                        session.getMode(),
                        session.getMetadata()
                ));
            }

            default -> { /* unhandled event type — raw event already published above */ }
        }
    }

    /**
     * Maps the subscription's item lines to {@link SubscriptionItemSummary} values so typed-event
     * consumers can see coverage changes (e.g. a newly metered product riding onto a plan
     * subscription) without a follow-up read.
     */
    private static List<SubscriptionItemSummary> subscriptionItems(Subscription sub) {
        return sub.getItems() != null && sub.getItems().getData() != null
                ? sub.getItems().getData().stream()
                        .map(item -> new SubscriptionItemSummary(
                                item.getId(),
                                item.getPrice() != null ? item.getPrice().getId() : null))
                        .toList()
                : List.of();
    }

    /**
     * Best-effort fallback for resolving an invoice's PaymentIntent when the webhook payload does
     * not carry the payments collection. Never fails the webhook: on any error the invoice is
     * treated as having no payment-intent payment (Stripe will retry the delivery anyway if
     * something is genuinely wrong).
     */
    private String resolveInvoicePaymentIntentQuietly(String invoiceId, final StripeMode mode) {
        try {
            return stripeService.resolveInvoicePaymentIntent(invoiceId, mode);
        } catch (RuntimeException e) {
            return null;
        }
    }

}

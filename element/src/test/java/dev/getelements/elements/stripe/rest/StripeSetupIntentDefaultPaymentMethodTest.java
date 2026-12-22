package dev.getelements.elements.stripe.rest;

import dev.getelements.elements.sdk.Event;
import dev.getelements.elements.sdk.ElementRegistry;
import dev.getelements.elements.stripe.event.StripeSetupIntentSucceededEvent;
import dev.getelements.elements.stripe.model.StripeMode;
import dev.getelements.elements.stripe.service.StripeEventLogService;
import dev.getelements.elements.stripe.service.StripeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Covers the #674 follow-up: a confirmed SetupIntent must leave the customer with a
 * <b>default payment method</b> — attaching alone leaves invoice_settings.default_payment_method
 * unset, which createSubscription requires (the billing portal sets it automatically; the
 * SetupIntent card-entry flow needs the webhook to do it).
 */
@ExtendWith(MockitoExtension.class)
class StripeSetupIntentDefaultPaymentMethodTest {

    private static final String TEST_SECRET = "whsec_unit_test_secret_only";

    @Mock
    private ElementRegistry elementRegistry;

    @Mock
    private StripeService stripeService;

    @Mock
    private StripeEventLogService eventLogService;

    private StripeWebhookEndpoint endpoint;

    @BeforeEach
    void setUp() {
        endpoint = new StripeWebhookEndpoint(elementRegistry, TEST_SECRET, stripeService, eventLogService);
    }

    private String sig(final String payload) throws Exception {
        final var ts = System.currentTimeMillis() / 1000L;
        final var mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(TEST_SECRET.getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256"));
        final var hash = mac.doFinal((ts + "." + payload).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        final var hex = new StringBuilder();
        for (var b : hash) hex.append(String.format("%02x", b));
        return "t=" + ts + ",v1=" + hex;
    }

    @Test
    void setupIntentSucceeded_setsTheCustomersDefaultPaymentMethod() throws Exception {

        final String payload = """
                {"id":"evt_si_1","object":"event","api_version":"2025-03-31.basil",
                 "created":1234567890,"livemode":false,
                 "type":"setup_intent.succeeded",
                 "data":{"object":{"id":"seti_001","object":"setup_intent",
                 "customer":"cus_001","payment_method":"pm_001","status":"succeeded"}}}""";

        final var response = endpoint.receiveWebhook(payload, sig(payload));

        assertEquals(200, response.getStatus());
        // The confirm carries the payment method id — the element sets it as the customer's
        // default so createSubscription can bill them (the billing-portal parity fix).
        // The route's resolved mode rides the dispatch — the test endpoint's config resolves
        // PRODUCTION, so the mode-aware call carries it.
        verify(stripeService, atLeastOnce())
                .setDefaultPaymentMethod("cus_001", "pm_001", StripeMode.PRODUCTION);

        // and the typed event still flows to consumers
        final var captor = org.mockito.ArgumentCaptor.forClass(Event.class);
        verify(elementRegistry, atLeastOnce()).publish(captor.capture());
        final var typed = captor.getAllValues().stream()
                .filter(StripeSetupIntentSucceededEvent.class::isInstance)
                .map(StripeSetupIntentSucceededEvent.class::cast)
                .findFirst().orElseThrow();
        assertEquals("cus_001", typed.customerId());
    }

    @Test
    void setupIntentSucceeded_withoutPaymentMethod_skipsTheDefaultSet() throws Exception {

        final String payload = """
                {"id":"evt_si_2","object":"event","api_version":"2025-03-31.basil",
                 "created":1234567890,"livemode":false,
                 "type":"setup_intent.succeeded",
                 "data":{"object":{"id":"seti_002","object":"setup_intent",
                 "customer":"cus_002","status":"succeeded"}}}""";

        final var response = endpoint.receiveWebhook(payload, sig(payload));

        assertEquals(200, response.getStatus());
        org.mockito.Mockito.verify(stripeService, org.mockito.Mockito.never())
                .setDefaultPaymentMethod(org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString());
    }

    /**
     * The dual-account regression: the mode-scoped route ({@code /stripe/webhook/{mode}}) must
     * carry ITS mode into the Stripe calls — the first cut of the default-PM fix dispatched with
     * the no-mode default, so a sandbox-route webhook updated the customer on the PRODUCTION
     * account (customer_not_found there, swallowed best-effort) and the sandbox customer's
     * default payment method stayed unset. Found live while verifying the fix on stage.
     */
    @Test
    void setupIntentSucceeded_onTheSandboxRoute_carriesSandboxMode() throws Exception {

        final String payload = """
                {"id":"evt_si_3","object":"event","api_version":"2025-03-31.basil",
                 "created":1234567890,"livemode":false,
                 "type":"setup_intent.succeeded",
                 "data":{"object":{"id":"seti_003","object":"setup_intent",
                 "customer":"cus_sb_001","payment_method":"pm_sb_001","status":"succeeded"}}}""";

        final var response = endpoint.receiveWebhook(payload, sig(payload), "sandbox");

        assertEquals(200, response.getStatus());
        // SANDBOX — not the config's default (PRODUCTION) — rides the dispatch on the
        // mode-scoped route.
        verify(stripeService, atLeastOnce())
                .setDefaultPaymentMethod("cus_sb_001", "pm_sb_001", StripeMode.SANDBOX);
        org.mockito.Mockito.verify(stripeService, org.mockito.Mockito.never())
                .setDefaultPaymentMethod("cus_sb_001", "pm_sb_001", StripeMode.PRODUCTION);
    }

}

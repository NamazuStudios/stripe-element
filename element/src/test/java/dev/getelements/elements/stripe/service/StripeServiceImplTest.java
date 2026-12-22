package dev.getelements.elements.stripe.service;

import com.stripe.exception.InvalidRequestException;
import com.stripe.exception.StripeException;
import com.stripe.model.Charge;
import com.stripe.model.ChargeCollection;
import com.stripe.model.Customer;
import com.stripe.model.CustomerCollection;
import com.stripe.model.CustomerSearchResult;
import com.stripe.model.Invoice;
import com.stripe.model.InvoiceCollection;
import com.stripe.model.PaymentIntent;
import com.stripe.model.PaymentIntentCollection;
import com.stripe.model.Price;
import com.stripe.model.PriceCollection;
import com.stripe.model.Subscription;
import com.stripe.model.SubscriptionCollection;
import com.stripe.model.billingportal.Session;
import com.stripe.param.PriceListParams;
import com.stripe.param.ProductListParams;
import com.stripe.param.SubscriptionCreateParams;
import com.stripe.param.SubscriptionListParams;
import com.stripe.param.SubscriptionUpdateParams;
import com.stripe.param.billingportal.SessionCreateParams;
import dev.getelements.elements.stripe.model.CreateCheckoutSessionRequest;
import dev.getelements.elements.stripe.model.CreateSubscriptionRequest;
import dev.getelements.elements.stripe.model.InvoiceSummary;
import dev.getelements.elements.stripe.model.PriceSummary;
import dev.getelements.elements.stripe.model.PostingOutcome;
import dev.getelements.elements.stripe.model.PostingRecord;
import dev.getelements.elements.stripe.model.StripeMode;
import dev.getelements.elements.stripe.service.MeterPostingService;
import dev.getelements.elements.sdk.dao.ReceiptDao;
import dev.getelements.elements.sdk.dao.Transaction;
import dev.getelements.elements.sdk.model.receipt.Receipt;
import dev.getelements.elements.sdk.model.user.User;
import dev.getelements.elements.sdk.service.user.UserService;
import dev.getelements.elements.stripe.model.CreatePaymentIntentRequest;
import dev.getelements.elements.stripe.model.SubscriptionStatusResponse;
import jakarta.inject.Provider;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.InternalServerErrorException;
import jakarta.ws.rs.NotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class StripeServiceImplTest {

    @Mock private StripeGateway gateway;
    @Mock private StripeConfigService configService;
    @Mock private StripePriceCache priceCache;
    @Mock private StripeMeterPriceCache meterPriceCache;
    @Mock private SubscriptionCollection subscriptionCollection;
    @Mock private PriceCollection priceCollection;
    @Mock private com.stripe.model.ProductCollection productCollection;
    @Mock private InvoiceCollection invoiceCollection;
    @Mock private UserService userService;
    @Mock private Provider<Transaction> transactionProvider;
    @Mock private Transaction transaction;
    @Mock private ReceiptDao receiptDao;
    @Mock private MeterPostingService postingService;

    private StripeServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new StripeServiceImpl(gateway, configService, priceCache, meterPriceCache, () -> userService, transactionProvider, postingService);
        lenient().when(configService.resolveDefaultMode()).thenReturn(StripeMode.PRODUCTION);
        final var user = mock(User.class);
        lenient().when(user.getId()).thenReturn("user_test_001");
        lenient().when(userService.getCurrentUser()).thenReturn(user);
        lenient().when(transactionProvider.get()).thenReturn(transaction);
        lenient().doAnswer(inv -> { inv.getArgument(0, java.util.function.Consumer.class).accept(transaction); return null; })
                .when(transaction).performAndCloseV(any());
        lenient().when(transaction.getDao(ReceiptDao.class)).thenReturn(receiptDao);
    }

    // --- createPaymentIntent ---

    @Test
    void createPaymentIntent_mapsResponseCorrectly() throws StripeException {
        final var pi = mock(PaymentIntent.class);
        when(pi.getId()).thenReturn("pi_test_001");
        when(pi.getClientSecret()).thenReturn("pi_test_001_secret");
        when(gateway.createPaymentIntent(any(), isNull(), any())).thenReturn(pi);

        final var response = service.createPaymentIntent(CreatePaymentIntentRequest.of(1500L, "usd", "cus_test"));

        assertEquals("pi_test_001", response.paymentIntentId());
        assertEquals("pi_test_001_secret", response.clientSecret());
    }

    @Test
    void createPaymentIntent_passesParamsToGateway() throws StripeException {
        when(gateway.createPaymentIntent(any(), isNull(), any())).thenReturn(mock(PaymentIntent.class));

        service.createPaymentIntent(CreatePaymentIntentRequest.of(2000L, "eur", "cus_eu"));

        verify(gateway).createPaymentIntent(argThat(p ->
                p.getAmount() == 2000L && "eur".equals(p.getCurrency()) && "cus_eu".equals(p.getCustomer())
        ), isNull(), any());
    }

    @Test
    void createPaymentIntent_withIdempotencyKey_passesItToGateway() throws StripeException {
        when(gateway.createPaymentIntent(any(), eq("idem-key"), any())).thenReturn(mock(PaymentIntent.class));

        final var request = new CreatePaymentIntentRequest(1000L, "usd", "cus_test",
                null, null, null, null, "idem-key");
        service.createPaymentIntent(request);

        verify(gateway).createPaymentIntent(any(), eq("idem-key"), any());
    }

    @Test
    void createPaymentIntent_stripeException_wrapsAsInternalServerError() throws StripeException {
        when(gateway.createPaymentIntent(any(), any(), any())).thenThrow(mock(StripeException.class));

        assertThrows(InternalServerErrorException.class,
                () -> service.createPaymentIntent(CreatePaymentIntentRequest.of(1000L, "usd", null)));
    }

    @Test
    void createPaymentIntent_withDescription_passesItToGateway() throws StripeException {
        when(gateway.createPaymentIntent(any(), any(), any())).thenReturn(mock(PaymentIntent.class));

        final var request = new CreatePaymentIntentRequest(1000L, "usd", "cus_test",
                "Gold add-on purchase", null, null, null, null);
        service.createPaymentIntent(request);

        verify(gateway).createPaymentIntent(argThat(p ->
                "Gold add-on purchase".equals(p.getDescription())
        ), isNull(), any());
    }

    @Test
    void createPaymentIntent_withMetadata_mergesIntoParams() throws StripeException {
        when(gateway.createPaymentIntent(any(), any(), any())).thenReturn(mock(PaymentIntent.class));

        final var request = new CreatePaymentIntentRequest(1000L, "usd", "cus_test",
                null, Map.of("addon_id", "addon_001"), null, null, null);
        service.createPaymentIntent(request);

        verify(gateway).createPaymentIntent(argThat(p ->
                "addon_001".equals(p.getMetadata().get("addon_id"))
        ), isNull(), any());
    }

    @Test
    void createPaymentIntent_includesUserIdInMetadata() throws StripeException {
        when(gateway.createPaymentIntent(any(), any(), any())).thenReturn(mock(PaymentIntent.class));

        service.createPaymentIntent(CreatePaymentIntentRequest.of(1000L, "usd", null));

        verify(gateway).createPaymentIntent(argThat(p ->
                "user_test_001".equals(p.getMetadata().get(StripeService.METADATA_USER_ID))
        ), isNull(), any());
    }

    // --- getSubscriptionStatus ---

    @Test
    void getSubscriptionStatus_mapsResponseCorrectly() throws StripeException {
        final var sub = mock(Subscription.class);
        when(sub.getId()).thenReturn("sub_test_001");
        when(sub.getStatus()).thenReturn("active");
        stubSubscriptionPeriodEnd(sub, 1893456000L);
        when(gateway.retrieveSubscription("sub_test_001", StripeMode.PRODUCTION)).thenReturn(sub);

        final var response = service.getSubscriptionStatus("sub_test_001");

        assertEquals("sub_test_001", response.subscriptionId());
        assertEquals("active", response.status());
        assertTrue(response.currentPeriodEnd().startsWith("2030-"));
    }

    @Test
    void getSubscriptionStatus_nullPeriodEnd_returnedAsNull() throws StripeException {
        final var sub = mock(Subscription.class);
        when(sub.getId()).thenReturn("sub_test_002");
        when(sub.getStatus()).thenReturn("canceled");
        when(gateway.retrieveSubscription("sub_test_002", StripeMode.PRODUCTION)).thenReturn(sub);

        assertNull(service.getSubscriptionStatus("sub_test_002").currentPeriodEnd());
    }

    @Test
    void getSubscriptionStatus_stripeException_wrapsAsInternalServerError() throws StripeException {
        when(gateway.retrieveSubscription(any(), any())).thenThrow(mock(StripeException.class));

        assertThrows(InternalServerErrorException.class,
                () -> service.getSubscriptionStatus("sub_missing"));
    }

    // --- recordPaymentReceipt ---

    @Test
    void recordPaymentReceipt_withUserId_savesReceiptToDao() {
        final var lookedUpUser = mock(User.class);
        when(userService.getUser("user_001")).thenReturn(lookedUpUser);

        service.recordPaymentReceipt("pi_receipt_001", 3000L, "gbp", "user_001");

        final var captor = ArgumentCaptor.forClass(Receipt.class);
        verify(receiptDao).createReceipt(captor.capture());
        final var receipt = captor.getValue();
        assertEquals("pi_receipt_001", receipt.getOriginalTransactionId());
        assertEquals("stripe", receipt.getSchema());
        assertEquals(lookedUpUser, receipt.getUser());
        assertTrue(receipt.getBody().contains("3000"));
        assertTrue(receipt.getBody().contains("gbp"));
    }

    @Test
    void recordPaymentReceipt_nullUserId_skipsDao() {
        service.recordPaymentReceipt("pi_skip_001", 1000L, "usd", null);
        verifyNoInteractions(receiptDao);
        verify(userService, never()).getUser(any());
    }

    @Test
    void recordPaymentReceipt_blankUserId_skipsDao() {
        service.recordPaymentReceipt("pi_skip_002", 1000L, "usd", "  ");
        verifyNoInteractions(receiptDao);
        verify(userService, never()).getUser(any());
    }

    // --- createBillingPortalSession ---

    @Test
    void createBillingPortalSession_mapsUrlFromSession() throws StripeException {
        final var session = mock(Session.class);
        when(session.getUrl()).thenReturn("https://billing.stripe.com/session/abc");
        when(gateway.createBillingPortalSession(any(), any())).thenReturn(session);

        assertEquals("https://billing.stripe.com/session/abc",
                service.createBillingPortalSession("cus_test", null));
    }

    @Test
    void createBillingPortalSession_withReturnUrl_passesItToGateway() throws StripeException {
        final var session = mock(Session.class);
        when(gateway.createBillingPortalSession(any(), any())).thenReturn(session);

        service.createBillingPortalSession("cus_abc", "https://example.com/return");

        verify(gateway).createBillingPortalSession(argThat(p ->
                "https://example.com/return".equals(p.getReturnUrl())
        ), any());
    }

    @Test
    void createBillingPortalSession_nullReturnUrl_omitsReturnUrl() throws StripeException {
        final var session = mock(Session.class);
        when(gateway.createBillingPortalSession(any(), any())).thenReturn(session);

        service.createBillingPortalSession("cus_abc", null);

        final var captor = ArgumentCaptor.forClass(SessionCreateParams.class);
        verify(gateway).createBillingPortalSession(captor.capture(), any());
        assertNull(captor.getValue().getReturnUrl());
    }

    // --- listSubscriptionsByCustomer ---

    @Test
    void listSubscriptionsByCustomer_mapsResultsAndCursor() throws StripeException {
        final var sub = mock(Subscription.class);
        when(sub.getId()).thenReturn("sub_001");
        when(sub.getStatus()).thenReturn("active");
        stubSubscriptionPeriodEnd(sub, 1893456000L);
        when(subscriptionCollection.getData()).thenReturn(List.of(sub));
        when(subscriptionCollection.getHasMore()).thenReturn(false);
        when(gateway.listSubscriptions(any(), any())).thenReturn(subscriptionCollection);

        final var result = service.listSubscriptionsByCustomer("cus_test", "active", 10, null);

        assertEquals("sub_001", result.subscriptions().getFirst().subscriptionId());
        assertEquals("active", result.subscriptions().getFirst().status());
        assertFalse(result.hasMore());
        assertEquals("sub_001", result.nextCursor());
    }

    @Test
    void listSubscriptionsByCustomer_passesStatusToGateway() throws StripeException {
        when(subscriptionCollection.getData()).thenReturn(List.of());
        when(subscriptionCollection.getHasMore()).thenReturn(false);
        when(gateway.listSubscriptions(any(), any())).thenReturn(subscriptionCollection);

        service.listSubscriptionsByCustomer("cus_test", "past_due", 10, null);

        final var captor = ArgumentCaptor.forClass(SubscriptionListParams.class);
        verify(gateway).listSubscriptions(captor.capture(), any());
        assertEquals(SubscriptionListParams.Status.PAST_DUE, captor.getValue().getStatus());
    }

    @Test
    void listSubscriptionsByCustomer_stripeException_wrapsAsInternalServerError() throws StripeException {
        when(gateway.listSubscriptions(any(), any())).thenThrow(mock(StripeException.class));

        assertThrows(InternalServerErrorException.class,
                () -> service.listSubscriptionsByCustomer("cus_test", null, 10, null));
    }

    // --- recordMeterEvent ---

    @Test
    void recordMeterEvent_passesAllFieldsToGateway() throws StripeException {
        service.recordMeterEvent("cus_test", "api_requests", java.math.BigDecimal.valueOf(25), "idem-key-abc");

        final var captor = ArgumentCaptor.forClass(com.stripe.param.billing.MeterEventCreateParams.class);
        verify(gateway).createMeterEvent(captor.capture(), eq("idem-key-abc"), any());

        final var params = captor.getValue();
        assertEquals("api_requests", params.getEventName());
        assertEquals("idem-key-abc", params.getIdentifier());
        assertEquals("cus_test", params.getPayload().get("stripe_customer_id"));
        assertEquals("25", params.getPayload().get("value"));
    }

    @Test
    void recordMeterEvent_supportsDecimalValue() throws StripeException {
        service.recordMeterEvent("cus_test", "api_requests", new java.math.BigDecimal("0.25"), "idem-key-frac");

        final var captor = ArgumentCaptor.forClass(com.stripe.param.billing.MeterEventCreateParams.class);
        verify(gateway).createMeterEvent(captor.capture(), eq("idem-key-frac"), any());

        assertEquals("0.25", captor.getValue().getPayload().get("value"));
    }

    @Test
    void recordMeterEvent_success_autoRecordsPostedOutcome() throws StripeException {
        service.recordMeterEvent("cus_test", "api_requests", new java.math.BigDecimal("0.25"), "idem-key-auto");

        final var captor = ArgumentCaptor.forClass(PostingRecord.class);
        verify(postingService).recordPostingOutcome(captor.capture());

        final var record = captor.getValue();
        assertEquals("idem-key-auto", record.identifier());
        assertEquals("cus_test", record.customerId());
        assertEquals("api_requests", record.eventName());
        assertEquals(new java.math.BigDecimal("0.25"), record.quantity());
        assertEquals(PostingOutcome.POSTED, record.outcome());
        assertEquals(StripeMode.PRODUCTION, record.mode());
        assertNull(record.detail());
    }

    @Test
    void recordMeterEvent_failure_autoRecordsFailedOutcome_andStillThrows() throws StripeException {
        when(gateway.createMeterEvent(any(), any(), any())).thenThrow(mock(StripeException.class));

        assertThrows(InternalServerErrorException.class,
                () -> service.recordMeterEvent("cus_test", "api_requests", java.math.BigDecimal.ONE, "idem-key-fail"));

        final var captor = ArgumentCaptor.forClass(PostingRecord.class);
        verify(postingService).recordPostingOutcome(captor.capture());

        final var record = captor.getValue();
        assertEquals("idem-key-fail", record.identifier());
        assertEquals(PostingOutcome.FAILED, record.outcome());
        assertNotNull(record.detail());
    }

    @Test
    void recordMeterEvent_postingStoreFailure_doesNotFailThePosting() throws StripeException {
        doThrow(new RuntimeException("ledger down"))
                .when(postingService).recordPostingOutcome(any());

        assertDoesNotThrow(() ->
                service.recordMeterEvent("cus_test", "api_requests", java.math.BigDecimal.ONE, "idem-key-ok"));
        verify(gateway).createMeterEvent(any(), any(), any());
    }

    @Test
    void recordMeterEvent_noActiveMeterStripeException_throwsNoSuchMeterException() throws StripeException {
        final var stripeException = mock(com.stripe.exception.InvalidRequestException.class);
        when(stripeException.getMessage()).thenReturn("No active meter found for event name \"api_requests\".");
        doThrow(stripeException).when(gateway).createMeterEvent(any(), any(), any());

        final var thrown = assertThrows(NoSuchMeterException.class, () ->
                service.recordMeterEvent("cus_test", "api_requests", java.math.BigDecimal.ONE, "idem-key"));
        assertEquals("api_requests", thrown.getEventName());
    }

    @Test
    void recordMeterEvent_gatewayThrowsRawRuntimeException_wrapsAsStripeMalformedResponseException() throws StripeException {
        // Reproduces stripe-java's own bug: LiveStripeResponseGetter.handleApiError's
        // Gson.fromJson(body, JsonObject.class).checkcast only has an exception-table entry for
        // JsonSyntaxException, not ClassCastException — a non-object error body (observed for "no
        // active meter" responses) escapes as a raw, message-less ClassCastException instead of a
        // StripeException. StripeServiceImpl must not let that leak uncontextualized.
        doThrow(new ClassCastException()).when(gateway).createMeterEvent(any(), any(), any());

        final var thrown = assertThrows(StripeMalformedResponseException.class, () ->
                service.recordMeterEvent("cus_test", "api_requests", java.math.BigDecimal.ONE, "idem-key"));
        assertInstanceOf(ClassCastException.class, thrown.getCause());
        assertTrue(thrown.getMessage().contains("api_requests"));
    }

    // --- resolvePriceForMeterEventName ---

    @Test
    void resolvePriceForMeterEventName_withSubscriptionId_returnsPriceFromSubscriptionItem() throws StripeException {
        final var meter = mock(com.stripe.model.billing.Meter.class);
        when(meter.getEventName()).thenReturn("api_requests");
        when(meter.getId()).thenReturn("mtr_001");
        final var meterCollection = mock(com.stripe.model.billing.MeterCollection.class);
        when(meterCollection.getData()).thenReturn(List.of(meter));
        when(gateway.listMeters(any(), any())).thenReturn(meterCollection);

        final var recurring = mock(com.stripe.model.Price.Recurring.class);
        when(recurring.getMeter()).thenReturn("mtr_001");
        final var price = mock(Price.class);
        when(price.getId()).thenReturn("price_tier_2");
        when(price.getProduct()).thenReturn("prod_001");
        when(price.getCurrency()).thenReturn("usd");
        when(price.getType()).thenReturn("recurring");
        when(price.getUnitAmount()).thenReturn(500L);
        when(price.getRecurring()).thenReturn(recurring);

        final var item = mock(com.stripe.model.SubscriptionItem.class);
        when(item.getPrice()).thenReturn(price);
        final var itemCollection = mock(com.stripe.model.SubscriptionItemCollection.class);
        when(itemCollection.getData()).thenReturn(List.of(item));
        final var sub = mock(Subscription.class);
        when(sub.getItems()).thenReturn(itemCollection);
        when(gateway.retrieveSubscription("sub_001", StripeMode.PRODUCTION)).thenReturn(sub);

        final var result = service.resolvePriceForMeterEventName("api_requests", "sub_001");

        assertTrue(result.isPresent());
        assertEquals("price_tier_2", result.get().id());
        verifyNoInteractions(meterPriceCache);
    }

    @Test
    void resolvePriceForMeterEventName_withSubscriptionId_noMatchingItem_returnsEmpty() throws StripeException {
        final var meter = mock(com.stripe.model.billing.Meter.class);
        when(meter.getEventName()).thenReturn("api_requests");
        when(meter.getId()).thenReturn("mtr_001");
        final var meterCollection = mock(com.stripe.model.billing.MeterCollection.class);
        when(meterCollection.getData()).thenReturn(List.of(meter));
        when(gateway.listMeters(any(), any())).thenReturn(meterCollection);

        final var otherRecurring = mock(com.stripe.model.Price.Recurring.class);
        when(otherRecurring.getMeter()).thenReturn("mtr_other");
        final var otherPrice = mock(Price.class);
        when(otherPrice.getRecurring()).thenReturn(otherRecurring);
        final var item = mock(com.stripe.model.SubscriptionItem.class);
        when(item.getPrice()).thenReturn(otherPrice);
        final var itemCollection = mock(com.stripe.model.SubscriptionItemCollection.class);
        when(itemCollection.getData()).thenReturn(List.of(item));
        final var sub = mock(Subscription.class);
        when(sub.getItems()).thenReturn(itemCollection);
        when(gateway.retrieveSubscription("sub_001", StripeMode.PRODUCTION)).thenReturn(sub);

        assertTrue(service.resolvePriceForMeterEventName("api_requests", "sub_001").isEmpty());
    }

    @Test
    void resolvePriceForMeterEventName_withSubscriptionId_unknownEventName_returnsEmptyWithoutFetchingSubscription() throws StripeException {
        final var meterCollection = mock(com.stripe.model.billing.MeterCollection.class);
        when(meterCollection.getData()).thenReturn(List.of());
        when(gateway.listMeters(any(), any())).thenReturn(meterCollection);

        assertTrue(service.resolvePriceForMeterEventName("unknown_event", "sub_001").isEmpty());
        verify(gateway, never()).retrieveSubscription(any(), any());
    }

    @Test
    void resolvePriceForMeterEventName_blankSubscriptionId_fallsBackToCatalogueWideLookup() throws StripeException {
        final var cached = Optional.of(new PriceSummary("price_cached", "prod_001", null, 100L, "usd", "recurring", "month"));
        when(meterPriceCache.get("PRODUCTION|api_requests")).thenReturn(cached);

        final var result = service.resolvePriceForMeterEventName("api_requests", "  ");

        assertSame(cached, result);
        verifyNoInteractions(gateway);
    }

    @Test
    void resolvePriceForMeterEventName_noSubscriptionId_cacheHit_doesNotCallGateway() throws StripeException {
        final var cached = Optional.of(new PriceSummary("price_cached", "prod_001", null, 100L, "usd", "recurring", "month"));
        when(meterPriceCache.get("PRODUCTION|api_requests")).thenReturn(cached);

        assertSame(cached, service.resolvePriceForMeterEventName("api_requests"));
        verifyNoInteractions(gateway);
    }

    // --- createSubscription ---

    @Test
    void createSubscription_mapsSubscriptionResponse() throws StripeException {
        final var sub = mock(Subscription.class);
        when(sub.getId()).thenReturn("sub_new");
        when(sub.getStatus()).thenReturn("active");
        stubSubscriptionPeriodEnd(sub, 1893456000L);
        when(gateway.createSubscription(any(), isNull(), any())).thenReturn(sub);

        final var result = service.createSubscription("cus_test", CreateSubscriptionRequest.of("price_test"));

        assertEquals("sub_new", result.subscriptionId());
        assertEquals("active", result.status());
        assertNotNull(result.currentPeriodEnd());
    }

    @Test
    void createSubscription_passesCustomerAndPriceToGateway() throws StripeException {
        final var sub = mock(Subscription.class);
        when(gateway.createSubscription(any(), isNull(), any())).thenReturn(sub);

        service.createSubscription("cus_abc", CreateSubscriptionRequest.of("price_xyz"));

        final var captor = ArgumentCaptor.forClass(SubscriptionCreateParams.class);
        verify(gateway).createSubscription(captor.capture(), isNull(), any());
        assertEquals("cus_abc", captor.getValue().getCustomer());
        assertEquals("price_xyz", captor.getValue().getItems().getFirst().getPrice());
        assertEquals(SubscriptionCreateParams.BillingMode.Type.FLEXIBLE,
                captor.getValue().getBillingMode().getType());
    }

    @Test
    void createSubscription_withMetadataAndIdempotencyKey_passesThrough() throws StripeException {
        final var sub = mock(Subscription.class);
        when(gateway.createSubscription(any(), eq("sub-idem-key"), any())).thenReturn(sub);

        final var request = new CreateSubscriptionRequest("price_xyz", "Gold plan", Map.of("org_id", "org_001"), "sub-idem-key");
        service.createSubscription("cus_abc", request);

        verify(gateway).createSubscription(argThat(p -> {
                @SuppressWarnings("unchecked")
                var meta = (java.util.Map<String, String>) p.getMetadata();
                return "Gold plan".equals(p.getDescription()) && "org_001".equals(meta.get("org_id"));
        }), eq("sub-idem-key"), any());
    }

    @Test
    void createSubscription_stripeException_wrapsAppropriately() throws StripeException {
        when(gateway.createSubscription(any(), any(), any())).thenThrow(mock(StripeException.class));

        assertThrows(InternalServerErrorException.class,
                () -> service.createSubscription("cus_test", CreateSubscriptionRequest.of("price_test")));
    }

    @Test
    void createSubscription_withPriceIds_buildsOneItemPerPrice() throws StripeException {
        final var sub = mock(Subscription.class);
        when(gateway.createSubscription(any(), isNull(), any())).thenReturn(sub);

        service.createSubscription("cus_abc", CreateSubscriptionRequest.ofPrices(List.of("price_a", "price_b")));

        final var captor = ArgumentCaptor.forClass(SubscriptionCreateParams.class);
        verify(gateway).createSubscription(captor.capture(), isNull(), any());
        final var items = captor.getValue().getItems();
        assertEquals(2, items.size());
        assertEquals("price_a", items.get(0).getPrice());
        assertEquals("price_b", items.get(1).getPrice());
    }

    @Test
    void createSubscription_withBothPriceForms_rejected() {
        final var request = new CreateSubscriptionRequest("price_a", null, null, null, List.of("price_b"));
        assertThrows(IllegalArgumentException.class, () -> service.createSubscription("cus_abc", request));
        verifyNoInteractions(gateway);
    }

    @Test
    void createSubscription_withNeitherPriceForm_rejected() {
        final var request = new CreateSubscriptionRequest(null, null, null, null, List.of());
        assertThrows(IllegalArgumentException.class, () -> service.createSubscription("cus_abc", request));
        verifyNoInteractions(gateway);
    }

    @Test
    void createSubscription_withDuplicatePriceIds_deduplicates() throws StripeException {
        final var sub = mock(Subscription.class);
        when(gateway.createSubscription(any(), isNull(), any())).thenReturn(sub);

        service.createSubscription("cus_abc", CreateSubscriptionRequest.ofPrices(List.of("price_a", "price_a")));

        final var captor = ArgumentCaptor.forClass(SubscriptionCreateParams.class);
        verify(gateway).createSubscription(captor.capture(), isNull(), any());
        assertEquals(1, captor.getValue().getItems().size());
    }

    @Test
    void createSubscription_withMixedCurrencyPrices_rejected() throws StripeException {
        final var usd = priceWithCurrency("usd");
        final var eur = priceWithCurrency("eur");
        when(gateway.retrievePrice(eq("price_a"), any())).thenReturn(usd);
        when(gateway.retrievePrice(eq("price_b"), any())).thenReturn(eur);

        assertThrows(IllegalArgumentException.class,
                () -> service.createSubscription("cus_abc", CreateSubscriptionRequest.ofPrices(List.of("price_a", "price_b"))));
        verify(gateway, never()).createSubscription(any(), any(), any());
    }

    @Test
    void createSubscription_withSharedCurrency_proceeds() throws StripeException {
        final var sub = mock(Subscription.class);
        final var usd = priceWithCurrency("usd");
        when(gateway.retrievePrice(any(), any())).thenReturn(usd);
        when(gateway.createSubscription(any(), isNull(), any())).thenReturn(sub);

        service.createSubscription("cus_abc", CreateSubscriptionRequest.ofPrices(List.of("price_a", "price_b")));

        verify(gateway).createSubscription(any(), isNull(), any());
    }

    // --- updateSubscriptionItems ---

    private com.stripe.model.SubscriptionItem subscriptionItem(String id, String priceId) {
        final var item = mock(com.stripe.model.SubscriptionItem.class);
        when(item.getId()).thenReturn(id);
        final var price = mock(Price.class);
        when(price.getId()).thenReturn(priceId);
        when(item.getPrice()).thenReturn(price);
        return item;
    }

    private Price priceWithCurrency(String currency) {
        final var price = mock(Price.class);
        when(price.getCurrency()).thenReturn(currency);
        return price;
    }

    /**
     * Basil+ subscriptions carry no top-level period end — {@code toStatusResponse} derives it
     * from the subscription items' {@code current_period_end}.
     */
    private void stubSubscriptionPeriodEnd(Subscription sub, Long epochSecond) {
        final var si = mock(com.stripe.model.SubscriptionItem.class);
        when(si.getCurrentPeriodEnd()).thenReturn(epochSecond);
        final var collection = mock(com.stripe.model.SubscriptionItemCollection.class);
        when(collection.getData()).thenReturn(List.of(si));
        when(sub.getItems()).thenReturn(collection);
    }

    @Test
    void getSubscriptionStatus_mapsItems() throws StripeException {
        final var si = subscriptionItem("si_a", "price_a");
        final var itemCollection = mock(com.stripe.model.SubscriptionItemCollection.class);
        when(itemCollection.getData()).thenReturn(List.of(si));
        final var sub = mock(Subscription.class);
        when(sub.getId()).thenReturn("sub_live");
        when(sub.getStatus()).thenReturn("active");
        when(sub.getItems()).thenReturn(itemCollection);
        when(gateway.retrieveSubscription("sub_live", StripeMode.PRODUCTION)).thenReturn(sub);

        final var result = service.getSubscriptionStatus("sub_live");

        assertEquals(1, result.items().size());
        assertEquals("si_a", result.items().getFirst().id());
        assertEquals("price_a", result.items().getFirst().priceId());
    }

    @Test
    void updateSubscriptionItems_keepsAddsAndDeletes() throws StripeException {
        final var siA = subscriptionItem("si_a", "price_a");
        final var siB = subscriptionItem("si_b", "price_b");
        final var itemCollection = mock(com.stripe.model.SubscriptionItemCollection.class);
        when(itemCollection.getData()).thenReturn(List.of(siA, siB));
        final var current = mock(Subscription.class);
        when(current.getItems()).thenReturn(itemCollection);
        when(gateway.retrieveSubscription("sub_live", StripeMode.PRODUCTION)).thenReturn(current);

        final var updated = mock(Subscription.class);
        when(gateway.updateSubscription(eq("sub_live"), any(), isNull(), any())).thenReturn(updated);

        service.updateSubscriptionItems("sub_live", List.of("price_a", "price_c"), null);

        final var captor = ArgumentCaptor.forClass(SubscriptionUpdateParams.class);
        verify(gateway).updateSubscription(eq("sub_live"), captor.capture(), isNull(), any());
        final var items = captor.getValue().getItems();
        // price_a kept (by id), price_c added, price_b deleted
        assertEquals(3, items.size());
        final var kept = items.stream().filter(i -> "price_a".equals(i.getPrice())).findFirst().orElseThrow();
        assertEquals("si_a", kept.getId());
        assertNull(kept.getDeleted());
        final var added = items.stream().filter(i -> "price_c".equals(i.getPrice())).findFirst().orElseThrow();
        assertNull(added.getId());
        final var deleted = items.stream().filter(i -> Boolean.TRUE.equals(i.getDeleted())).findFirst().orElseThrow();
        assertEquals("si_b", deleted.getId());
        assertNull(deleted.getPrice());
    }

    @Test
    void updateSubscriptionItems_idempotentWhenAlreadyMatching() throws StripeException {
        final var siA = subscriptionItem("si_a", "price_a");
        final var itemCollection = mock(com.stripe.model.SubscriptionItemCollection.class);
        when(itemCollection.getData()).thenReturn(List.of(siA));
        final var current = mock(Subscription.class);
        when(current.getItems()).thenReturn(itemCollection);
        when(gateway.retrieveSubscription("sub_live", StripeMode.PRODUCTION)).thenReturn(current);

        final var updated = mock(Subscription.class);
        when(gateway.updateSubscription(eq("sub_live"), any(), isNull(), any())).thenReturn(updated);

        service.updateSubscriptionItems("sub_live", List.of("price_a"), null);

        final var captor = ArgumentCaptor.forClass(SubscriptionUpdateParams.class);
        verify(gateway).updateSubscription(eq("sub_live"), captor.capture(), isNull(), any());
        final var items = captor.getValue().getItems();
        assertEquals(1, items.size());
        assertEquals("si_a", items.getFirst().getId());
        assertEquals("price_a", items.getFirst().getPrice());
    }

    @Test
    void updateSubscriptionItems_emptyPriceList_rejected() {
        assertThrows(IllegalArgumentException.class,
                () -> service.updateSubscriptionItems("sub_live", List.<String>of(), null));
        verifyNoInteractions(gateway);
    }

    @Test
    void updateSubscriptionItems_withDuplicatePriceIds_deduplicates() throws StripeException {
        final var siA = subscriptionItem("si_a", "price_a");
        final var itemCollection = mock(com.stripe.model.SubscriptionItemCollection.class);
        when(itemCollection.getData()).thenReturn(List.of(siA));
        final var current = mock(Subscription.class);
        when(current.getItems()).thenReturn(itemCollection);
        when(gateway.retrieveSubscription("sub_live", StripeMode.PRODUCTION)).thenReturn(current);

        final var updated = mock(Subscription.class);
        when(gateway.updateSubscription(eq("sub_live"), any(), isNull(), any())).thenReturn(updated);

        service.updateSubscriptionItems("sub_live", List.of("price_a", "price_a"), null);

        final var captor = ArgumentCaptor.forClass(SubscriptionUpdateParams.class);
        verify(gateway).updateSubscription(eq("sub_live"), captor.capture(), isNull(), any());
        assertEquals(1, captor.getValue().getItems().size());
    }

    @Test
    void updateSubscriptionItems_withMixedCurrencyPrices_rejected() throws StripeException {
        when(gateway.retrieveSubscription(eq("sub_live"), any())).thenReturn(mock(Subscription.class));
        final var usd = priceWithCurrency("usd");
        final var eur = priceWithCurrency("eur");
        when(gateway.retrievePrice(eq("price_a"), any())).thenReturn(usd);
        when(gateway.retrievePrice(eq("price_b"), any())).thenReturn(eur);

        assertThrows(IllegalArgumentException.class,
                () -> service.updateSubscriptionItems("sub_live", List.of("price_a", "price_b"), null));
        verify(gateway, never()).updateSubscription(any(), any(), any(), any());
    }

    @Test
    void resolveInvoicePaymentIntent_expandsPaymentsAndReturnsIntentId() throws StripeException {
        final var payment = mock(com.stripe.model.InvoicePayment.class);
        final var paymentRef = mock(com.stripe.model.InvoicePayment.Payment.class);
        when(paymentRef.getPaymentIntent()).thenReturn("pi_resolved");
        when(payment.getPayment()).thenReturn(paymentRef);
        final var payments = mock(com.stripe.model.InvoicePaymentCollection.class);
        when(payments.getData()).thenReturn(List.of(payment));
        final var invoice = mock(Invoice.class);
        when(invoice.getPayments()).thenReturn(payments);
        when(gateway.retrieveInvoice(eq("in_001"), any(), any())).thenReturn(invoice);

        assertEquals("pi_resolved", service.resolveInvoicePaymentIntent("in_001"));

        verify(gateway).retrieveInvoice(eq("in_001"), argThat(p ->
                p.getExpand().contains("payments.data.payment.payment_intent")), any());
    }

    // --- cancelSubscription ---

    @Test
    void cancelSubscription_returnsCanceledStatus() throws StripeException {
        final var sub = mock(Subscription.class);
        when(sub.getId()).thenReturn("sub_cancel");
        when(sub.getStatus()).thenReturn("canceled");
        when(gateway.cancelSubscription("sub_cancel", StripeMode.PRODUCTION)).thenReturn(sub);

        final var result = service.cancelSubscription("sub_cancel");

        assertEquals("sub_cancel", result.subscriptionId());
        assertEquals("canceled", result.status());
        assertNull(result.currentPeriodEnd());
    }

    @Test
    void cancelSubscription_stripeException_wrapsAppropriately() throws StripeException {
        when(gateway.cancelSubscription(any(), any())).thenThrow(mock(StripeException.class));

        assertThrows(InternalServerErrorException.class,
                () -> service.cancelSubscription("sub_test"));
    }

    // --- listProducts ---

    @Test
    void listProducts_mapsResponseCorrectly() throws StripeException {
        final var price = mock(Price.class);
        when(price.getId()).thenReturn("price_001");
        when(price.getProduct()).thenReturn("prod_001");
        when(price.getCurrency()).thenReturn("usd");
        when(price.getType()).thenReturn("recurring");
        when(price.getUnitAmount()).thenReturn(999L);
        final var recurring = mock(com.stripe.model.Price.Recurring.class);
        when(recurring.getInterval()).thenReturn("month");
        when(price.getRecurring()).thenReturn(recurring);

        final var product = mock(com.stripe.model.Product.class);
        when(product.getId()).thenReturn("prod_001");
        when(product.getName()).thenReturn("Gold Plan");
        when(product.getDescription()).thenReturn("Our best plan");
        when(product.getActive()).thenReturn(true);
        when(product.getDefaultPriceObject()).thenReturn(price);
        when(productCollection.getData()).thenReturn(List.of(product));
        when(gateway.listProducts(any(), any())).thenReturn(productCollection);

        final var result = service.listProducts(true, 10);

        assertEquals(1, result.size());
        final var summary = result.getFirst();
        assertEquals("prod_001", summary.id());
        assertEquals("Gold Plan", summary.name());
        assertEquals("Our best plan", summary.description());
        assertTrue(summary.active());
        assertNotNull(summary.defaultPrice());
        assertEquals("price_001", summary.defaultPrice().id());
        assertEquals(999L, summary.defaultPrice().unitAmount());
        assertEquals("usd", summary.defaultPrice().currency());
        assertEquals("month", summary.defaultPrice().interval());
    }

    @Test
    void listProducts_nullDefaultPrice_mappedAsNull() throws StripeException {
        final var product = mock(com.stripe.model.Product.class);
        when(product.getId()).thenReturn("prod_002");
        when(product.getName()).thenReturn("Free Tier");
        when(product.getActive()).thenReturn(true);
        when(product.getDefaultPriceObject()).thenReturn(null);
        when(productCollection.getData()).thenReturn(List.of(product));
        when(gateway.listProducts(any(), any())).thenReturn(productCollection);

        final var result = service.listProducts(true, 10);

        assertNull(result.getFirst().defaultPrice());
    }

    @Test
    void listProducts_passesFiltersAndExpandToGateway() throws StripeException {
        when(productCollection.getData()).thenReturn(List.of());
        when(gateway.listProducts(any(), any())).thenReturn(productCollection);

        service.listProducts(false, 50);

        final var captor = ArgumentCaptor.forClass(com.stripe.param.ProductListParams.class);
        verify(gateway).listProducts(captor.capture(), any());
        final var params = captor.getValue();
        assertEquals(Boolean.FALSE, params.getActive());
        assertEquals(50L, params.getLimit());
        assertTrue(params.getExpand().contains("data.default_price"));
    }

    // --- listPrices ---

    @Test
    void listPrices_cacheMiss_fetchesFromStripeAndCaches() throws StripeException {
        when(priceCache.get(any())).thenReturn(null);

        final var price = mock(Price.class);
        when(price.getId()).thenReturn("price_001");
        when(price.getProduct()).thenReturn("prod_001");
        when(price.getCurrency()).thenReturn("usd");
        when(price.getType()).thenReturn("recurring");
        when(price.getUnitAmount()).thenReturn(999L);
        final var recurring = mock(com.stripe.model.Price.Recurring.class);
        when(recurring.getInterval()).thenReturn("month");
        when(price.getRecurring()).thenReturn(recurring);
        when(priceCollection.getData()).thenReturn(List.of(price));
        when(gateway.listPrices(any(), any())).thenReturn(priceCollection);

        final var result = service.listPrices("prod_001", true, 10);

        assertEquals(1, result.size());
        assertEquals("month", result.getFirst().interval());
        verify(priceCache).put(any(), eq(result));
    }

    @Test
    void listPrices_cacheHit_doesNotCallGateway() throws StripeException {
        final var cached = List.of(new PriceSummary("price_001", "prod_001", null, 999L, "usd", "recurring", "month"));
        when(priceCache.get(any())).thenReturn(cached);

        assertSame(cached, service.listPrices("prod_001", true, 10));
        verifyNoInteractions(gateway);
    }

    @Test
    void listPrices_passesFiltersToGateway() throws StripeException {
        when(priceCache.get(any())).thenReturn(null);
        when(priceCollection.getData()).thenReturn(List.of());
        when(gateway.listPrices(any(), any())).thenReturn(priceCollection);

        service.listPrices("prod_filter", false, 25);

        final var captor = ArgumentCaptor.forClass(PriceListParams.class);
        verify(gateway).listPrices(captor.capture(), any());
        assertEquals("prod_filter", captor.getValue().getProduct());
        assertEquals(Boolean.FALSE, captor.getValue().getActive());
        assertEquals(25L, captor.getValue().getLimit());
    }

    // --- retrievePrice ---

    @Test
    void retrievePrice_mapsResponseCorrectly() throws StripeException {
        final var price = mock(Price.class);
        when(price.getId()).thenReturn("price_single");
        when(price.getProduct()).thenReturn("prod_001");
        when(price.getNickname()).thenReturn("Gold Monthly");
        when(price.getUnitAmount()).thenReturn(999L);
        when(price.getCurrency()).thenReturn("usd");
        when(price.getType()).thenReturn("recurring");
        final var recurring = mock(com.stripe.model.Price.Recurring.class);
        when(recurring.getInterval()).thenReturn("month");
        when(price.getRecurring()).thenReturn(recurring);
        when(gateway.retrievePrice("price_single", StripeMode.PRODUCTION)).thenReturn(price);

        final var result = service.retrievePrice("price_single");

        assertEquals("price_single", result.id());
        assertEquals("Gold Monthly", result.nickname());
        assertEquals("month", result.interval());
    }

    // --- findCustomerByMetadata ---

    @Test
    void findCustomerByMetadata_found_returnsCustomerId() throws StripeException {
        final var customer = mock(Customer.class);
        when(customer.getId()).thenReturn("cus_found");
        final var searchResult = mock(CustomerSearchResult.class);
        when(searchResult.getData()).thenReturn(List.of(customer));
        when(gateway.searchCustomers(any(), any())).thenReturn(searchResult);

        assertTrue(service.findCustomerByMetadata("orgId", "org_001").isPresent());
        assertEquals("cus_found", service.findCustomerByMetadata("orgId", "org_001").get());
    }

    @Test
    void findCustomerByMetadata_notFound_returnsEmpty() throws StripeException {
        final var searchResult = mock(CustomerSearchResult.class);
        when(searchResult.getData()).thenReturn(List.of());
        when(gateway.searchCustomers(any(), any())).thenReturn(searchResult);

        assertTrue(service.findCustomerByMetadata("orgId", "org_missing").isEmpty());
    }

    // --- createCheckoutSession ---

    @Test
    void createCheckoutSession_mapsResponse() throws StripeException {
        final var session = mock(com.stripe.model.checkout.Session.class);
        when(session.getId()).thenReturn("cs_test_001");
        when(session.getUrl()).thenReturn("https://checkout.stripe.com/pay/cs_test_001");
        when(gateway.createCheckoutSession(any(), isNull(), any())).thenReturn(session);

        final var request = new CreateCheckoutSessionRequest(
                "cus_test", "price_001", "https://example.com/success", "https://example.com/cancel", null, null, null);
        final var result = service.createCheckoutSession(request);

        assertEquals("cs_test_001", result.sessionId());
    }

    @Test
    void createCheckoutSession_withIdempotencyKey_passesItToGateway() throws StripeException {
        final var session = mock(com.stripe.model.checkout.Session.class);
        when(gateway.createCheckoutSession(any(), eq("checkout-idem"), any())).thenReturn(session);

        final var request = new CreateCheckoutSessionRequest(
                "cus_test", "price_001", "https://example.com/success", "https://example.com/cancel", null, "checkout-idem", null);
        service.createCheckoutSession(request);

        verify(gateway).createCheckoutSession(any(), eq("checkout-idem"), any());
    }

    @Test
    void createCheckoutSession_nullMode_defaultsToSubscription() throws StripeException {
        when(gateway.createCheckoutSession(any(), any(), any())).thenReturn(mock(com.stripe.model.checkout.Session.class));

        final var request = new CreateCheckoutSessionRequest(
                "cus_test", "price_001", "https://example.com/success", "https://example.com/cancel", null, null, null);
        service.createCheckoutSession(request);

        verify(gateway).createCheckoutSession(argThat(p ->
                p.getMode() == com.stripe.param.checkout.SessionCreateParams.Mode.SUBSCRIPTION
        ), isNull(), any());
    }

    @Test
    void createCheckoutSession_withMetadata_propagatesToSessionAndSubscriptionData() throws StripeException {
        when(gateway.createCheckoutSession(any(), any(), any())).thenReturn(mock(com.stripe.model.checkout.Session.class));

        final var meta = Map.of("orgId", "org_001", "addonId", "addon_xyz");
        final var request = new CreateCheckoutSessionRequest(
                "cus_test", "price_001", "https://example.com/success", "https://example.com/cancel",
                "subscription", null, meta);
        service.createCheckoutSession(request);

        verify(gateway).createCheckoutSession(argThat(p -> {
            final var sessionMeta = p.getMetadata();
            final var subData = p.getSubscriptionData();
            if (sessionMeta == null || subData == null) return false;
            final var subMeta = subData.getMetadata();
            return sessionMeta.containsKey("orgId") && subMeta != null && subMeta.containsKey("orgId");
        }), isNull(), any());
    }

    @Test
    void createCheckoutSession_withMetadataAndPaymentMode_propagatesToPaymentIntentData() throws StripeException {
        when(gateway.createCheckoutSession(any(), any(), any())).thenReturn(mock(com.stripe.model.checkout.Session.class));

        final var meta = Map.of("orgId", "org_002");
        final var request = new CreateCheckoutSessionRequest(
                "cus_test", "price_001", "https://example.com/success", "https://example.com/cancel",
                "payment", null, meta);
        service.createCheckoutSession(request);

        verify(gateway).createCheckoutSession(argThat(p -> {
            final var piData = p.getPaymentIntentData();
            if (piData == null) return false;
            final var piMeta = piData.getMetadata();
            return piMeta != null && piMeta.containsKey("orgId");
        }), isNull(), any());
    }

    // --- listInvoices ---

    @Test
    void listInvoices_mapsResponseCorrectly() throws StripeException {
        final var invoice = mock(Invoice.class);
        when(invoice.getId()).thenReturn("in_001");
        final var subDetails = mock(com.stripe.model.Invoice.Parent.SubscriptionDetails.class);
        when(subDetails.getSubscription()).thenReturn("sub_001");
        final var parent = mock(com.stripe.model.Invoice.Parent.class);
        when(parent.getSubscriptionDetails()).thenReturn(subDetails);
        when(invoice.getParent()).thenReturn(parent);
        when(invoice.getAmountPaid()).thenReturn(999L);
        when(invoice.getCurrency()).thenReturn("usd");
        when(invoice.getStatus()).thenReturn("paid");
        when(invoice.getCreated()).thenReturn(1893456000L);
        when(invoiceCollection.getData()).thenReturn(List.of(invoice));
        when(gateway.listInvoices(any(), any())).thenReturn(invoiceCollection);

        final var result = service.listInvoices("cus_test", 10, null);

        assertEquals(1, result.size());
        final var summary = result.getFirst();
        assertEquals("in_001", summary.id());
        assertEquals("sub_001", summary.subscriptionId());
        assertEquals(999L, summary.amountPaid());
        assertEquals("usd", summary.currency());
        assertEquals("paid", summary.status());
        assertNotNull(summary.createdAt());
    }

    @Test
    void listInvoices_passesLimitAndCursorToGateway() throws StripeException {
        when(invoiceCollection.getData()).thenReturn(List.of());
        when(gateway.listInvoices(any(), any())).thenReturn(invoiceCollection);

        service.listInvoices("cus_test", 20, "in_cursor");

        verify(gateway).listInvoices(argThat(p ->
                "cus_test".equals(p.getCustomer())
                && p.getLimit() == 20L
                && "in_cursor".equals(p.getStartingAfter())
        ), any());
    }

    @Test
    void listInvoices_stripeException_wrapsAppropriately() throws StripeException {
        when(gateway.listInvoices(any(), any())).thenThrow(mock(StripeException.class));

        assertThrows(InternalServerErrorException.class,
                () -> service.listInvoices("cus_test", 10, null));
    }

    // --- updateCustomer ---

    @Test
    void updateCustomer_callsGatewayWithParams() throws StripeException {
        when(gateway.updateCustomer(eq("cus_test"), any(), any())).thenReturn(mock(Customer.class));

        service.updateCustomer("cus_test", "new@example.com", "New Name");

        verify(gateway).updateCustomer(eq("cus_test"), argThat(p ->
                "new@example.com".equals(p.getEmail()) && "New Name".equals(p.getName())
        ), any());
    }

    @Test
    void updateCustomer_nullEmail_omitsEmailFromParams() throws StripeException {
        when(gateway.updateCustomer(any(), any(), any())).thenReturn(mock(Customer.class));

        service.updateCustomer("cus_test", null, "New Name");

        verify(gateway).updateCustomer(any(), argThat(p -> p.getEmail() == null), any());
    }

    @Test
    void updateCustomer_stripeException_wrapsAppropriately() throws StripeException {
        when(gateway.updateCustomer(any(), any(), any())).thenThrow(mock(StripeException.class));

        assertThrows(InternalServerErrorException.class,
                () -> service.updateCustomer("cus_test", "x@x.com", "X"));
    }

    // --- getCustomerUsageTotals ---

    private com.stripe.model.billing.MeterCollection mockMeterCatalogueWithId(String meterId, String eventName) throws StripeException {
        final var meter = mock(com.stripe.model.billing.Meter.class);
        // Lenient: some rollup tests never reach the per-meter mapping where these are read.
        lenient().when(meter.getEventName()).thenReturn(eventName);
        lenient().when(meter.getId()).thenReturn(meterId);
        final var meterCollection = mock(com.stripe.model.billing.MeterCollection.class);
        when(meterCollection.getData()).thenReturn(List.of(meter));
        when(gateway.listMeters(any(), any())).thenReturn(meterCollection);
        return meterCollection;
    }

    @Test
    void getCustomerUsageTotals_sumsUsagePerCustomerAcrossMeters() throws StripeException {
        mockMeterCatalogueWithId("mtr_001", "server_hours_large");

        final var customer = mock(Customer.class);
        when(customer.getId()).thenReturn("cus_001");
        final var customerCollection = mock(CustomerCollection.class);
        when(customerCollection.getData()).thenReturn(List.of(customer));
        when(customerCollection.getHasMore()).thenReturn(false);
        when(gateway.listCustomers(any(), any())).thenReturn(customerCollection);

        final var summary = mock(com.stripe.model.billing.MeterEventSummary.class);
        when(summary.getAggregatedValue()).thenReturn(new java.math.BigDecimal("12.5"));
        final var summaryCollection = mock(com.stripe.model.billing.MeterEventSummaryCollection.class);
        when(summaryCollection.getData()).thenReturn(List.of(summary));
        when(summaryCollection.getHasMore()).thenReturn(false);
        when(gateway.listMeterEventSummaries(eq("mtr_001"), any(), any())).thenReturn(summaryCollection);

        final var rollup = service.getCustomerUsageTotals(7);

        assertEquals(1, rollup.totals().size());
        final var total = rollup.totals().getFirst();
        assertEquals("cus_001", total.customerId());
        assertEquals(0, new java.math.BigDecimal("12.5").compareTo(total.total()));
        assertEquals(0, new java.math.BigDecimal("12.5").compareTo(total.byMeter().get("server_hours_large")));
        assertEquals(7, rollup.windowDays());
    }

    @Test
    void getCustomerUsageTotals_isCachedPerModeAndWindow() throws StripeException {
        mockMeterCatalogueWithId("mtr_001", "server_hours_large");

        final var customerCollection = mock(CustomerCollection.class);
        when(customerCollection.getData()).thenReturn(List.of());
        when(gateway.listCustomers(any(), any())).thenReturn(customerCollection);

        service.getCustomerUsageTotals(7);
        service.getCustomerUsageTotals(7); // cached
        service.getCustomerUsageTotals(30); // different window → recompute

        verify(gateway, times(2)).listCustomers(any(), any());
    }

    @Test
    void getCustomerUsageTotals_bypassCache_recomputes() throws StripeException {
        mockMeterCatalogueWithId("mtr_001", "server_hours_large");

        final var customerCollection = mock(CustomerCollection.class);
        when(customerCollection.getData()).thenReturn(List.of());
        when(gateway.listCustomers(any(), any())).thenReturn(customerCollection);

        service.getCustomerUsageTotals(7);
        service.getCustomerUsageTotals(7, true, StripeMode.PRODUCTION);

        verify(gateway, times(2)).listCustomers(any(), any());
    }

    @Test
    void getCustomerUsageTotals_failedMeterAggregate_totalUnknownNotZero() throws StripeException {
        mockMeterCatalogueWithId("mtr_001", "server_hours_large");

        final var customer = mock(Customer.class);
        when(customer.getId()).thenReturn("cus_001");
        final var customerCollection = mock(CustomerCollection.class);
        when(customerCollection.getData()).thenReturn(List.of(customer));
        when(customerCollection.getHasMore()).thenReturn(false);
        when(gateway.listCustomers(any(), any())).thenReturn(customerCollection);

        when(gateway.listMeterEventSummaries(any(), any(), any())).thenThrow(mock(StripeException.class));

        final var rollup = service.getCustomerUsageTotals(7);

        assertEquals(1, rollup.totals().size());
        assertNull(rollup.totals().getFirst().total());
        assertTrue(rollup.totals().getFirst().byMeter().isEmpty());
    }

    // --- listCharges / getUpcomingInvoice / listPaymentIntents ---

    @Test
    void listCharges_mapsSummariesCorrectly() throws StripeException {
        final var charge = mock(Charge.class);
        when(charge.getId()).thenReturn("ch_001");
        when(charge.getPaymentIntent()).thenReturn("pi_001");
        when(charge.getAmount()).thenReturn(1500L);
        when(charge.getAmountRefunded()).thenReturn(500L);
        when(charge.getCurrency()).thenReturn("usd");
        when(charge.getStatus()).thenReturn("succeeded");
        when(charge.getDescription()).thenReturn("Gem pack");
        when(charge.getReceiptUrl()).thenReturn("https://pay.stripe.com/receipts/1");
        when(charge.getRefunded()).thenReturn(false);
        when(charge.getCreated()).thenReturn(1700000000L);
        final var collection = mock(ChargeCollection.class);
        when(collection.getData()).thenReturn(List.of(charge));
        when(gateway.listCharges(any(), any())).thenReturn(collection);

        final var result = service.listCharges("cus_test", 10, null);

        assertEquals(1, result.size());
        final var summary = result.getFirst();
        assertEquals("ch_001", summary.id());
        assertEquals("pi_001", summary.paymentIntentId());
        assertEquals(1500L, summary.amount());
        assertEquals(500L, summary.refundedAmount());
        assertEquals("succeeded", summary.status());
        assertEquals("https://pay.stripe.com/receipts/1", summary.receiptUrl());
        assertFalse(summary.refunded());
        assertEquals(Instant.ofEpochSecond(1700000000L).toString(), summary.created());

        verify(gateway).listCharges(argThat(p ->
                "cus_test".equals(p.getCustomer()) && p.getLimit() == 10L), any());
    }

    @Test
    void listCharges_fullyRefunded_flagSet() throws StripeException {
        final var charge = mock(Charge.class);
        when(charge.getId()).thenReturn("ch_002");
        when(charge.getRefunded()).thenReturn(true);
        final var collection = mock(ChargeCollection.class);
        when(collection.getData()).thenReturn(List.of(charge));
        when(gateway.listCharges(any(), any())).thenReturn(collection);

        assertTrue(service.listCharges("cus_test", 10, null).getFirst().refunded());
    }

    @Test
    void getUpcomingInvoice_mapsTotalAndLines() throws StripeException {
        final var line = mock(com.stripe.model.InvoiceLineItem.class);
        when(line.getDescription()).thenReturn("1 × API Requests (at $0.01 / request)");
        when(line.getAmount()).thenReturn(1250L);
        when(line.getQuantity()).thenReturn(1250L);
        when(line.getParent()).thenReturn(null);
        final var lineCollection = mock(com.stripe.model.InvoiceLineItemCollection.class);
        when(lineCollection.getData()).thenReturn(List.of(line));
        final var invoice = mock(Invoice.class);
        when(invoice.getLines()).thenReturn(lineCollection);
        when(invoice.getTotal()).thenReturn(1250L);
        when(invoice.getCurrency()).thenReturn("usd");
        when(invoice.getPeriodStart()).thenReturn(1700000000L);
        when(invoice.getPeriodEnd()).thenReturn(1700086400L);
        when(gateway.previewInvoice(any(), any())).thenReturn(invoice);

        final var result = service.getUpcomingInvoice("cus_test");

        assertTrue(result.isPresent());
        assertEquals(1250L, result.get().total());
        assertEquals("usd", result.get().currency());
        assertEquals(1, result.get().lines().size());
        assertEquals(1250L, result.get().lines().getFirst().quantity());
        assertEquals("invoiceitem", result.get().lines().getFirst().type());
        verify(gateway).previewInvoice(argThat(p -> "cus_test".equals(p.getCustomer())), any());
    }

    @Test
    void getUpcomingInvoice_404_returnsEmpty() throws StripeException {
        final var e = mock(InvalidRequestException.class);
        when(e.getStatusCode()).thenReturn(404);
        when(gateway.previewInvoice(any(), any())).thenThrow(e);

        assertTrue(service.getUpcomingInvoice("cus_test").isEmpty());
    }

    @Test
    void getUpcomingInvoice_otherInvalidRequest_wrapsAsBadRequest() throws StripeException {
        final var e = mock(InvalidRequestException.class);
        when(e.getStatusCode()).thenReturn(400);
        when(gateway.previewInvoice(any(), any())).thenThrow(e);

        assertThrows(BadRequestException.class, () -> service.getUpcomingInvoice("cus_test"));
    }

    @Test
    void listPaymentIntents_mapsSummariesCorrectly() throws StripeException {
        final var intent = mock(PaymentIntent.class);
        when(intent.getId()).thenReturn("pi_002");
        when(intent.getAmount()).thenReturn(2500L);
        when(intent.getCurrency()).thenReturn("usd");
        when(intent.getStatus()).thenReturn("requires_payment_method");
        when(intent.getDescription()).thenReturn("Gem pack");
        when(intent.getCreated()).thenReturn(1700000000L);
        final var collection = mock(PaymentIntentCollection.class);
        when(collection.getData()).thenReturn(List.of(intent));
        when(gateway.listPaymentIntents(any(), any())).thenReturn(collection);

        final var result = service.listPaymentIntents("cus_test", 10, null);

        assertEquals(1, result.size());
        final var summary = result.getFirst();
        assertEquals("pi_002", summary.id());
        assertEquals("requires_payment_method", summary.status());
        assertEquals(2500L, summary.amount());

        verify(gateway).listPaymentIntents(argThat(p ->
                "cus_test".equals(p.getCustomer()) && p.getLimit() == 10L), any());
    }

    // --- listMeterUsage ---
    private com.stripe.model.billing.MeterCollection mockMeterCatalogue() throws StripeException {
        final var meter = mock(com.stripe.model.billing.Meter.class);
        when(meter.getEventName()).thenReturn("api_requests");
        when(meter.getId()).thenReturn("mtr_001");
        final var meterCollection = mock(com.stripe.model.billing.MeterCollection.class);
        when(meterCollection.getData()).thenReturn(List.of(meter));
        when(gateway.listMeters(any(), any())).thenReturn(meterCollection);
        return meterCollection;
    }

    @Test
    void listMeterUsage_mapsSummariesCorrectly() throws StripeException {
        mockMeterCatalogue();

        final var summary = mock(com.stripe.model.billing.MeterEventSummary.class);
        when(summary.getId()).thenReturn("mtrusg_001");
        when(summary.getMeter()).thenReturn("mtr_001");
        when(summary.getAggregatedValue()).thenReturn(new java.math.BigDecimal("42.5"));
        when(summary.getStartTime()).thenReturn(1700000000L);
        when(summary.getEndTime()).thenReturn(1700003600L);
        final var collection = mock(com.stripe.model.billing.MeterEventSummaryCollection.class);
        when(collection.getData()).thenReturn(List.of(summary));
        when(collection.getHasMore()).thenReturn(false);
        when(gateway.listMeterEventSummaries(eq("mtr_001"), any(), any())).thenReturn(collection);

        final var result = service.listMeterUsage("api_requests", "cus_test", null, null, null);

        assertEquals(1, result.size());
        final var usage = result.getFirst();
        assertEquals("mtrusg_001", usage.id());
        assertEquals("mtr_001", usage.meterId());
        assertEquals("api_requests", usage.eventName());
        assertEquals(new java.math.BigDecimal("42.5"), usage.aggregatedValue());
        assertEquals(Instant.ofEpochSecond(1700000000L).toString(), usage.startTime());
        assertEquals(Instant.ofEpochSecond(1700003600L).toString(), usage.endTime());
    }

    @Test
    void listMeterUsage_passesCustomerAndDefaultWindowToGateway() throws StripeException {
        mockMeterCatalogue();

        final var collection = mock(com.stripe.model.billing.MeterEventSummaryCollection.class);
        when(collection.getData()).thenReturn(List.of());
        when(gateway.listMeterEventSummaries(any(), any(), any())).thenReturn(collection);

        service.listMeterUsage("api_requests", "cus_test", null, null, null);

        verify(gateway).listMeterEventSummaries(eq("mtr_001"), argThat(p ->
                "cus_test".equals(p.getCustomer())
                        && p.getStartTime() != null && p.getEndTime() != null
                        && p.getEndTime() - p.getStartTime() <= 24 * 3600
                        && p.getEndTime() % 60 == 0 && p.getStartTime() % 60 == 0
                        && p.getValueGroupingWindow() == null
        ), any());
    }

    @Test
    void listMeterUsage_explicitRangeAndHourWindow_passedThroughAligned() throws StripeException {
        mockMeterCatalogue();

        final var collection = mock(com.stripe.model.billing.MeterEventSummaryCollection.class);
        when(collection.getData()).thenReturn(List.of());
        when(gateway.listMeterEventSummaries(any(), any(), any())).thenReturn(collection);

        final var start = Instant.parse("2026-11-15T06:30:00Z");
        final var end = Instant.parse("2026-11-15T18:45:13Z");
        service.listMeterUsage("api_requests", "cus_test", start, end, "hour");

        verify(gateway).listMeterEventSummaries(eq("mtr_001"), argThat(p ->
                p.getStartTime() == start.truncatedTo(java.time.temporal.ChronoUnit.HOURS).getEpochSecond()
                        && p.getEndTime() == end.truncatedTo(java.time.temporal.ChronoUnit.HOURS).getEpochSecond()
                        && p.getValueGroupingWindow() == com.stripe.param.billing.MeterEventSummaryListParams.ValueGroupingWindow.HOUR
        ), any());
    }

    @Test
    void listMeterUsage_hasMore_pagesUntilExhausted() throws StripeException {
        mockMeterCatalogue();

        final var summaryA = mock(com.stripe.model.billing.MeterEventSummary.class);
        when(summaryA.getId()).thenReturn("mtrusg_a");
        when(summaryA.getMeter()).thenReturn("mtr_001");
        when(summaryA.getAggregatedValue()).thenReturn(java.math.BigDecimal.ONE);
        when(summaryA.getStartTime()).thenReturn(1700000000L);
        when(summaryA.getEndTime()).thenReturn(1700003600L);

        final var summaryB = mock(com.stripe.model.billing.MeterEventSummary.class);
        when(summaryB.getId()).thenReturn("mtrusg_b");
        when(summaryB.getMeter()).thenReturn("mtr_001");
        when(summaryB.getAggregatedValue()).thenReturn(java.math.BigDecimal.TWO);
        when(summaryB.getStartTime()).thenReturn(1700003600L);
        when(summaryB.getEndTime()).thenReturn(1700007200L);

        final var page1 = mock(com.stripe.model.billing.MeterEventSummaryCollection.class);
        when(page1.getData()).thenReturn(List.of(summaryA));
        when(page1.getHasMore()).thenReturn(true);
        final var page2 = mock(com.stripe.model.billing.MeterEventSummaryCollection.class);
        when(page2.getData()).thenReturn(List.of(summaryB));
        when(page2.getHasMore()).thenReturn(false);

        when(gateway.listMeterEventSummaries(eq("mtr_001"), any(), any()))
                .thenReturn(page1)
                .thenReturn(page2);

        final var result = service.listMeterUsage("api_requests", "cus_test", null, null, "hour");

        assertEquals(2, result.size());
        verify(gateway, times(2)).listMeterEventSummaries(any(), any(), any());
    }

    @Test
    void listMeterUsage_unknownEventName_throwsNoSuchMeterWithoutCallingSummaries() throws StripeException {
        final var meterCollection = mock(com.stripe.model.billing.MeterCollection.class);
        when(meterCollection.getData()).thenReturn(List.of());
        when(gateway.listMeters(any(), any())).thenReturn(meterCollection);

        assertThrows(NoSuchMeterException.class,
                () -> service.listMeterUsage("unknown_event", "cus_test", null, null, null));
        verify(gateway, never()).listMeterEventSummaries(any(), any(), any());
    }

    @Test
    void listMeterUsage_blankCustomerId_rejectedBeforeAnyNetworkCall() throws StripeException {
        assertThrows(BadRequestException.class,
                () -> service.listMeterUsage("api_requests", " ", null, null, null));
        verifyNoInteractions(gateway);
    }

    @Test
    void listMeterUsage_blankEventName_rejectedBeforeAnyNetworkCall() {
        assertThrows(BadRequestException.class,
                () -> service.listMeterUsage(" ", "cus_test", null, null, null));
    }

    @Test
    void listMeterUsage_invalidWindow_rejected() {
        assertThrows(BadRequestException.class,
                () -> service.listMeterUsage("api_requests", "cus_test", null, null, "week"));
    }

    @Test
    void listMeterUsage_startAfterEnd_rejected() {
        final var start = Instant.parse("2026-11-15T00:00:00Z");
        assertThrows(BadRequestException.class,
                () -> service.listMeterUsage("api_requests", "cus_test", start, start, null));
    }

    // --- listCustomers ---

    @Test
    void listCustomers_mapsSummariesCorrectly() throws StripeException {
        final var customer = mock(Customer.class);
        when(customer.getId()).thenReturn("cus_001");
        when(customer.getName()).thenReturn("Acme");
        when(customer.getEmail()).thenReturn("billing@acme.test");
        when(customer.getMetadata()).thenReturn(java.util.Map.of("orgId", "org-1"));
        when(customer.getCreated()).thenReturn(1700000000L);
        final var collection = mock(CustomerCollection.class);
        when(collection.getData()).thenReturn(List.of(customer));
        when(collection.getHasMore()).thenReturn(true);
        when(gateway.listCustomers(any(), any())).thenReturn(collection);

        final var response = service.listCustomers(100, null);

        assertEquals(1, response.customers().size());
        assertTrue(response.hasMore());
        assertEquals("cus_001", response.nextCursor());
        final var summary = response.customers().getFirst();
        assertEquals("cus_001", summary.id());
        assertEquals("Acme", summary.name());
        assertEquals("billing@acme.test", summary.email());
        assertEquals(java.util.Map.of("orgId", "org-1"), summary.metadata());
        assertEquals(Instant.ofEpochSecond(1700000000L).toString(), summary.created());

        verify(gateway).listCustomers(argThat(p -> p.getLimit() == 100L), any());
    }

    @Test
    void listCustomers_passesStartingAfterCursor() throws StripeException {
        final var collection = mock(CustomerCollection.class);
        when(collection.getData()).thenReturn(List.of());
        when(gateway.listCustomers(any(), any())).thenReturn(collection);

        service.listCustomers(50, "cus_previous");

        verify(gateway).listCustomers(argThat(p ->
                p.getLimit() == 50L && "cus_previous".equals(p.getStartingAfter())), any());
    }

    @Test
    void listCustomers_nullMetadata_becomesEmptyMap() throws StripeException {
        final var customer = mock(Customer.class);
        when(customer.getId()).thenReturn("cus_002");
        when(customer.getMetadata()).thenReturn(null);
        when(customer.getCreated()).thenReturn(null);
        final var collection = mock(CustomerCollection.class);
        when(collection.getData()).thenReturn(List.of(customer));
        when(gateway.listCustomers(any(), any())).thenReturn(collection);

        final var response = service.listCustomers(100, null);

        assertTrue(response.customers().getFirst().metadata().isEmpty());
        assertNull(response.customers().getFirst().created());
        assertFalse(response.hasMore());
        assertEquals("cus_002", response.nextCursor());
    }

    // --- recordMeterEvent hardening: structured error detection ---

    @Test
    void recordMeterEvent_structuredErrorMessage_stillThrowsNoSuchMeter() throws StripeException {
        final var e = mock(StripeException.class);
        final var stripeError = mock(com.stripe.model.StripeError.class);
        when(e.getStripeError()).thenReturn(stripeError);
        when(stripeError.getMessage()).thenReturn("No active meter found for event name api_requests.");
        when(e.getMessage()).thenReturn(null); // top-level message deliberately unhelpful
        when(gateway.createMeterEvent(any(), any(), any())).thenThrow(e);

        final var thrown = assertThrows(NoSuchMeterException.class,
                () -> service.recordMeterEvent("cus_test", "api_requests", java.math.BigDecimal.ONE, "idem-key"));
        assertTrue(thrown.getMessage().contains("api_requests"));
    }

}

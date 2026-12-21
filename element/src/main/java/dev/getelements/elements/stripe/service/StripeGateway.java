package dev.getelements.elements.stripe.service;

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
import com.stripe.model.PaymentMethodCollection;
import com.stripe.model.Price;
import com.stripe.model.PriceCollection;
import com.stripe.model.Product;
import com.stripe.model.ProductCollection;
import com.stripe.model.SetupIntent;
import com.stripe.model.Subscription;
import com.stripe.model.SubscriptionCollection;
import com.stripe.model.billing.MeterCollection;
import com.stripe.model.billing.MeterEvent;
import com.stripe.model.billing.MeterEventSummaryCollection;
import com.stripe.model.billingportal.Session;
import com.stripe.param.ChargeListParams;
import com.stripe.param.CustomerCreateParams;
import com.stripe.param.CustomerListParams;
import com.stripe.param.CustomerListPaymentMethodsParams;
import com.stripe.param.CustomerSearchParams;
import com.stripe.param.CustomerUpdateParams;
import com.stripe.param.InvoiceCreatePreviewParams;
import com.stripe.param.InvoiceListParams;
import com.stripe.param.InvoiceRetrieveParams;
import com.stripe.param.PaymentIntentListParams;
import com.stripe.param.PaymentIntentCreateParams;
import com.stripe.param.PriceListParams;
import com.stripe.param.ProductListParams;
import com.stripe.param.SetupIntentCreateParams;
import com.stripe.param.SubscriptionCreateParams;
import com.stripe.param.SubscriptionUpdateParams;
import com.stripe.param.SubscriptionListParams;
import com.stripe.param.billing.MeterEventCreateParams;
import com.stripe.param.billing.MeterEventSummaryListParams;
import com.stripe.param.billing.MeterListParams;
import com.stripe.param.billingportal.SessionCreateParams;
import dev.getelements.elements.stripe.model.StripeMode;

/**
 * Boundary to the Stripe SDK. Purely internal to this module — {@link StripeServiceImpl} is the
 * only caller — so every method simply requires an explicit {@link StripeMode} rather than
 * carrying a legacy no-mode overload; mode resolution for "no mode specified" callers happens
 * once, in {@link StripeService}, before it ever reaches this interface.
 */
public interface StripeGateway {

    Customer createCustomer(CustomerCreateParams params, StripeMode mode) throws StripeException;

    Customer updateCustomer(String customerId, CustomerUpdateParams params, StripeMode mode) throws StripeException;

    SetupIntent createSetupIntent(SetupIntentCreateParams params, StripeMode mode) throws StripeException;

    PaymentMethodCollection listPaymentMethods(String customerId, CustomerListPaymentMethodsParams params, StripeMode mode) throws StripeException;

    PaymentIntent createPaymentIntent(PaymentIntentCreateParams params, String idempotencyKey, StripeMode mode) throws StripeException;

    Subscription retrieveSubscription(String subscriptionId, StripeMode mode) throws StripeException;

    SubscriptionCollection listSubscriptions(SubscriptionListParams params, StripeMode mode) throws StripeException;

    Subscription createSubscription(SubscriptionCreateParams params, String idempotencyKey, StripeMode mode) throws StripeException;

    Subscription updateSubscription(String subscriptionId, SubscriptionUpdateParams params, String idempotencyKey, StripeMode mode) throws StripeException;

    Subscription cancelSubscription(String subscriptionId, StripeMode mode) throws StripeException;

    Session createBillingPortalSession(SessionCreateParams params, StripeMode mode) throws StripeException;

    MeterEvent createMeterEvent(MeterEventCreateParams params, String idempotencyKey, StripeMode mode) throws StripeException;

    ProductCollection listProducts(ProductListParams params, StripeMode mode) throws StripeException;

    PriceCollection listPrices(PriceListParams params, StripeMode mode) throws StripeException;

    Price retrievePrice(String priceId, StripeMode mode) throws StripeException;

    Product retrieveProduct(String productId, StripeMode mode) throws StripeException;

    MeterCollection listMeters(MeterListParams params, StripeMode mode) throws StripeException;

    MeterEventSummaryCollection listMeterEventSummaries(String meterId, MeterEventSummaryListParams params, StripeMode mode) throws StripeException;

    CustomerSearchResult searchCustomers(CustomerSearchParams params, StripeMode mode) throws StripeException;

    CustomerCollection listCustomers(CustomerListParams params, StripeMode mode) throws StripeException;

    ChargeCollection listCharges(ChargeListParams params, StripeMode mode) throws StripeException;

    Invoice previewInvoice(InvoiceCreatePreviewParams params, StripeMode mode) throws StripeException;

    Invoice retrieveInvoice(String invoiceId, InvoiceRetrieveParams params, StripeMode mode) throws StripeException;

    PaymentIntentCollection listPaymentIntents(PaymentIntentListParams params, StripeMode mode) throws StripeException;

    InvoiceCollection listInvoices(InvoiceListParams params, StripeMode mode) throws StripeException;

    com.stripe.model.checkout.Session createCheckoutSession(
            com.stripe.param.checkout.SessionCreateParams params,
            String idempotencyKey,
            StripeMode mode) throws StripeException;

}

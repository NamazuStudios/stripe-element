# AGENTS.md - Stripe Element

This project is the **Stripe Element** for Namazu Elements — metered billing, subscriptions,
Customer Portal, and webhook handling on top of one or two Stripe accounts (production + sandbox
"modes"). The sections below are the generic Namazu Elements patterns; the
**[Stripe Element Integration Notes](#stripe-element-integration-notes-for-consuming-elements)**
section is what other Elements must know *before* building on this one.

## Project Structure

```
element-example/
├── api/          # Exported interfaces (other Elements depend on this)
├── element/      # Implementation module - builds the .elm archive
├── debug/        # Local development runner (not deployed)
└── services-dev/ # Docker services (MongoDB) for local dev
```

**Module roles:**
- `api` - Pure interfaces + DTOs exported to other Elements via a classified JAR
- `element` - REST endpoints, services, Guice modules; compiles to `.elm` archive
- `debug` - Local Elements runtime harness; never deployed

## Build & Run

```bash
# Build everything
mvn install

# Start local MongoDB (required for local testing)
docker compose -f services-dev/docker-compose.yml up -d

# Run locally (from project root)
mvn -pl debug exec:java
```

## Key Patterns

### Element Declaration (`package-info.java`)
Every Element package must have a `package-info.java`:
```java
@ElementDefinition(recursive = true)
@GuiceElementModule(MyGameModule.class)
@ElementDependency("dev.getelements.elements.sdk.dao")
@ElementDependency("dev.getelements.elements.sdk.service")
package com.mystudio.mygame;
```

### REST Endpoints (Jakarta RS)
- Annotate endpoint class with `@Path`
- Register all endpoint classes in a `Application` subclass annotated with `@ElementServiceImplementation` + `@ElementServiceExport(Application.class)`
- Services are **not** injected via `@Inject` in JAX-RS endpoints (the container instantiates them, not Guice). Use the service locator instead:

```java
private final Element element = ElementSupplier.getElementLocal(MyEndpoint.class).get();
private final MyService svc = element.getServiceLocator().getInstance(MyService.class);
```

### Guice Module Pattern
Use `PrivateModule` to isolate bindings; expose only what other Elements need:
```java
public class MyModule extends PrivateModule {
    @Override
    protected void configure() {
        bind(MyService.class).to(MyServiceImpl.class);
        expose(MyService.class);
    }
}
```
SDK services (`UserService`, DAOs) are available for `@Inject` because of the `@ElementDependency` declarations in `package-info.java`.

### Service Export (api module)
```java
@ElementServiceExport
public interface MyService { ... }
```
Combined with Guice `expose()`, other Elements can call `serviceLocator.getInstance(MyService.class)`.

### Authentication
- Enable auth filter: `@ElementDefaultAttribute("true")` for `dev.getelements.elements.auth.enabled`
- Mark authenticated endpoints: `@SecurityRequirement(name = AuthSchemes.SESSION_SECRET)`
- Check user level: `User.Level.UNPRIVILEGED` is the sentinel for unauthenticated/guest

### WebSocket
- Annotate class with `@ServerEndpoint("/path")` - auto-discovered
- Use `@OnOpen`, `@OnMessage`, `@OnClose`, `@OnError`
- Get services via `ElementSupplier.getElementLocal()` (same as REST)
- No `Application` subclass needed; `package-info.java` only needs `@ElementDefinition`

## Database Access (Morphia)

For database access, see **[MORPHIA.md](MORPHIA.md)**. It covers `Transaction`, `Datastore`, DAO injection, `@ElementTypeRequest` for classloader visibility, and retry behaviour.

> **Note:** If you are using Morphia directly (custom queries, `@Entity` classes, `Datastore` injection), refer to [MORPHIA.md](MORPHIA.md) before writing any database code.

## Maven Dependency Scopes
- `sdk`, `sdk-local`: `provided` - supplied by the runtime
- `api` module (your own): `provided` in the `element` module
- `sdk-spi` + `sdk-spi-guice`: **bundled** (not provided) - must ship inside the `.elm`
- Use `sdk-logback` (not plain logback) to avoid classpath conflicts at runtime

## Key SDK Types
| Type | Purpose |
|------|---------|
| `ElementSupplier.getElementLocal(Class<?>)` | Get the Element from its own classpath |
| `Element.getServiceLocator()` | Access Guice-managed services |
| `ServiceLocator.getInstance(Class<T>)` | Get an injected instance (throws if missing) |
| `ServiceLocator.findInstance(Class<T>)` | Returns `Optional<Supplier<T>>` |
| `ElementScope` / `element.withScope()` | Thread-local scope with mutable attributes |
| `Element.publish(Event)` | Broadcast events to other Elements |
| `User.Level.UNPRIVILEGED` | Sentinel for unauthenticated/guest users |
| `AuthSchemes.SESSION_SECRET` | Header name for session auth (`"session_secret"`) |

## Stripe Element Integration Notes (for consuming Elements)

Everything here was learned integrating this element into `namazu-cloud-element` (metered billing
for cloud instances — issues #674/#672/#676 there). Read this before building a consumer; most of
these failure modes are **silent**.

### Consuming the service
- The `api` module is `provided` scope in your `element` module; declare the element dependency
  (`@ElementDependency`) in your `package-info.java`, then
  `element.getServiceLocator().getInstance(StripeService.class)`.
- **Every service method has a mode-aware overload.** `StripeMode.PRODUCTION` and
  `StripeMode.SANDBOX` are two separate Stripe accounts with separate keys. In any code that runs
  in a per-account context (webhook dispatch, per-org billing), resolve the mode ONCE and pass the
  mode-aware variant everywhere — see the threading gotcha below.

### The Stripe catalog is built by hand — nothing provisions it for you
- Metered billing needs, per billable unit: a **meter** (`mtr_...`), a **product**, and a **price**
  on that product — created in the Stripe dashboard (meters are dashboard-only). There is no
  catalog bootstrap; the consuming element's config just names price IDs.
- **Missing meter:** posting an event name with no dashboard meter fails with
  `No active meter found for event name "X"` — the reconciler logs ONE actionable WARN and retries
  the batch forever. Create the meter with the exact event name.
- **Sub-century prices:** `unit_amount` rejects values below 1; use `unit_amount_decimal`
  (e.g. `0.05` = $0.05 per unit) — the established pattern for GB-hour-class rates.
- **Plan subscriptions are provisioned by the consumer, not the dashboard.** For an org-level
  metered plan, the consuming element creates ONE subscription with one item per priced meter
  (`createSubscription` with the full price-ID list; `updateSubscriptionItems` to reconcile).
- **A price on an ARCHIVED product kills the whole create.** `createSubscription` with any item
  whose product is archived is rejected wholesale ("The product `prod_...` containing `price_...`
  is archived") — if the consumer retries per pass, every org fails forever, silently. Keep armed
  price lists to prices on active products, and validate at arm time (namazu-cloud-element#676).

### Default payment method: attaching a card is NOT enough
- `createSubscription` requires `invoice_settings.default_payment_method`. A confirmed SetupIntent
  attaches the card but does **not** set the default — the Customer Portal sets it automatically.
- Since element 1.0.14, the `setup_intent.succeeded` webhook sets the default PM itself
  (best-effort: failures are logged, never fail the dispatch). **1.0.14 shipped a mode bug** —
  use 1.0.15+ (see threading below). Consumers on older versions must set the default themselves
  or subscription creation fails with "no payment method on file" while the readiness flag says
  the opposite.

### Webhook wiring (dual-account)
- Create **one dashboard webhook endpoint per Stripe account**, pointing at the **mode-scoped
  route**: `.../stripe/webhook/production` and `.../stripe/webhook/sandbox`. The unscoped
  `/stripe/webhook` route serves the default mode only — don't wire it for dual-account setups.
- Subscribe the endpoint to all handled events: `checkout.session.completed`,
  `customer.updated`, `customer.source/card/bank_account.updated`,
  `customer.subscription.created/updated/deleted/paused/trial_will_end`,
  `invoice.payment_failed`, `invoice.payment_succeeded`,
  `payment_intent.succeeded/canceled/payment_failed`,
  `payment_method.attached/detached/updated`, `setup_intent.succeeded`.
- Each endpoint's signing secret (`whsec_...`) goes into that mode's config
  (`StripeConfigService.getConfig(mode)`). Verify against the event log:
  `GET /element/stripe/api/stripe/events` lists the most recently received webhooks.

### Event dispatch gotchas (the silent ones — namazu-cloud-element#674)
- **Publish through the element-scoped registry.** A REST endpoint must publish events via
  `ElementRegistrySupplier.getElementLocal(...).get()` — a private bus/field inside the endpoint
  works within the element and reaches NO consumer, with zero errors anywhere. This cost days to
  find.
- **Consumers register via `@ElementService(...)` in `package-info.java`**, not Guice
  bind/expose — the registry scans element service declarations; bare Guice bindings are
  invisible to `findInstance` scans.
- **Thread the route's mode through the dispatch.** Resolve the mode once (the
  `/webhook/{mode}` path param, or `resolveDefaultMode()` on the unscoped route) and pass it into
  every mode-aware call inside the dispatch. The no-mode default methods resolve
  `resolveDefaultMode()` — with both accounts configured, a sandbox-route handler that calls them
  hits the PRODUCTION account (`customer_not_found`), and best-effort catches swallow it (that
  exact bug shipped in 1.0.14; fixed in 1.0.15).
- **Best-effort pattern for side effects in the dispatch:** catch, log an actionable error naming
  the entity, and never fail the webhook response — failing it makes Stripe retry and the typed
  event still must not double-dispatch.
- `ElementEventConsumerRecord.isDirectDispatch` matches Event **subtypes** — consumers registered
  for a base event type receive its subtypes too.

### Test-mode realities and verification recipes
- Sandbox account: REAL cards decline at SetupIntent confirm ("real card while testing"); probe
  with test tokens (`pm_card_visa`). Production: test cards decline; only real cards.
- Invoice preview: `POST /v1/invoices/create_preview` with `customer` + `subscription` — metered
  usage shows as line items with quantity (the `GET /v1/invoices/upcoming` endpoint is deprecated
  and rejected).
- Account health: `/v1/accounts/self` (`charges_enabled`, `payouts_enabled`, capabilities —
  e.g. `cartes_bancaires: pending` is the benign default for non-French accounts; co-badged cards
  still process over Visa/MC).
- Local harness: the element resolves elm artifacts from the Maven repo — pin the released
  version you're testing against in the consumer's debug runner.

## Static & UI Content

- **`element/src/main/static/`** - static files served at `/app/static/{prefix}/`
- **`element/src/main/ui/`** - UI plugin files served at `/app/ui/{prefix}/`

The Maven build (antrun `elm-stage-static-content`) copies both directories into the `.elm` archive automatically. No extra configuration is needed to serve files - just place them in the right source directory.

### Controlling Static Serving with Attributes

The `StaticRuleEngine` reads the following keys from the Element's attributes (namespace is `static` or `ui` depending on the tree):

| Attribute key | Purpose | Default |
|---------------|---------|---------|
| `dev.getelements.static.index` | File served at the context root | `index.html` |
| `dev.getelements.static.rule.<name>.regex` | Regex rule matching file paths | - |
| `dev.getelements.static.rule.<name>.header.<Header>.value` | Response header template for matched files | - |
| `dev.getelements.static.error.<code>` | File served for HTTP error code (e.g. `404`) | - |
| `dev.getelements.ui.index` | Same as above for the `ui` tree | `index.html` |
| `dev.getelements.ui.rule.<name>.regex` | Same as above for the `ui` tree | - |
| `dev.getelements.ui.rule.<name>.header.<Header>.value` | Same as above for the `ui` tree | - |
| `dev.getelements.ui.error.<code>` | Same as above for the `ui` tree | - |
| `dev.getelements.element.static.uri` | Override the full serve URI for standard content | `/app/static/{prefix}` |
| `dev.getelements.element.ui.uri` | Override the full serve URI for UI content | `/app/ui/{prefix}` |

Header value templates support: `$filename`, `$path`, `$[0]` (full match), `$[N]` (capture group N).

**Example** - add a `Cache-Control` header to all `.js` files and define a 404 page:
```properties
dev.getelements.static.rule.scripts.regex=.*\\.js
dev.getelements.static.rule.scripts.header.Cache-Control.value=public, max-age=31536000
dev.getelements.static.error.404=errors/404.html
```

### Embedding Attributes in the ELM

The loader reads `dev.getelements.element.attributes.properties` from the **element root** inside the `.elm` archive (same level as `api/`, `lib/`, `classpath/`, and the manifest).

Place your attributes file at:
```
element/src/main/elm/dev.getelements.element.attributes.properties
```

Then add an antrun copy step to `element/pom.xml` inside the `elm-stage-classpath` execution (or as its own execution in `prepare-package`) to stage it to the element root:

```xml
<copy todir="${elm.element.dir}" failonerror="false">
    <fileset dir="${basedir}/src/main/elm" erroronmissingdir="false" includes="**/*"/>
</copy>
```

This places the file at `<groupId>.<artifactId>/dev.getelements.element.attributes.properties` inside the ZIP, which is the path `DirectoryElementPathLoader` expects.

> `@ElementDefaultAttribute` on static fields in your Java classes provides defaults for any key - the attributes file overrides them at deploy time without recompiling.

## Custom APIs

Custom server-side logic is exposed via two Jakarta EE APIs:

- **REST APIs** - implemented with [Jakarta RESTful Web Services](https://jakarta.ee/specifications/restful-ws/4.0/) (Jakarta RS / JAX-RS)
- **WebSockets** - implemented with [Jakarta WebSocket](https://jakarta.ee/specifications/websocket/2.1/)

## Elements REST API (OpenAPI)

The full Elements platform REST API is available as an OpenAPI spec at:

```
http://localhost:8080/api/rest/openapi.json
```

> **Note:** If this URL returns 404 or is unreachable, the local Elements instance is not running. Run the debug script first (`mvn -pl debug exec:java`) to bring the instance online, then retry.

## Package Layout Convention
```
com.mystudio.mygame/
  ├── rest/           REST endpoints
  ├── service/        Business logic
  ├── model/          Request/response DTOs
  ├── guice/          Guice modules
  └── package-info.java
```

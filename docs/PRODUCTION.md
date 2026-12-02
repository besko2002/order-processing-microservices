# Production deployment (managed cloud)

This guide takes the stack from `docker compose` on a laptop to a public deployment on managed
cloud services (AWS, Google Cloud or Azure). Everything here is configuration: the code already
supports it. The local defaults stay as they are, so development is unchanged.

> **Free instead?** [DEPLOY-FREE.md](DEPLOY-FREE.md) runs the whole stack on one free server with a
> free subdomain and HTTPS, in Stripe test mode.

> **Real money.** Live payments are off unless you turn them on (`PAYMENT_STRIPE_LIVE_MODE=true`).
> Do the [launch checklist](#launch-checklist) first.

## 1. What runs where

```
Internet ──HTTPS──► Cloud load balancer (TLS certificate for your domain)
                        │
                        ▼
                    storefront (nginx: the web app + /api forwarding)      ← public
                        │  /api/**
                        ▼
                    api-gateway (JWT, rate limiting)                        ← private
                        │
      ┌──────────┬──────┴─────┬──────────────┬──────────────────┐
  auth-service order-service inventory-service payment-service notification-service   ← private
      │             │              │                │                 │
      └─────── managed PostgreSQL (5 databases) ─────┘                 └─► SMTP provider
                    managed Kafka · managed Redis (gateway only)
```

| Component | Managed service examples |
|---|---|
| Containers (7 images) | AWS ECS Fargate, Google Cloud Run / GKE, Azure Container Apps / AKS |
| PostgreSQL 16 | Amazon RDS, Cloud SQL, Azure Database for PostgreSQL |
| Kafka | Confluent Cloud, Amazon MSK (SCRAM auth), Aiven |
| Redis | ElastiCache, Memorystore, Azure Cache for Redis, Upstash |
| E-mail | Any SMTP provider: SendGrid, Amazon SES, Postmark, Brevo, Mailgun |
| Secrets | AWS Secrets Manager, Google Secret Manager, Azure Key Vault |

Only the load balancer is public. Every service and data store sits in a private network.
`/internal/**` on auth-service is never routed by the gateway; keep it that way.

## 2. Build the images

```sh
# The six Java services (one Dockerfile, MODULE picks the service)
for m in api-gateway auth-service order-service inventory-service payment-service notification-service; do
  docker build --build-arg MODULE=$m -t <registry>/order-processing/$m:<version> .
done

# The storefront. VITE_PAYMENTS_LIVE=true only together with PAYMENT_STRIPE_LIVE_MODE=true.
docker build --build-arg VITE_PAYMENTS_LIVE=false -t <registry>/order-processing/storefront:<version> storefront
```

Health checks: Java services `GET /actuator/health` on their port; storefront `GET /healthz` on 8080.

## 3. Create the databases

Managed PostgreSQL does not run the compose init script by itself. Run it once by hand, from a
machine inside the private network, with the administrator account. Strict mode stops it if any
password is missing, so no user is created with a local-development password:

```sh
export PGHOST=<db-host> PGPORT=5432 PGSSLMODE=require PGPASSWORD=<admin-password>
export POSTGRES_USER=<admin-user> POSTGRES_DB=postgres BOOTSTRAP_REQUIRE_PASSWORDS=true
export AUTH_DB_PASSWORD=... ORDER_DB_PASSWORD=... INVENTORY_DB_PASSWORD=... \
       PAYMENT_DB_PASSWORD=... NOTIFICATION_DB_PASSWORD=...
sh infra/postgres/init/01-create-databases.sh
```

Each service creates its own tables (Flyway) on first start. Turn on the provider's automated
backups with point-in-time recovery, and test a restore before launch.

## 4. Configuration

Store every secret in the secret manager and inject it as an environment variable. Generate random
values with `openssl rand -hex 32`. Never reuse a value from `.env.example`.

### Production mode (all six Java services)

Set `PRODUCTION_MODE=true` on every Java service. A service in production mode refuses to start
while any local-development default is still in effect, and the startup error lists every
setting that is left to fix. It checks, where the service has the setting:

- health details are not public (`MANAGEMENT_HEALTH_SHOW_DETAILS=never` or `when-authorized`)
- database password is not a `*_local_dev_only` default and `POSTGRES_SSL_MODE` is `require`,
  `verify-ca` or `verify-full`
- `KAFKA_SECURITY_PROTOCOL` is `SASL_SSL` or `SSL`
- auth-service: fixed JWT key pair, admin password changed and at least 12 characters
- api-gateway: no `localhost` in `GATEWAY_CORS_ORIGINS`, `REDIS_SSL=true`, `REDIS_PASSWORD` set,
  `GATEWAY_TRUSTED_PROXY_HOPS` at least 1, `MANAGEMENT_GATEWAY_ENDPOINT_ACCESS=none`
- payment-service: `STOREFRONT_BASE_URL` is a public `https://` address, `STRIPE_WEBHOOK_SECRET` set
- notification-service: `NOTIFICATION_RECIPIENT_MODE=account`, a real `MAIL_HOST`,
  `MAIL_SMTP_STARTTLS=true`

| Variable | Production value |
|---|---|
| `PRODUCTION_MODE` | `true` |
| `MANAGEMENT_HEALTH_SHOW_DETAILS` | `never` (or `when-authorized`) |

### Shared by the five services with a database

| Variable | Production value |
|---|---|
| `POSTGRES_HOST`, `POSTGRES_PORT` | your managed database |
| `POSTGRES_SSL_MODE` | `require` (or `verify-full` with the provider's CA installed) |
| `<SERVICE>_DB_PASSWORD` | the password you set in step 3 |
| `KAFKA_BOOTSTRAP_SERVERS` | your managed Kafka |
| `KAFKA_SECURITY_PROTOCOL` | `SASL_SSL` |
| `KAFKA_SASL_MECHANISM` | `PLAIN` (Confluent Cloud) or `SCRAM-SHA-512` (MSK, Aiven) |
| `KAFKA_SASL_JAAS_CONFIG` | e.g. `org.apache.kafka.common.security.plain.PlainLoginModule required username="<key>" password="<secret>";` |
| `AUTH_JWKS_URI` | `http://<auth-service internal address>:8081/.well-known/jwks.json` |
| `INVENTORY_BASE_URL` (order-service) | inventory-service's internal address, e.g. `http://inventory-service:8083` |
| `ORDER_BASE_URL` (inventory-service) | order-service's internal address, e.g. `http://order-service:8082` |
| `OTLP_TRACING_EXPORT_ENABLED` | `false` unless you run a tracing collector |

Create the Kafka topics before the first start if your provider disables automatic topic creation.
The topic names are in `common-events` (`Topics.java`).

### auth-service

| Variable | Production value |
|---|---|
| `AUTH_JWT_PRIVATE_KEY`, `AUTH_JWT_PUBLIC_KEY` | a fixed RSA pair (PEM). Without it every login breaks on restart. |
| `AUTH_ADMIN_EMAIL`, `AUTH_ADMIN_PASSWORD` | your admin account; never the default password |
| `AUTH_INTERNAL_TOKEN` | random, 32+ characters; same value in notification-service |

```sh
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out jwt-private.pem
openssl rsa -in jwt-private.pem -pubout -out jwt-public.pem
```

### api-gateway

| Variable | Production value |
|---|---|
| `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD` | your managed Redis |
| `REDIS_SSL` | `true` |
| `GATEWAY_TRUSTED_PROXY_HOPS` | `2` (load balancer + storefront nginx). Wrong values break rate limiting: too low puts every visitor in one bucket, too high lets clients fake their IP. |
| `GATEWAY_CORS_ORIGINS` | `https://<your-domain>` |
| `AUTH_SERVICE_URI`, `ORDER_SERVICE_URI`, `INVENTORY_SERVICE_URI`, `PAYMENT_SERVICE_URI`, `NOTIFICATION_SERVICE_URI` | the services' internal addresses |
| `MANAGEMENT_GATEWAY_ENDPOINT_ACCESS` | `none` |

### payment-service

| Variable | Production value |
|---|---|
| `PAYMENT_STRIPE_LIVE_MODE` | `true` only when you are ready to charge real cards |
| `STRIPE_SECRET_KEY` | `sk_live_...` in live mode (`sk_test_...` otherwise; a mismatch is refused) |
| `STRIPE_WEBHOOK_SECRET` | the `whsec_...` of the live webhook endpoint (below) |
| `STRIPE_CURRENCY` | your ISO currency, e.g. `EUR`, `USD` |
| `STOREFRONT_BASE_URL` | `https://<your-domain>` |
| `PAYMENT_PROVIDER` | leave empty (`simulated` is refused in live mode) |

In the Stripe dashboard (live mode), add a webhook endpoint
`https://<your-domain>/api/payments/stripe/webhook` with the events
`checkout.session.completed`, `checkout.session.expired`, `payment_intent.payment_failed` and
`charge.refunded`. Events from the wrong mode are rejected.

### notification-service

| Variable | Production value |
|---|---|
| `NOTIFICATION_RECIPIENT_MODE` | `account` (real customer addresses from auth-service) |
| `NOTIFICATION_AUTH_BASE_URL` | auth-service's internal address, e.g. `http://auth-service:8081` |
| `AUTH_INTERNAL_TOKEN` | the same value as auth-service |
| `NOTIFICATION_FROM` | e.g. `orders@<your-domain>`, verified with your provider |
| `MAIL_HOST`, `MAIL_PORT` | your provider, usually port `587` |
| `MAIL_USERNAME`, `MAIL_PASSWORD` | the provider's SMTP credentials |
| `MAIL_SMTP_AUTH`, `MAIL_SMTP_STARTTLS` | `true`, `true` |

The service refuses to start in `account` mode without the auth URL and a valid token. If
auth-service is unreachable, the e-mail is retried later rather than sent to a guessed address.

### storefront

| Variable | Production value |
|---|---|
| `GATEWAY_URL` | the gateway's internal address, e.g. `http://api-gateway:8080` (required) |
| build arg `VITE_PAYMENTS_LIVE` | `true` together with live payments |

## 5. Domain and HTTPS

1. Buy a domain and point it (DNS) at the load balancer.
2. Issue a certificate on the load balancer (AWS Certificate Manager, Google-managed
   certificates, Azure-managed certificates). Redirect HTTP to HTTPS.
3. Turn on HSTS at the load balancer (`Strict-Transport-Security: max-age=31536000`).
4. Replace every `https://<your-domain>` above.

## 6. Monitoring

- Every Java service exposes Prometheus metrics at `/actuator/prometheus`; the dashboards in
  `infra/grafana` work with Grafana Cloud or your provider's managed Prometheus.
- Alert at least on: any service unhealthy, 5xx rate on the gateway, Kafka consumer lag, messages
  in the dead-letter topics (`*.DLT`), database storage and CPU.
- Ship container logs to the provider's log service; every line carries a correlation id.

## Launch checklist

Code and configuration (this repository):

- [ ] `PRODUCTION_MODE=true` on all six Java services, and every one of them starts
- [ ] All secrets come from the secret manager; none from `.env.example`
- [ ] Fixed JWT key pair; admin password changed
- [ ] `POSTGRES_SSL_MODE=require`, `KAFKA_SECURITY_PROTOCOL=SASL_SSL`, `REDIS_SSL=true`
- [ ] `GATEWAY_TRUSTED_PROXY_HOPS` matches the real proxy chain
- [ ] `NOTIFICATION_RECIPIENT_MODE=account` with SMTP credentials; a test e-mail arrives
- [ ] Database backups on, restore tested
- [ ] A full test order in Stripe **test** mode on the production setup before switching to live
- [ ] Then: `PAYMENT_STRIPE_LIVE_MODE=true`, `sk_live_` key, live webhook secret, storefront built
      with `VITE_PAYMENTS_LIVE=true`; one small real purchase and refund

Outside this repository (you):

- [ ] Domain bought, DNS and certificate in place
- [ ] Stripe account activated (business details and identity verification) for live keys
- [ ] E-mail sender domain verified with the provider (SPF, DKIM, DMARC records)
- [ ] Privacy policy, terms of service and refund policy published on the site
- [ ] Card data never touches these servers (Stripe hosted checkout), so PCI scope is the
      smallest level (SAQ A), but you still complete it with Stripe

#!/bin/sh
# Creates .env.production for the single-host deployment (docs/DEPLOY-FREE.md) with fresh random
# secrets and a new JWT key pair. Run it once, on the server, from the project root:
#
#   sh infra/compose/generate-production-env.sh myshop.duckdns.org you@example.com
#
# It never overwrites an existing file (that would log everyone out and lock the databases out of
# their own passwords). The file is git-ignored; back it up somewhere private.
set -eu

SITE_ADDRESS="${1:-}"
ADMIN_EMAIL="${2:-}"
OUT="${OUT:-.env.production}"

if [ -z "$SITE_ADDRESS" ] || [ -z "$ADMIN_EMAIL" ]; then
    echo "usage: sh $0 <site-address, e.g. myshop.duckdns.org> <admin e-mail>" >&2
    exit 2
fi
case "$SITE_ADDRESS" in
    http://* | https://* | */*)
        echo "site address is a host name only, without http:// or a path: $SITE_ADDRESS" >&2
        exit 2
        ;;
esac
if [ -e "$OUT" ]; then
    echo "$OUT already exists; refusing to overwrite it (move it away first if you really mean to)" >&2
    exit 1
fi
command -v openssl >/dev/null 2>&1 || { echo "openssl is required" >&2; exit 1; }

secret() { openssl rand -hex 24; }

umask 077
KEY_DIR="$(mktemp -d)"
trap 'rm -rf "$KEY_DIR"' EXIT
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "$KEY_DIR/private.pem" 2>/dev/null
openssl rsa -in "$KEY_DIR/private.pem" -pubout -out "$KEY_DIR/public.pem" 2>/dev/null
ADMIN_PASSWORD="$(secret)"

cat > "$OUT" <<EOF
# Generated $(date -u +%Y-%m-%dT%H:%M:%SZ) by infra/compose/generate-production-env.sh.
# Secrets: keep this file private and backed up. Never commit it.

# ---- public address (no http://, no path)
SITE_ADDRESS=$SITE_ADDRESS

# ---- database passwords (used by PostgreSQL on first start AND by the services)
POSTGRES_SUPERUSER_PASSWORD=$(secret)
AUTH_DB_PASSWORD=$(secret)
ORDER_DB_PASSWORD=$(secret)
INVENTORY_DB_PASSWORD=$(secret)
PAYMENT_DB_PASSWORD=$(secret)
NOTIFICATION_DB_PASSWORD=$(secret)

REDIS_PASSWORD=$(secret)

# ---- administrator account (created on first start; log in with these)
AUTH_ADMIN_EMAIL=$ADMIN_EMAIL
AUTH_ADMIN_PASSWORD=$ADMIN_PASSWORD

# ---- auth-service <-> notification-service shared secret
AUTH_INTERNAL_TOKEN=$(openssl rand -hex 32)

# ---- JWT signing keys (never change them, or every signed-in user is logged out)
AUTH_JWT_KEY_ID=prod-$(date -u +%Y%m%d)
AUTH_JWT_PRIVATE_KEY="$(cat "$KEY_DIR/private.pem")"
AUTH_JWT_PUBLIC_KEY="$(cat "$KEY_DIR/public.pem")"

# ---- payments: Stripe TEST mode (free, no business verification). Fill in both values from
# https://dashboard.stripe.com/test/apikeys and the webhook endpoint
# https://$SITE_ADDRESS/api/payments/stripe/webhook (see docs/DEPLOY-FREE.md).
STRIPE_SECRET_KEY=
STRIPE_WEBHOOK_SECRET=
STRIPE_CURRENCY=EUR
# No Stripe account at all? Use the built-in simulated provider instead (no real checkout page):
# PAYMENT_PROVIDER=simulated

# ---- e-mail: any SMTP provider, e.g. Brevo free plan (smtp-relay.brevo.com, port 587).
NOTIFICATION_FROM=
MAIL_HOST=
MAIL_USERNAME=
MAIL_PASSWORD=
# No e-mail provider? Switch e-mails off instead:
# NOTIFICATION_EMAIL_ENABLED=false

# ---- demo catalogue: a few sample products so the shop is not empty
INVENTORY_SEED_DEMO=true
EOF

echo "Wrote $OUT"
echo "Admin login: $ADMIN_EMAIL / $ADMIN_PASSWORD"
echo "Next: fill in the Stripe and e-mail lines in $OUT (or use the 'instead' options), then start."

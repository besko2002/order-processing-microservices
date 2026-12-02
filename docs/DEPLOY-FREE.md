# Free deployment (no domain to buy)

This puts the whole shop on the internet for **$0**: one free cloud server, a free subdomain, a free
HTTPS certificate, Stripe in **test mode** and a free e-mail plan. Everything runs with the same
`docker compose` you use locally, plus one overlay file (`infra/compose/single-host.yml`).

```
Internet ──HTTPS──► Caddy (free Let's Encrypt certificate, ports 80/443)  ← the only open ports
                      │
                      ▼
                  storefront (nginx: web app + /api forwarding)
                      │ /api/**
                      ▼
                  api-gateway ──► auth · order · inventory · payment · notification
                      │
          PostgreSQL · Kafka · Redis   (private Docker network, never reachable from outside)
```

| What | Free option | Notes |
|---|---|---|
| Server | Oracle Cloud **Always Free** (Ampere A1: 4 CPU, 24 GB RAM) | The stack needs about 6–8 GB. Sign-up asks for a card to verify you; Always Free resources are not charged. |
| Address | **DuckDNS** (`myshop.duckdns.org`) or **sslip.io** (`<ip>.sslip.io`, no sign-up) | |
| HTTPS | Let's Encrypt, obtained and renewed automatically by Caddy | |
| Payments | Stripe **test mode** | Full checkout with test cards; no real money, no business verification. |
| E-mail | Brevo free plan (300 e-mails/day) | Or switch e-mail off. |

> **Real money needs more than this.** Stripe live mode requires a verified business and a proper
> website; keep this deployment in test mode (a demo / portfolio). `docs/PRODUCTION.md` covers a
> paid, managed setup for real sales.

Every Java service starts with `PRODUCTION_MODE=true` and `PRODUCTION_SINGLE_HOST=true`: if any
secret is missing or still a development default, the service refuses to start and its log lists
exactly what to fix (`docker compose ... logs auth-service`).

---

## 1. Create the server (Oracle Cloud)

1. Sign up at <https://www.oracle.com/cloud/free/> and pick a home region close to your visitors
   (it cannot be changed later).
2. **Compute → Instances → Create instance**
   - Image: **Ubuntu 24.04** (Canonical).
   - Shape: **Ampere → VM.Standard.A1.Flex**, **4 OCPUs, 24 GB memory** (the Always Free maximum).
   - Networking: keep "Assign a public IPv4 address".
   - SSH keys: upload your public key (or download the generated one).
   - Boot volume: the default 50 GB is fine (Always Free allows up to 200 GB in total).
   - "Out of capacity"? Try another availability domain, or try again later — free Ampere capacity
     comes and goes.
3. Note the instance's **public IP address**.
4. Open the web ports: **Networking → Virtual cloud networks → your VCN → Security Lists → Default
   → Add Ingress Rules**: source `0.0.0.0/0`, TCP, destination ports `80,443`. (Port 22 is already
   open for SSH.)

Connect and prepare the machine:

```sh
ssh ubuntu@<public-ip>

# Oracle's Ubuntu image also blocks ports in its own firewall:
sudo iptables -I INPUT 6 -m state --state NEW -p tcp --dport 80 -j ACCEPT
sudo iptables -I INPUT 6 -m state --state NEW -p tcp --dport 443 -j ACCEPT
sudo netfilter-persistent save

# Docker (official install script) and git
curl -fsSL https://get.docker.com | sudo sh
sudo usermod -aG docker ubuntu
sudo apt-get install -y git
exit   # log out and back in so the docker group applies
```

## 2. Get a free address

**DuckDNS (recommended):** sign in at <https://www.duckdns.org>, create a subdomain such as
`myshop`, and set its IP to the server's public IP. Your address is `myshop.duckdns.org`.

**sslip.io (no sign-up):** your address is the IP with dashes: `203-0-113-10.sslip.io` for
`203.0.113.10`. Nothing to configure.

Check it points at the server before going on: `ping myshop.duckdns.org` shows the server's IP.

If the server's IP ever changes (for example after re-creating the instance), update DuckDNS.

## 3. Get the code and generate the secrets

```sh
ssh ubuntu@<public-ip>
git clone <your repository URL> cv-projects     # private repo: use a GitHub token or deploy key
cd cv-projects/order-processing-microservices

sh infra/compose/generate-production-env.sh myshop.duckdns.org you@example.com
```

This writes `.env.production` with random passwords, a new JWT key pair and an admin account (the
admin login is printed once — save it). The file is git-ignored; keep a private backup of it,
because the databases and every login depend on it.

## 4. Payments: Stripe test mode

1. Create a free account at <https://dashboard.stripe.com/register> (no business details are needed
   for test mode) and stay in **Test mode**.
2. **Developers → API keys**: copy the **Secret key** (`sk_test_...`) into `STRIPE_SECRET_KEY`.
3. **Developers → Webhooks → Add endpoint**:
   - URL: `https://myshop.duckdns.org/api/payments/stripe/webhook`
   - Events: `checkout.session.completed`, `checkout.session.expired`,
     `payment_intent.payment_failed`, `charge.refunded`
   - Copy the endpoint's **Signing secret** (`whsec_...`) into `STRIPE_WEBHOOK_SECRET`.
4. Set `STRIPE_CURRENCY` if you don't want EUR.

Customers pay on Stripe's page with test cards, e.g. `4242 4242 4242 4242`, any future date, any CVC.

No Stripe account at all? In `.env.production` uncomment `PAYMENT_PROVIDER=simulated` instead: the
built-in simulated provider approves orders without a checkout page.

## 5. E-mail: Brevo free plan

1. Sign up at <https://www.brevo.com>, then **Senders, domains & dedicated IPs → Senders**: add and
   verify the address you send from (e.g. your Gmail address).
2. **SMTP & API → SMTP**: generate an SMTP key.
3. In `.env.production`:

   ```
   NOTIFICATION_FROM=<the verified sender address>
   MAIL_HOST=smtp-relay.brevo.com
   MAIL_USERNAME=<your Brevo SMTP login, shown on that page>
   MAIL_PASSWORD=<the SMTP key>
   ```

Customers then receive their order e-mails at the address they registered with.

No e-mail provider? Uncomment `NOTIFICATION_EMAIL_ENABLED=false` instead.

## 6. Start

```sh
cd ~/cv-projects/order-processing-microservices
docker compose --env-file .env.production -f docker-compose.yml \
  -f infra/compose/single-host.yml --profile app up -d --build --wait
```

The first build takes 10–20 minutes (it compiles every service). `--wait` returns when everything
is healthy. Then open `https://myshop.duckdns.org`: Caddy fetches the certificate on the first
visit, which can take a few seconds.

Check:

```sh
docker compose --env-file .env.production -f docker-compose.yml -f infra/compose/single-host.yml \
  --profile app ps          # every container "healthy" (caddy: "running")
curl -I https://myshop.duckdns.org/healthz    # HTTP/2 200
```

Then do one full order: register, add to cart, pay with `4242 4242 4242 4242`, and watch the order
become **Confirmed** (and the e-mail arrive).

**A service keeps restarting?** Read its log; production mode prints every missing setting:

```sh
docker compose --env-file .env.production -f docker-compose.yml -f infra/compose/single-host.yml \
  --profile app logs --tail 50 auth-service
```

Tip: put the long prefix in an alias:

```sh
echo "alias shop='docker compose --env-file .env.production -f docker-compose.yml -f infra/compose/single-host.yml --profile app'" >> ~/.bashrc
# then: shop ps · shop logs -f payment-service · shop up -d --build --wait
```

## 7. Updates

```sh
cd ~/cv-projects && git pull
cd order-processing-microservices && shop up -d --build --wait
```

Database changes are applied automatically by each service (Flyway) on start.

## 8. Backups

The data lives in Docker volumes on this one server. Make a daily database dump:

```sh
mkdir -p ~/backups
crontab -e
# add this line (03:15 every night, keeps 14 days):
15 3 * * * docker exec op-postgres pg_dumpall -U postgres | gzip > ~/backups/db-$(date +\%F).sql.gz && find ~/backups -name 'db-*.sql.gz' -mtime +14 -delete
```

Copy a dump off the server now and then (`scp ubuntu@<ip>:backups/db-<date>.sql.gz .`), together
with your private copy of `.env.production`. To restore onto a fresh stack:
`gunzip -c db-<date>.sql.gz | docker exec -i op-postgres psql -U postgres`.

## Good to know

- **Idle reclamation:** Oracle may reclaim Always Free instances that stay almost idle for a week.
  Visiting the shop now and then, or upgrading the account to Pay-As-You-Go (still $0 while you
  stay within the Always Free limits), avoids it.
- **What is reachable from the internet:** only Caddy on 80/443. PostgreSQL, Kafka, Redis, the
  services and the actuator endpoints have no published port. Grafana, Prometheus and Jaeger are
  not started in this setup.
- **Run it without a cloud server:** the same commands work on any Linux machine with Docker and
  8 GB RAM; you still need ports 80/443 reachable from the internet for the certificate.

# syntax=docker/dockerfile:1
# Production image for the storefront: the built single-page app, served by an unprivileged nginx
# that also forwards /api to the gateway (the browser stays same-origin, so no CORS is needed).
#
#   docker build -t order-processing/storefront --build-arg VITE_PAYMENTS_LIVE=false storefront
#   docker run -p 8080:8080 -e GATEWAY_URL=http://api-gateway:8080 order-processing/storefront

FROM node:22.11.0-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .
# "true" only for a deployment whose payment-service runs live Stripe (PAYMENT_STRIPE_LIVE_MODE).
ARG VITE_PAYMENTS_LIVE=false
ENV VITE_PAYMENTS_LIVE=${VITE_PAYMENTS_LIVE}
RUN npm run build

FROM nginxinc/nginx-unprivileged:1.27.3-alpine
# Where /api goes. Required: the container refuses to start without it (see the entrypoint check).
ENV GATEWAY_URL=""
COPY nginx.conf.template /etc/nginx/templates/default.conf.template
COPY --from=build /app/dist /usr/share/nginx/html
COPY --chmod=755 docker-entrypoint-check.sh /docker-entrypoint.d/05-require-gateway-url.sh
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=3s --retries=6 \
    CMD wget -q -O /dev/null http://127.0.0.1:8080/healthz || exit 1

/**
 * Whether this build takes real payments. Set `VITE_PAYMENTS_LIVE=true` at build time only for a
 * deployment whose payment-service runs with `PAYMENT_STRIPE_LIVE_MODE=true` and a live Stripe key.
 * Anything else (unset, "false", a typo) keeps the test-mode notice, so a build never claims to be
 * live by accident.
 */
export function paymentsAreLive(value: string | undefined = import.meta.env.VITE_PAYMENTS_LIVE): boolean {
  return value === 'true';
}

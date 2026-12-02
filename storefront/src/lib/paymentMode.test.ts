import { describe, expect, it } from 'vitest';
import { paymentsAreLive } from './paymentMode';

describe('paymentsAreLive', () => {
  it('is live only for the exact value "true"', () => {
    expect(paymentsAreLive('true')).toBe(true);
  });

  it.each([undefined, '', 'false', 'TRUE', '1', 'yes'])('stays in test mode for %s', (value) => {
    expect(paymentsAreLive(value)).toBe(false);
  });
});

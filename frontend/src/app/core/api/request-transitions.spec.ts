import { allowedTargets, canMoveTo } from './request-transitions';
import { REQUEST_STATUSES } from './requests-api';

/**
 * Les 25 paires (depuis, vers), recopiees du tableau de RequestStatus.canMoveTo (backend) et
 * de RequestStatusTest : toute divergence avec le serveur fait echouer ce test.
 */
const ALLOWED = new Set([
  'NEW>QUOTING',
  'NEW>LOST',
  'QUOTING>QUOTE_SENT',
  'QUOTING>LOST',
  'QUOTE_SENT>QUOTING',
  'QUOTE_SENT>WON',
  'QUOTE_SENT>LOST',
  'LOST>NEW',
]);

const PAIRS = REQUEST_STATUSES.flatMap((from) =>
  REQUEST_STATUSES.map((to) => ({ from, to, allowed: ALLOWED.has(`${from}>${to}`) })),
);

describe('request transitions', () => {
  it('covers the 25 pairs', () => {
    expect(PAIRS).toHaveLength(25);
  });

  it.each(PAIRS)('$from -> $to allowed: $allowed', ({ from, to, allowed }) => {
    expect(canMoveTo(from, to)).toBe(allowed);
  });

  it('never allows the same status, nor anything from WON', () => {
    for (const status of REQUEST_STATUSES) {
      expect(canMoveTo(status, status)).toBe(false);
    }
    expect(allowedTargets('WON')).toEqual([]);
  });

  it('lists the targets in column order', () => {
    expect(allowedTargets('NEW')).toEqual(['QUOTING', 'LOST']);
    expect(allowedTargets('QUOTE_SENT')).toEqual(['QUOTING', 'WON', 'LOST']);
    expect(allowedTargets('LOST')).toEqual(['NEW']);
  });

  it('refuses unknown statuses', () => {
    expect(canMoveTo('DONE', 'NEW')).toBe(false);
    expect(canMoveTo('NEW', 'DONE')).toBe(false);
    expect(allowedTargets('DONE')).toEqual([]);
  });
});

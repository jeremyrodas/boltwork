import { test } from 'node:test';
import assert from 'node:assert/strict';
import { cardPartFor, cardValueFor, cardValues, meIdentity, parseExpiry } from '../src/core/cardFill';
import { identityPartFor } from '../src/core/identityFill';
import { listCards, listIdentities } from '../src/core/browserBridge';
import { blankContent } from '../src/core/templates';
import type { Category, Item } from '../src/core/types';

function item(category: Category, values: Record<string, string>, extra: Partial<Item> = {}): Item {
  const c = blankContent(category);
  c.title = extra.title ?? category;
  for (const f of c.fields) if (values[f.id]) f.value = values[f.id];
  return { ...c, id: 'x', vaultId: 'v', state: 'active', createdAt: 0, updatedAt: 0, useCount: 0, ...extra } as unknown as Item;
}

test('reads expiry dates however they were typed', () => {
  assert.deepEqual(parseExpiry('2027-05'), { month: '05', year: '2027' });
  assert.deepEqual(parseExpiry('5/27'), { month: '05', year: '2027' });
  assert.deepEqual(parseExpiry('05 / 2029'), { month: '05', year: '2029' });
  assert.equal(parseExpiry('soon'), null);
});

test('recognises payment fields, and they are not personal details', () => {
  assert.equal(cardPartFor('cc-number', ''), 'number');
  assert.equal(cardPartFor('billing cc-exp-month', ''), 'expMonth');
  assert.equal(cardPartFor('', 'cardNumber'), 'number');
  assert.equal(cardPartFor('', 'Name on card'), 'name');
  assert.equal(cardPartFor('', 'exp-date MM/YY'), 'expiry');
  assert.equal(cardPartFor('', 'cvc'), 'cvv');
  assert.equal(cardPartFor('', 'Security code'), 'cvv');
  assert.equal(cardPartFor('', 'gift card number'), null);
  assert.equal(cardPartFor('', 'first name'), null);
  assert.equal(cardPartFor('', 'Japan'), null);
  assert.equal(identityPartFor('', 'Name on card'), null);
});

test('a card without a cardholder takes your name, and the expiry fits the field', () => {
  const me = item('identity', { firstName: 'Ada', lastName: 'Lovelace' });
  const v = cardValues(item('creditCard', { number: '4111 1111 1111 1111', expiry: '2027-05', cvv: '123' }), me);
  assert.equal(v.number, '4111111111111111');
  assert.equal(v.name, 'Ada Lovelace');
  assert.equal(v.expiry, '05/27');
  assert.equal(cardValueFor('expYear', v, 2), '27');
  assert.equal(cardValueFor('expYear', v), '2027');
  assert.equal(cardValueFor('expiry', v, 7), '05/2027');
  assert.equal(cardValues(item('creditCard', { number: '4111', cardholder: 'A L' }), me).name, 'A L');
});

test('"me" is the marked identity, or the only one', () => {
  const a = item('identity', { firstName: 'A' }, { id: 'a' });
  const b = item('identity', { firstName: 'B' }, { id: 'b' });
  assert.equal(meIdentity([a])?.id, 'a');
  assert.equal(meIdentity([a, b]), null);
  const marked = { ...b, me: true };
  assert.equal(meIdentity([a, marked])?.id, 'b');
  const list = listIdentities([{ ...a, useCount: 9 }, marked]);
  assert.deepEqual(list.map(i => [i.id, !!i.me]), [['b', true], ['a', false]]);
});

test('lists cards with only the type and last four digits', () => {
  const cards = listCards([item('creditCard', { number: '4111111111111111', type: 'Visa', expiry: '2027-05' }), item('creditCard', {})]);
  assert.deepEqual(cards.map(c => c.summary), ['Visa · •••• 1111 · 05/27']);
});

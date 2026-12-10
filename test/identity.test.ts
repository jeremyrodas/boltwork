import { test } from 'node:test';
import assert from 'node:assert/strict';
import { identityPartFor, identityValues, splitAddress } from '../src/core/identityFill';
import { listIdentities } from '../src/core/browserBridge';
import { blankContent } from '../src/core/templates';
import type { Item } from '../src/core/types';

function identity(values: Record<string, string>, id = 'i'): Item {
  const c = blankContent('identity');
  c.title = 'Me';
  for (const f of c.fields) if (values[f.id]) f.value = values[f.id];
  return { ...c, id, vaultId: 'v', state: 'active', createdAt: 0, updatedAt: 0, useCount: 0 } as unknown as Item;
}

test('splits addresses like the other apps do', () => {
  assert.deepEqual(splitAddress('12 Oak St\nApt 4\nSpringfield, IL 62704'),
    { street: '12 Oak St', street2: 'Apt 4', city: 'Springfield', state: 'IL', postalCode: '62704' });
  assert.deepEqual(splitAddress('12 Oak St, Salt Lake City, UT 84101-1234'),
    { street: '12 Oak St', city: 'Salt Lake City', state: 'UT', postalCode: '84101-1234' });
  assert.deepEqual(splitAddress('5 King St W\nToronto, ON M5H 1A1\nCanada'),
    { country: 'Canada', street: '5 King St W', city: 'Toronto', state: 'ON', postalCode: 'M5H 1A1' });
  assert.deepEqual(splitAddress('Hauptstr. 3\n10115 Berlin'), { street: 'Hauptstr. 3', postalCode: '10115', city: 'Berlin' });
  assert.deepEqual(splitAddress('Somewhere quiet'), { street: 'Somewhere quiet' });
});

test('an identity’s values leave out empty details', () => {
  const v = identityValues(identity({ firstName: 'Ana', lastName: 'Ruiz', address: '12 Oak St\nSpringfield, IL 62704' }));
  assert.equal(v.name, 'Ana Ruiz');
  assert.equal(v.postalCode, '62704');
  assert.equal(v.phone, undefined);
});

test('recognises fields', () => {
  assert.equal(identityPartFor('given-name', ''), 'givenName');
  assert.equal(identityPartFor('shipping address-line1', ''), 'street');
  assert.equal(identityPartFor('section-a billing postal-code', ''), 'postalCode');
  assert.equal(identityPartFor('', 'lastName Last name'), 'familyName');
  assert.equal(identityPartFor('', 'zip code'), 'postalCode');
  assert.equal(identityPartFor('', 'company name'), 'company');
  assert.equal(identityPartFor('', 'username'), null);
  assert.equal(identityPartFor('', 'promo code'), null);
  assert.equal(identityPartFor('cc-name', 'Name on card'), null);
  assert.equal(identityPartFor('username', 'name'), null);
});

test('lists identities with only a name and city as the summary', () => {
  const items = [identity({ firstName: 'Ana', lastName: 'Ruiz', phone: '555', address: '1 A St\nSpringfield, IL 62704' }), identity({}, 'empty')];
  assert.deepEqual(listIdentities(items), [{ id: 'i', title: 'Me', summary: 'Ana Ruiz · Springfield' }]);
});

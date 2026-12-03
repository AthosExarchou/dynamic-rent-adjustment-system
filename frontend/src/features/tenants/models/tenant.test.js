import assert from 'node:assert/strict';
import test from 'node:test';

import {
  APPLICATION_FILTER_KEYS,
  buildTenantApplicationFilterParams,
  clampTenantApplicationFilter,
  countTenantApplicationFilters,
  createTenantApplicationFilter,
  filterTenantApplications,
  readTenantApplicationFilterParams,
  validateTenantApplicationFilter,
} from './tenant.js';

const applications = [
  {
    listingId: 1,
    title: 'Central Studio',
    subtitle: 'Near the metro',
    address: 'Athens, Kypseli',
    propertyType: 'STUDIO',
    price: 650,
    bedrooms: 1,
    appliedAt: '2026-01-10T12:00:00',
  },
  {
    listingId: 2,
    title: 'Family Apartment',
    subtitle: 'Quiet street',
    address: 'Athens, Pagrati',
    propertyType: 'APARTMENT',
    price: 1200,
    bedrooms: 3,
    appliedAt: '2026-02-20T12:00:00',
  },
  {
    listingId: 3,
    title: 'Seaside House',
    subtitle: 'Large garden',
    address: 'Glyfada',
    propertyType: 'HOUSE',
    price: 2500,
    bedrooms: 4,
    appliedAt: '2026-03-05T12:00:00',
  },
];

const ids = (rows) => rows.map(app => app.listingId);

test('tenant application filter returns every application when empty', () => {
  assert.equal(filterTenantApplications(applications, {}).length, 3);
  assert.equal(filterTenantApplications(null, {}).length, 0);
});

test('tenant application search requires every token across title, subtitle, and address', () => {
  assert.deepEqual(ids(filterTenantApplications(applications, { title: 'athens apartment' })), [2]);
  assert.deepEqual(ids(filterTenantApplications(applications, { title: 'GLYFADA garden' })), [3]);
  assert.deepEqual(filterTenantApplications(applications, { title: 'not listed' }), []);
});

test('tenant application filter matches property type exactly', () => {
  assert.deepEqual(ids(filterTenantApplications(applications, { type: 'APARTMENT' })), [2]);
  assert.deepEqual(ids(filterTenantApplications(applications, { type: 'HOUSE' })), [3]);
  assert.deepEqual(filterTenantApplications(applications, { title: 'athens', type: 'HOUSE' }), []);
});

test('tenant application filter applies rent bounds inclusively', () => {
  assert.deepEqual(ids(filterTenantApplications(applications, { minPrice: '1200' })), [2, 3]);
  assert.deepEqual(ids(filterTenantApplications(applications, { maxPrice: '1200' })), [1, 2]);
  assert.deepEqual(
    ids(filterTenantApplications(applications, { minPrice: '700', maxPrice: '2000' })),
    [2]
  );
  assert.deepEqual(filterTenantApplications(applications, { minPrice: '9000' }), []);
});

test('tenant application filter applies bedroom bounds and skips rows without bedrooms', () => {
  assert.deepEqual(ids(filterTenantApplications(applications, { minBedrooms: '3' })), [2, 3]);
  assert.deepEqual(ids(filterTenantApplications(applications, { maxBedrooms: '1' })), [1]);
  assert.deepEqual(
    filterTenantApplications([{ listingId: 4, bedrooms: null }], { minBedrooms: '1' }),
    []
  );
});

test('tenant application filter applies the applied date range', () => {
  assert.deepEqual(
    ids(filterTenantApplications(applications, { appliedFrom: '2026-02-01' })),
    [2, 3]
  );
  assert.deepEqual(
    ids(filterTenantApplications(applications, { appliedTo: '2026-02-01' })),
    [1]
  );
  assert.deepEqual(
    ids(filterTenantApplications(applications, {
      appliedFrom: '2026-01-01',
      appliedTo: '2026-02-28',
    })),
    [1, 2]
  );
  /* A row without an applied date cannot satisfy a date range */
  assert.deepEqual(
    filterTenantApplications([{ listingId: 4, appliedAt: null }], { appliedFrom: '2026-01-01' }),
    []
  );
});

test('tenant application URL params clamp numbers and drop invalid dates', () => {
  const params = new URLSearchParams([
    ['search', 'Studio'],
    ['type', 'STUDIO'],
    ['minPrice', '999999'],
    ['minBedrooms', '1.5'],
    ['appliedFrom', '2026-02-30'],
    ['appliedTo', '2026-03-01'],
    ['status', 'APPROVED'],
  ]);
  const filter = readTenantApplicationFilterParams(params);

  assert.equal(filter.title, 'Studio');
  assert.equal(filter.type, 'STUDIO');
  assert.equal(filter.minPrice, '20000');
  assert.equal(filter.minBedrooms, '');
  assert.equal(filter.appliedFrom, '');
  assert.equal(filter.appliedTo, '2026-03-01');
  /* The stale status parameter is not part of the application filter */
  assert.equal('status' in filter, false);
  assert.equal(buildTenantApplicationFilterParams(filter).has('status'), false);
});

test('tenant application params are built under the shared key names', () => {
  const params = buildTenantApplicationFilterParams({
    ...createTenantApplicationFilter(),
    title: 'Central Studio',
    minPrice: '500',
    appliedFrom: '2026-01-01',
  });

  assert.equal(params.get('search'), 'Central Studio');
  assert.equal(params.get('minPrice'), '500');
  assert.equal(params.get('appliedFrom'), '2026-01-01');
  assert.equal(params.has('title'), false);
});

test('tenant application filter counts only non-empty fields in scope', () => {
  const filter = {
    ...createTenantApplicationFilter(),
    title: 'Studio',
    minPrice: '500',
    appliedFrom: '2026-01-01',
  };

  assert.equal(APPLICATION_FILTER_KEYS.length, 8);
  assert.equal(countTenantApplicationFilters(filter), 3);
  assert.equal(countTenantApplicationFilters(createTenantApplicationFilter()), 0);
});

test('tenant application filter clamps numeric fields without changing dates', () => {
  const clamped = clampTenantApplicationFilter({
    ...createTenantApplicationFilter(),
    maxPrice: '999999',
    minBedrooms: '-2',
    appliedFrom: '2026-01-15',
  });

  assert.equal(clamped.maxPrice, '20000');
  assert.equal(clamped.minBedrooms, '0');
  assert.equal(clamped.appliedFrom, '2026-01-15');
});

test('tenant application validation rejects bad ranges and future dates', () => {
  const empty = createTenantApplicationFilter();

  assert.equal(
    validateTenantApplicationFilter({ ...empty, minPrice: '500', maxPrice: '100' }),
    'Minimum rent cannot be greater than maximum rent.'
  );
  assert.equal(
    validateTenantApplicationFilter({ ...empty, minBedrooms: '3', maxBedrooms: '1' }),
    'Minimum bedrooms cannot be greater than maximum bedrooms.'
  );
  assert.equal(
    validateTenantApplicationFilter({ ...empty, appliedFrom: '2026-05-01', appliedTo: '2026-01-01' }),
    'Applied From date cannot be after Applied To date.'
  );
  assert.equal(
    validateTenantApplicationFilter({ ...empty, appliedFrom: '2999-01-01' }),
    'Applied From date cannot be in the future.'
  );
  assert.equal(validateTenantApplicationFilter({ ...empty, minPrice: '100', maxPrice: '500' }), null);
});

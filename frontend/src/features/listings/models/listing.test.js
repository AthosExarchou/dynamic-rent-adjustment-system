import assert from 'node:assert/strict';
import test from 'node:test';

import {
  buildListingFilterParams,
  clampFilterValue,
  countActiveListingFilters,
  createListingFilterForm,
  getSubmittedImages,
  getTodayStr,
  LISTING_FILTER_KEYS,
  readListingFilterParams,
  validateListingFilter,
} from './listing.js';

test('stored photos are kept when their preview fails, broken new files are not', () => {
  const goodFile = { name: 'good.jpg' };
  const brokenFile = { name: 'broken.jpg' };

  assert.deepEqual(getSubmittedImages([
    { type: 'existing', path: 'images/a.jpg' },
    { type: 'existing', path: 'images/b.jpg', hasError: true },
    { type: 'file', file: goodFile },
    { type: 'file', file: brokenFile, hasError: true },
  ]), {
    paths: ['images/a.jpg', 'images/b.jpg'],
    files: [goodFile],
  });
  assert.deepEqual(getSubmittedImages([]), { paths: [], files: [] });
});

test('URL filter numbers are clamped to backend limits', () => {
  const filter = readListingFilterParams(new URLSearchParams('minPrice=999999&minYear=1700'));

  assert.equal(filter.minPrice, '20000');
  assert.equal(filter.minYear, '1800');
});

test('URL filter values that cannot be represented by the form are dropped', () => {
  const filter = readListingFilterParams(new URLSearchParams([
    ['type', 'UNKNOWN'],
    ['status', 'UNKNOWN'],
    ['externalOnly', 'yes'],
    ['minPrice', 'abc'],
    ['minBedrooms', '1.5'],
    ['minYear', '2000.9'],
    ['updatedAfter', 'not-a-date'],
  ]), { keys: LISTING_FILTER_KEYS });

  assert.equal(filter.type, '');
  assert.equal(filter.status, '');
  assert.equal(filter.externalOnly, '');
  assert.equal(filter.minPrice, '');
  assert.equal(filter.minBedrooms, '');
  assert.equal(filter.minYear, '');
  assert.equal(filter.updatedAfter, '');
});

test('filters without a status control ignore a status query parameter', () => {
  const filter = readListingFilterParams(new URLSearchParams('status=PENDING&search=Studio'));

  assert.equal(filter.status, '');
  assert.equal(filter.title, 'Studio');
  assert.equal(buildListingFilterParams(filter).has('status'), false);
});

test('URL filter text is truncated to the backend DTO limits', () => {
  const filter = readListingFilterParams(new URLSearchParams({
    search: 'a'.repeat(200),
    municipality: 'b'.repeat(300),
    district: 'c'.repeat(300),
  }));

  assert.equal(filter.title.length, 150);
  assert.equal(filter.municipality.length, 255);
  assert.equal(filter.district.length, 250);
});

test('request params truncate text fields that exceed the backend DTO limits', () => {
  const params = buildListingFilterParams({
    ...createListingFilterForm(),
    title: 'a'.repeat(200),
    municipality: 'b'.repeat(300),
    district: 'c'.repeat(300),
  });

  assert.equal(params.get('search').length, 150);
  assert.equal(params.get('municipality').length, 255);
  assert.equal(params.get('district').length, 250);
});

test('URL filters still report invalid ranges for validation', () => {
  const filter = readListingFilterParams(new URLSearchParams('minPrice=500&maxPrice=100'));

  assert.equal(validateListingFilter(filter), 'Minimum rent cannot be greater than maximum rent.');
});

test('URL filters survive a build/read round trip', () => {
  const url = 'search=Studio+Central&type=STUDIO&minPrice=900&maxPrice=1500'
    + '&municipality=Athens&district=Kypseli&minBedrooms=1&maxBedrooms=3'
    + '&minBathrooms=1&maxBathrooms=2&minYear=1990&maxYear=2020'
    + '&updatedAfter=2020-01-01&updatedBefore=2020-02-01'
    + '&externalOnly=false&status=APPROVED';
  const filter = readListingFilterParams(new URLSearchParams(url), { keys: LISTING_FILTER_KEYS });

  const roundTripped = readListingFilterParams(
    buildListingFilterParams(filter, LISTING_FILTER_KEYS),
    { keys: LISTING_FILTER_KEYS }
  );

  assert.deepEqual(roundTripped, filter);
  assert.equal(roundTripped.title, 'Studio Central');
  assert.equal(roundTripped.status, 'APPROVED');
});

test('clampFilterValue clamps numeric fields, rejects non-integers, and leaves text fields alone', () => {
  assert.equal(clampFilterValue('minPrice', ''), '');
  assert.equal(clampFilterValue('minPrice', '-1'), '0');
  assert.equal(clampFilterValue('maxPrice', '999999'), '20000');
  assert.equal(clampFilterValue('minYear', '1000'), '1800');
  assert.equal(clampFilterValue('minPrice', 'abc'), '');
  assert.equal(clampFilterValue('minPrice', '5.5'), '');
  assert.equal(clampFilterValue('municipality', 'Athens'), 'Athens');
});

test('validateListingFilter reports invalid ranges and accepts valid filters', () => {
  const empty = createListingFilterForm();

  assert.equal(
    validateListingFilter({ ...empty, minPrice: '500', maxPrice: '100' }),
    'Minimum rent cannot be greater than maximum rent.'
  );
  assert.equal(
    validateListingFilter({ ...empty, updatedAfter: getTodayStr(), updatedBefore: getTodayStr() }),
    'Updated After date must be earlier than Updated Before date.'
  );
  assert.equal(validateListingFilter({ ...empty, minPrice: '100', maxPrice: '500' }), null);
});

test('countActiveListingFilters counts only non-empty fields in the given scope', () => {
  const filter = {
    ...createListingFilterForm(),
    title: 'Studio',
    minPrice: '500',
    status: 'APPROVED',
  };

  /* Status is not a public browse criterion */
  assert.equal(countActiveListingFilters(filter), 2);
  assert.equal(countActiveListingFilters(filter, LISTING_FILTER_KEYS), 3);
  assert.equal(countActiveListingFilters(filter, ['title', 'status']), 2);
  assert.equal(countActiveListingFilters(createListingFilterForm()), 0);
});

test('id filter is opt-in and clamped to positive Java integers', () => {
  const params = new URLSearchParams('id=42&search=Studio');

  const publicFilter = readListingFilterParams(params);
  assert.equal(publicFilter.id, '');
  assert.equal(buildListingFilterParams(publicFilter).has('id'), false);

  const adminFilter = readListingFilterParams(params, { keys: ['title', 'id'] });
  assert.equal(adminFilter.id, '42');
  assert.equal(buildListingFilterParams(adminFilter, ['title', 'id']).get('id'), '42');

  assert.equal(clampFilterValue('id', '0'), '');
  assert.equal(clampFilterValue('id', '-3'), '');
  assert.equal(clampFilterValue('id', '1.5'), '');
  assert.equal(clampFilterValue('id', '2000000001'), '');
  assert.equal(clampFilterValue('id', '2000000000'), '2000000000');
});

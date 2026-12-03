/**
 * Tenant domain model and DTO shapes.
 *
 * @see {@code backend/src/main/java/gr/hua/dit/dras/entities/Tenant.java}
 * @see {@code backend/src/main/java/gr/hua/dit/dras/dto/TenantCreateRequest.java}
 */

import {
  buildListingFilterParams,
  clampFilterValue,
  getTodayStr,
  normalizeFilterDate,
  readListingFilterParams,
  validateListingFilter,
} from '../../listings/models/listing.js';

export const TENANT_CONSTRAINTS = Object.freeze({
  FIRST_NAME_MAX: 20,
  LAST_NAME_MAX: 20,
  PHONE_MIN: 7,
  PHONE_MAX: 25,
  PHONE_REGEX: /^\+?[0-9. ()-]{7,25}$/,
  NOTES_MAX: 500,
});

/* Filters supported by My Applications. Listing attributes use the shared names. */
export const APPLICATION_FILTER_KEYS = Object.freeze([
  'title',
  'type',
  'minPrice',
  'maxPrice',
  'minBedrooms',
  'maxBedrooms',
  'appliedFrom',
  'appliedTo',
]);

const APPLICATION_DATE_KEYS = ['appliedFrom', 'appliedTo'];

export function createTenantApplicationFilter() {
  return APPLICATION_FILTER_KEYS.reduce((filter, key) => {
    filter[key] = '';
    return filter;
  }, {});
}

/** Clamps numeric fields and drops invalid dates before a request or URL write. */
export function clampTenantApplicationFilter(filter = {}) {
  return APPLICATION_FILTER_KEYS.reduce((next, key) => {
    const value = filter[key] ?? '';
    next[key] = APPLICATION_DATE_KEYS.includes(key)
      ? normalizeFilterDate(value)
      : clampFilterValue(key, value);
    return next;
  }, {});
}

export function readTenantApplicationFilterParams(searchParams) {
  const filter = readListingFilterParams(searchParams, {
    keys: APPLICATION_FILTER_KEYS,
    dateKeys: APPLICATION_DATE_KEYS,
  });
  return APPLICATION_FILTER_KEYS.reduce((next, key) => {
    next[key] = filter[key] ?? '';
    return next;
  }, {});
}

export function buildTenantApplicationFilterParams(filter) {
  return buildListingFilterParams(
    clampTenantApplicationFilter(filter),
    APPLICATION_FILTER_KEYS
  );
}

export function countTenantApplicationFilters(filter) {
  return APPLICATION_FILTER_KEYS.filter(
    (key) => String(filter[key] ?? '').trim() !== ''
  ).length;
}

export function validateTenantApplicationFilter(filter) {
  const rangeError = validateListingFilter(filter);
  if (rangeError) return rangeError;

  const today = getTodayStr();
  if (filter.appliedFrom && filter.appliedFrom > today) {
    return 'Applied From date cannot be in the future.';
  }
  if (filter.appliedTo && filter.appliedTo > today) {
    return 'Applied To date cannot be in the future.';
  }
  if (filter.appliedFrom && filter.appliedTo && filter.appliedFrom > filter.appliedTo) {
    return 'Applied From date cannot be after Applied To date.';
  }
  return null;
}

function filterNumber(value) {
  const text = String(value ?? '').trim();
  if (!text) return null;
  const number = Number(text);
  return Number.isFinite(number) ? number : null;
}

function toLocalDateString(value) {
  if (!value) return '';
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return '';

  const year = date.getFullYear();
  const month = String(date.getMonth() + 1).padStart(2, '0');
  const day = String(date.getDate()).padStart(2, '0');
  return `${year}-${month}-${day}`;
}

/**
 * Filters tenant application summaries by search text, property type, rent,
 * bedrooms, and application date. Search tokens must all appear in the title,
 * subtitle, or address.
 */
export function filterTenantApplications(applications, filter = {}) {
  const tokens = String(filter.title ?? '')
    .trim()
    .toLowerCase()
    .split(/\s+/)
    .filter(Boolean);
  const type = String(filter.type ?? '').trim();
  const minPrice = filterNumber(filter.minPrice);
  const maxPrice = filterNumber(filter.maxPrice);
  const minBedrooms = filterNumber(filter.minBedrooms);
  const maxBedrooms = filterNumber(filter.maxBedrooms);
  const appliedFrom = normalizeFilterDate(filter.appliedFrom);
  const appliedTo = normalizeFilterDate(filter.appliedTo);

  return (applications || []).filter((app) => {
    if (type && app.propertyType !== type) return false;

    if (minPrice !== null && (app.price == null || Number(app.price) < minPrice)) return false;
    if (maxPrice !== null && (app.price == null || Number(app.price) > maxPrice)) return false;
    if (minBedrooms !== null && (app.bedrooms == null || Number(app.bedrooms) < minBedrooms)) return false;
    if (maxBedrooms !== null && (app.bedrooms == null || Number(app.bedrooms) > maxBedrooms)) return false;

    if (appliedFrom || appliedTo) {
      const appliedOn = toLocalDateString(app.appliedAt);
      if (!appliedOn) return false;
      if (appliedFrom && appliedOn < appliedFrom) return false;
      if (appliedTo && appliedOn > appliedTo) return false;
    }

    if (tokens.length > 0) {
      const haystack = [app.title, app.subtitle, app.address]
        .filter(Boolean)
        .join(' ')
        .toLowerCase();
      if (!tokens.every(token => haystack.includes(token))) return false;
    }
    return true;
  });
}

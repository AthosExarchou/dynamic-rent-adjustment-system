/**
 * Listing domain model and DTO shapes.
 *
 * @see {@code backend/src/main/java/gr/hua/dit/dras/entities/Listing.java}
 * @see {@code backend/src/main/java/gr/hua/dit/dras/dto/ListingFilterDTO.java}
 * @see {@code backend/src/main/java/gr/hua/dit/dras/dto/ListingCreateDTO.java}
 */

/**
 * Filter fields used by the form, keyed by their ListingFilterDTO names.
 * `title` is written to the URL as `search`.
 */
export const LISTING_FILTER_KEYS = [
  'title',
  'type',
  'minPrice',
  'maxPrice',
  'municipality',
  'district',
  'minBedrooms',
  'maxBedrooms',
  'minBathrooms',
  'maxBathrooms',
  'minYear',
  'maxYear',
  'updatedAfter',
  'updatedBefore',
  'externalOnly',
  'status',
  'id',
];

/* Browse keeps every public criterion. Status and id are page-specific and opt-in. */
const PUBLIC_FILTER_KEYS = LISTING_FILTER_KEYS.filter(key => key !== 'status' && key !== 'id');

/* Upper bound for the id input. */
const MAX_LISTING_ID = 2000000000;

const ADVANCED_FILTER_KEYS = [
  'municipality',
  'district',
  'minBedrooms',
  'maxBedrooms',
  'minBathrooms',
  'maxBathrooms',
  'minYear',
  'maxYear',
  'updatedAfter',
  'updatedBefore',
  'externalOnly',
];

const NUMERIC_FILTER_KEYS = new Set([
  'minPrice',
  'maxPrice',
  'minBedrooms',
  'maxBedrooms',
  'minBathrooms',
  'maxBathrooms',
  'minYear',
  'maxYear',
]);

export const PROPERTY_TYPE_OPTIONS = [
  { value: '', label: 'All Property Types' },
  { value: 'APARTMENT', label: 'Apartment' },
  { value: 'STUDIO', label: 'Studio' },
  { value: 'HOUSE', label: 'House' },
  { value: 'MAISONETTE', label: 'Maisonette' },
  { value: 'LOFT', label: 'Loft' },
  { value: 'VILLA', label: 'Villa' },
  { value: 'OTHER', label: 'Other' },
];

export const ORIGIN_OPTIONS = [
  { value: '', label: 'All Origins' },
  { value: 'false', label: 'Direct (DRAS Platform)' },
  { value: 'true', label: 'External (Scraped Listings)' },
];

export const LISTING_STATUS_OPTIONS = [
  { value: '', label: 'All Statuses' },
  { value: 'PENDING', label: 'Pending' },
  { value: 'APPROVED', label: 'Approved' },
  { value: 'REJECTED', label: 'Rejected' },
  { value: 'DISABLED', label: 'Disabled' },
  { value: 'RENTED', label: 'Rented' },
];

const FILTER_OPTION_VALUES = {
  type: PROPERTY_TYPE_OPTIONS,
  status: LISTING_STATUS_OPTIONS,
  externalOnly: ORIGIN_OPTIONS,
};

function normalizeFilterEnums(filter) {
  Object.entries(FILTER_OPTION_VALUES).forEach(([key, options]) => {
    const value = String(filter[key] ?? '').trim();
    if (!options.some(option => option.value === value)) {
      filter[key] = '';
    }
  });
  return filter;
}

export function normalizeFilterDate(value) {
  const dateStr = String(value ?? '').trim();
  if (!/^\d{4}-\d{2}-\d{2}$/.test(dateStr)) return '';

  const [year, month, day] = dateStr.split('-').map(Number);
  const date = new Date(year, month - 1, day);
  if (date.getFullYear() !== year || date.getMonth() !== month - 1 || date.getDate() !== day) {
    return '';
  }
  return dateStr;
}

/** Creates an empty filter form state. All values are strings, like the form inputs. */
export function createListingFilterForm() {
  return LISTING_FILTER_KEYS.reduce((filter, key) => {
    filter[key] = '';
    return filter;
  }, {});
}

/** Truncates text fields to the @Size limits on ListingFilterDTO. */
function clampFilterText(field, value) {
  switch (field) {
    case 'title':
      return value.slice(0, LISTING_CONSTRAINTS.TITLE_MAX);
    case 'municipality':
      return value.slice(0, LISTING_CONSTRAINTS.MUNICIPALITY_MAX);
    case 'district':
      return value.slice(0, LISTING_CONSTRAINTS.DISTRICT_MAX);
    default:
      return value;
  }
}

/**
 * Reads listing filter values from URL search params, clamping numbers and text, and
 * dropping values that cannot be represented by the form.
 */
export function readListingFilterParams(
  searchParams,
  { keys = PUBLIC_FILTER_KEYS, dateKeys = ['updatedAfter', 'updatedBefore'] } = {}
) {
  const filter = createListingFilterForm();
  keys.forEach((key) => {
    const value = key === 'title'
      ? searchParams.get('search') || searchParams.get('title') || ''
      : searchParams.get(key) || '';
    filter[key] = clampFilterText(key, String(value).trim());
  });

  dateKeys.forEach((key) => {
    if (key in filter) filter[key] = normalizeFilterDate(filter[key]);
  });
  return clampListingFilter(normalizeFilterEnums(filter), Object.keys(filter));
}

/** Builds request params from non-empty filter values, using `search` for the keyword. */
export function buildListingFilterParams(filter, keys = PUBLIC_FILTER_KEYS) {
  const params = new URLSearchParams();
  keys.forEach((key) => {
    const value = clampFilterText(key, String(filter[key] ?? '').trim());
    if (value !== '') {
      params.set(key === 'title' ? 'search' : key, value);
    }
  });
  return params;
}

export function getTodayStr() {
  const now = new Date();
  const y = now.getFullYear();
  const m = String(now.getMonth() + 1).padStart(2, '0');
  const d = String(now.getDate()).padStart(2, '0');
  return `${y}-${m}-${d}`;
}

export function offsetDateStr(dateStr, daysOffset) {
  if (!dateStr)
    return '';
  const [y, m, d] = dateStr.split('-').map(Number);
  const date = new Date(y, m - 1, d);
  date.setDate(date.getDate() + daysOffset);
  return `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`;
}

/** Rejects non-integers, then clamps numeric filter fields to their backend limits. */
export function clampFilterValue(field, value) {
  if (value === '' || value === null || value === undefined)
    return value;
  if (field === 'id') {
    const id = Number(value);
    return Number.isInteger(id) && id >= 1 && id <= MAX_LISTING_ID ? String(id) : '';
  }
  if (!NUMERIC_FILTER_KEYS.has(field))
    return value;
  const num = Number(value);
  if (!Number.isInteger(num))
    return '';
  let min;
  let max;
  switch (field) {
    case 'minPrice':
    case 'maxPrice':
      min = LISTING_CONSTRAINTS.PRICE_MIN;
      max = LISTING_CONSTRAINTS.PRICE_MAX;
      break;
    case 'minBedrooms':
    case 'maxBedrooms':
      min = LISTING_CONSTRAINTS.BEDROOMS_MIN;
      max = LISTING_CONSTRAINTS.BEDROOMS_MAX;
      break;
    case 'minBathrooms':
    case 'maxBathrooms':
      min = LISTING_CONSTRAINTS.BATHROOMS_MIN;
      max = LISTING_CONSTRAINTS.BATHROOMS_MAX;
      break;
    case 'minYear':
    case 'maxYear':
      min = LISTING_CONSTRAINTS.YEAR_BUILT_MIN;
      max = new Date().getFullYear() + LISTING_CONSTRAINTS.YEAR_BUILT_MAX_OFFSET;
      break;
    default:
      return value;
  }
  return String(Math.min(Math.max(num, min), max));
}

/** Clamps numeric fields before submitting or reading a filter from the URL. */
export function clampListingFilter(filter, keys = LISTING_FILTER_KEYS) {
  return keys.reduce((next, key) => {
    next[key] = clampFilterValue(key, filter[key]);
    return next;
  }, {});
}

/** Validates filter ranges. Returns an error message, or null when valid. */
export function validateListingFilter(filter) {
  const todayStr = getTodayStr();
  const rangeChecks = [
    ['minPrice', 'maxPrice', 'Minimum rent cannot be greater than maximum rent.'],
    ['minBedrooms', 'maxBedrooms', 'Minimum bedrooms cannot be greater than maximum bedrooms.'],
    ['minBathrooms', 'maxBathrooms', 'Minimum bathrooms cannot be greater than maximum bathrooms.'],
    ['minYear', 'maxYear', 'Minimum year cannot be greater than maximum year.'],
  ];

  for (const [minKey, maxKey, message] of rangeChecks) {
    if (filter[minKey] !== '' && filter[maxKey] !== '' && Number(filter[minKey]) > Number(filter[maxKey])) {
      return message;
    }
  }

  if (filter.updatedAfter && filter.updatedAfter > todayStr) {
    return 'Updated After date cannot be in the future.';
  }
  if (filter.updatedBefore && filter.updatedBefore > todayStr) {
    return 'Updated Before date cannot be in the future.';
  }
  if (filter.updatedAfter && filter.updatedBefore && filter.updatedAfter >= filter.updatedBefore) {
    return 'Updated After date must be earlier than Updated Before date.';
  }
  return null;
}

export function countActiveListingFilters(filter, keys = PUBLIC_FILTER_KEYS) {
  return keys.filter((key) => String(filter[key] ?? '').trim() !== '').length;
}

export function hasAdvancedListingFilters(filter) {
  return ADVANCED_FILTER_KEYS.some((key) => String(filter[key] ?? '').trim() !== '');
}

/**
 * Splits the form's photos into stored paths to keep and new files to upload.
 *
 * The backend deletes every stored photo missing from the request, so a stored
 * photo is kept even when its preview failed to load. A new file that failed to
 * load is not a usable image and is left out.
 */
export function getSubmittedImages(images) {
  const paths = [];
  const files = [];
  for (const image of images) {
    if (image.type === 'existing' && image.path) {
      paths.push(image.path);
    } else if (image.type === 'file' && image.file && !image.hasError) {
      files.push(image.file);
    }
  }
  return { paths, files };
}

/**
 * Validation constraints matching the backend entity.
 */
export const LISTING_CONSTRAINTS = Object.freeze({
  TITLE_MAX: 150,
  SUBTITLE_MAX: 250,
  DESCRIPTION_MAX: 5000,
  ADDRESS_MAX: 255,
  PRICE_MIN: 0,
  PRICE_MAX: 20000,
  PRICE_PER_M2_MIN: 0,
  PRICE_PER_M2_MAX: 200,
  SIZE_M2_MIN: 5,
  SIZE_M2_MAX: 1000,
  FLOOR_MIN: -3,
  FLOOR_MAX: 100,
  BEDROOMS_MIN: 0,
  BEDROOMS_MAX: 10,
  BATHROOMS_MIN: 0,
  BATHROOMS_MAX: 5,
  YEAR_BUILT_MIN: 1800,
  YEAR_BUILT_MAX_OFFSET: 5,
  SOURCE_URL_MAX: 500,
  REJECTION_REASON_MAX: 500,
  SEARCH_MAX: 150,
  MUNICIPALITY_MAX: 255,
  DISTRICT_MAX: 250,
  IMAGES_MAX: 10,
});

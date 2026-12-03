import React, { useEffect, useState } from 'react';
import {
  Bath,
  Bed,
  Calendar,
  Check,
  ChevronDown,
  ChevronUp,
  Clock,
  Euro,
  Filter,
  Globe,
  Hash,
  Home,
  MapPin,
  Search,
  SlidersHorizontal,
  X,
  Compass,
} from 'lucide-react';
import { Select } from '../../../shared/components/Select';
import { NumberInput } from '../../../shared/components/NumberInput';
import DatePicker from '../../../shared/components/DatePicker';
import { InfoTooltip } from '../../../shared/components/InfoTooltip';
import {
  LISTING_CONSTRAINTS,
  LISTING_STATUS_OPTIONS,
  ORIGIN_OPTIONS,
  PROPERTY_TYPE_OPTIONS,
  clampFilterValue,
  getTodayStr,
  hasAdvancedListingFilters,
  offsetDateStr,
} from '../models/listing';
import styles from './ListingFilterForm.module.css';

/**
 * Listing filter form shared by the browse, owner, admin approval, and tenant
 * application pages. State and URL handling stay in the page; this component
 * only renders and edits the form. `fields` picks the primary row,
 * `showAdvanced` toggles the advanced panel, and `dateRange` adds a primary
 * from/to date pair for filters outside the listing model.
 */
export default function ListingFilterForm({
  filter,
  onChange,
  onSubmit,
  onReset,
  error = null,
  activeCount = 0,
  showReset = false,
  fields = ['title', 'type', 'minPrice', 'maxPrice'],
  showAdvanced = true,
  dateRange = null,
  title = 'Filter Listings',
  idPrefix = 'listing-filter',
}) {
  const [isAdvancedOpen, setIsAdvancedOpen] = useState(() => hasAdvancedListingFilters(filter));
  const advancedParamsPresent = hasAdvancedListingFilters(filter);
  const todayStr = getTodayStr();
  const currentMaxYear = new Date().getFullYear() + LISTING_CONSTRAINTS.YEAR_BUILT_MAX_OFFSET;

  useEffect(() => {
    if (advancedParamsPresent) setIsAdvancedOpen(true);
  }, [advancedParamsPresent]);

  const updateNumber = (field) => (e) => onChange(field, e.target.value);
  const clampNumber = (field) => () => {
    const clamped = clampFilterValue(field, filter[field]);
    if (clamped !== filter[field]) onChange(field, clamped);
  };

  const renderField = (field) => {
    switch (field) {
      case 'title':
        return (
          <div key={field} className={styles.formGroup}>
            <label htmlFor={`${idPrefix}-title`} className={styles.label}>
              <Search size={16} /> Search / Title
            </label>
            <input
              id={`${idPrefix}-title`}
              name="title"
              type="text"
              value={filter.title}
              onChange={(e) => onChange('title', e.target.value)}
              className={styles.input}
              maxLength={LISTING_CONSTRAINTS.TITLE_MAX}
              placeholder="e.g. Studio, Athens..."
            />
          </div>
        );
      case 'type':
        return (
          <div key={field} className={styles.formGroup}>
            <label htmlFor={`${idPrefix}-type`} className={styles.label}>
              <Home size={16} /> Property Type
            </label>
            <Select
              id={`${idPrefix}-type`}
              value={filter.type}
              onChange={(value) => onChange('type', value)}
              options={PROPERTY_TYPE_OPTIONS}
              placeholder="All Property Types"
            />
          </div>
        );
      case 'status':
        return (
          <div key={field} className={styles.formGroup}>
            <label htmlFor={`${idPrefix}-status`} className={styles.label}>
              <Filter size={16} /> Status
            </label>
            <Select
              id={`${idPrefix}-status`}
              value={filter.status}
              onChange={(value) => onChange('status', value)}
              options={LISTING_STATUS_OPTIONS}
              placeholder="All Statuses"
            />
          </div>
        );
      case 'minPrice':
        return (
          <div key={field} className={styles.formGroup}>
            <label htmlFor={`${idPrefix}-minPrice`} className={styles.label}>
              <Euro size={16} /> Min Rent (€)
            </label>
            <NumberInput
              id={`${idPrefix}-minPrice`}
              name="minPrice"
              min={LISTING_CONSTRAINTS.PRICE_MIN}
              max={LISTING_CONSTRAINTS.PRICE_MAX}
              value={filter.minPrice}
              onChange={updateNumber('minPrice')}
              onBlur={clampNumber('minPrice')}
              className={styles.input}
              placeholder="e.g. 300"
            />
          </div>
        );
      case 'maxPrice':
        return (
          <div key={field} className={styles.formGroup}>
            <label htmlFor={`${idPrefix}-maxPrice`} className={styles.label}>
              <Euro size={16} /> Max Rent (€)
            </label>
            <NumberInput
              id={`${idPrefix}-maxPrice`}
              name="maxPrice"
              min={LISTING_CONSTRAINTS.PRICE_MIN}
              max={LISTING_CONSTRAINTS.PRICE_MAX}
              value={filter.maxPrice}
              onChange={updateNumber('maxPrice')}
              onBlur={clampNumber('maxPrice')}
              className={styles.input}
              placeholder="e.g. 1500"
            />
          </div>
        );
      case 'minBedrooms':
        return (
          <div key={field} className={styles.formGroup}>
            <label htmlFor={`${idPrefix}-minBedrooms`} className={styles.label}>
              <Bed size={16} /> Min Bedrooms
            </label>
            <NumberInput
              id={`${idPrefix}-minBedrooms`}
              name="minBedrooms"
              min={LISTING_CONSTRAINTS.BEDROOMS_MIN}
              max={LISTING_CONSTRAINTS.BEDROOMS_MAX}
              value={filter.minBedrooms}
              onChange={updateNumber('minBedrooms')}
              onBlur={clampNumber('minBedrooms')}
              className={styles.input}
              placeholder="e.g. 1"
            />
          </div>
        );
      case 'maxBedrooms':
        return (
          <div key={field} className={styles.formGroup}>
            <label htmlFor={`${idPrefix}-maxBedrooms`} className={styles.label}>
              <Bed size={16} /> Max Bedrooms
            </label>
            <NumberInput
              id={`${idPrefix}-maxBedrooms`}
              name="maxBedrooms"
              min={LISTING_CONSTRAINTS.BEDROOMS_MIN}
              max={LISTING_CONSTRAINTS.BEDROOMS_MAX}
              value={filter.maxBedrooms}
              onChange={updateNumber('maxBedrooms')}
              onBlur={clampNumber('maxBedrooms')}
              className={styles.input}
              placeholder="e.g. 4"
            />
          </div>
        );
      case 'id':
        return (
          <div key={field} className={styles.formGroup}>
            <label htmlFor={`${idPrefix}-id`} className={styles.label}>
              <Hash size={16} /> Listing ID
            </label>
            <NumberInput
              id={`${idPrefix}-id`}
              name="id"
              min={1}
              value={filter.id}
              onChange={updateNumber('id')}
              onBlur={clampNumber('id')}
              className={styles.input}
              placeholder="e.g. 42"
            />
          </div>
        );
      default:
        return null;
    }
  };

  const renderDateRange = () => {
    if (!dateRange) return null;

    const {
      fromKey,
      toKey,
      fromLabel = 'From',
      toLabel = 'To',
      fromPlaceholder = 'Select start date',
      toPlaceholder = 'Select end date',
    } = dateRange;
    const fromValue = filter[fromKey] ?? '';
    const toValue = filter[toKey] ?? '';

    return (
      <>
        <div className={styles.formGroup}>
          <label htmlFor={`${idPrefix}-${fromKey}`} className={styles.label}>
            <Calendar size={16} /> {fromLabel}
          </label>
          <DatePicker
            id={`${idPrefix}-${fromKey}`}
            value={fromValue}
            onChange={(value) => {
              onChange(fromKey, value);
              if (value && toValue && value > toValue) onChange(toKey, '');
            }}
            placeholder={fromPlaceholder}
            max={toValue && toValue < todayStr ? toValue : todayStr}
          />
        </div>

        <div className={styles.formGroup}>
          <label htmlFor={`${idPrefix}-${toKey}`} className={styles.label}>
            <Calendar size={16} /> {toLabel}
          </label>
          <DatePicker
            id={`${idPrefix}-${toKey}`}
            value={toValue}
            onChange={(value) => {
              onChange(toKey, value);
              if (value && fromValue && value < fromValue) onChange(fromKey, '');
            }}
            placeholder={toPlaceholder}
            min={fromValue || undefined}
            max={todayStr}
            align="right"
          />
        </div>
      </>
    );
  };

  return (
    <div className={styles.filterCard}>
      <div className={styles.filterHeader}>
        <h5 className={styles.filterTitle}>
          <Filter size={20} /> {title} {activeCount > 0 && (
            <span style={{ fontSize: '0.85rem', opacity: 0.9 }}>({activeCount} active)</span>
          )}
        </h5>
      </div>
      <div className={styles.filterBody}>
        <form onSubmit={onSubmit} className={styles.filterForm}>
          {fields.map(renderField)}
          {renderDateRange()}

          {showAdvanced && (
            <div className={styles.advancedToggleWrapper}>
              <button
                type="button"
                onClick={() => setIsAdvancedOpen(!isAdvancedOpen)}
                className={styles.advancedToggleBtn}
              >
                <SlidersHorizontal size={16} />
                {isAdvancedOpen ? 'Hide Advanced Filters' : 'More Filters (Location, Rooms, Year, Date, Origin)'}
                {isAdvancedOpen ? <ChevronUp size={16} /> : <ChevronDown size={16} />}
              </button>
            </div>
          )}

          {showAdvanced && isAdvancedOpen && (
            <div className={styles.advancedGrid}>
              <div className={styles.formGroup}>
                <label htmlFor={`${idPrefix}-municipality`} className={styles.label}>
                  <MapPin size={16} /> Municipality (Δήμος)
                </label>
                <input
                  id={`${idPrefix}-municipality`}
                  name="municipality"
                  type="text"
                  value={filter.municipality}
                  onChange={(e) => onChange('municipality', e.target.value)}
                  className={styles.input}
                  maxLength={LISTING_CONSTRAINTS.ADDRESS_MAX}
                  placeholder="e.g. Αθηναίων, Καλλιθέας"
                />
              </div>

              <div className={styles.formGroup}>
                <label htmlFor={`${idPrefix}-district`} className={styles.label}>
                  <Compass size={16} /> District / Area (Περιοχή)
                </label>
                <input
                  id={`${idPrefix}-district`}
                  name="district"
                  type="text"
                  value={filter.district}
                  onChange={(e) => onChange('district', e.target.value)}
                  className={styles.input}
                  maxLength={LISTING_CONSTRAINTS.SUBTITLE_MAX}
                  placeholder="e.g. Κυψέλη, Παγκράτι"
                />
              </div>

              {renderField('minBedrooms')}
              {renderField('maxBedrooms')}

              <div className={styles.formGroup}>
                <label htmlFor={`${idPrefix}-minBathrooms`} className={styles.label}>
                  <Bath size={16} /> Min Bathrooms
                </label>
                <NumberInput
                  id={`${idPrefix}-minBathrooms`}
                  name="minBathrooms"
                  min={LISTING_CONSTRAINTS.BATHROOMS_MIN}
                  max={LISTING_CONSTRAINTS.BATHROOMS_MAX}
                  value={filter.minBathrooms}
                  onChange={updateNumber('minBathrooms')}
                  onBlur={clampNumber('minBathrooms')}
                  className={styles.input}
                  placeholder="e.g. 1"
                />
              </div>

              <div className={styles.formGroup}>
                <label htmlFor={`${idPrefix}-maxBathrooms`} className={styles.label}>
                  <Bath size={16} /> Max Bathrooms
                </label>
                <NumberInput
                  id={`${idPrefix}-maxBathrooms`}
                  name="maxBathrooms"
                  min={LISTING_CONSTRAINTS.BATHROOMS_MIN}
                  max={LISTING_CONSTRAINTS.BATHROOMS_MAX}
                  value={filter.maxBathrooms}
                  onChange={updateNumber('maxBathrooms')}
                  onBlur={clampNumber('maxBathrooms')}
                  className={styles.input}
                  placeholder="e.g. 3"
                />
              </div>

              <div className={styles.formGroup}>
                <label htmlFor={`${idPrefix}-minYear`} className={styles.label}>
                  <Clock size={16} /> Min Year Built
                </label>
                <NumberInput
                  id={`${idPrefix}-minYear`}
                  name="minYear"
                  min={LISTING_CONSTRAINTS.YEAR_BUILT_MIN}
                  max={currentMaxYear}
                  value={filter.minYear}
                  onChange={updateNumber('minYear')}
                  onBlur={clampNumber('minYear')}
                  className={styles.input}
                  placeholder="e.g. 1990"
                />
              </div>

              <div className={styles.formGroup}>
                <label htmlFor={`${idPrefix}-maxYear`} className={styles.label}>
                  <Clock size={16} /> Max Year Built
                </label>
                <NumberInput
                  id={`${idPrefix}-maxYear`}
                  name="maxYear"
                  min={LISTING_CONSTRAINTS.YEAR_BUILT_MIN}
                  max={currentMaxYear}
                  value={filter.maxYear}
                  onChange={updateNumber('maxYear')}
                  onBlur={clampNumber('maxYear')}
                  className={styles.input}
                  placeholder="e.g. 2024"
                />
              </div>

              <div className={styles.formGroup}>
                <label htmlFor={`${idPrefix}-updatedAfter`} className={styles.label}>
                  <Calendar size={16} /> Updated After
                </label>
                <DatePicker
                  id={`${idPrefix}-updatedAfter`}
                  value={filter.updatedAfter}
                  onChange={(value) => {
                    if (value && filter.updatedBefore && value >= filter.updatedBefore) {
                      onChange('updatedAfter', value);
                      onChange('updatedBefore', '');
                    } else {
                      onChange('updatedAfter', value);
                    }
                  }}
                  placeholder="Select start date"
                  max={
                    filter.updatedBefore
                      ? (offsetDateStr(filter.updatedBefore, -1) < todayStr ? offsetDateStr(filter.updatedBefore, -1) : todayStr)
                      : todayStr
                  }
                />
              </div>

              <div className={styles.formGroup}>
                <label htmlFor={`${idPrefix}-updatedBefore`} className={styles.label}>
                  <Calendar size={16} /> Updated Before
                </label>
                <DatePicker
                  id={`${idPrefix}-updatedBefore`}
                  value={filter.updatedBefore}
                  onChange={(value) => {
                    if (value && filter.updatedAfter && value <= filter.updatedAfter) {
                      onChange('updatedBefore', value);
                      onChange('updatedAfter', '');
                    } else {
                      onChange('updatedBefore', value);
                    }
                  }}
                  placeholder="Select end date"
                  min={filter.updatedAfter ? offsetDateStr(filter.updatedAfter, 1) : undefined}
                  max={todayStr}
                  align="right"
                />
              </div>

              <div className={styles.formGroup}>
                <label htmlFor={`${idPrefix}-origin`} className={styles.label}>
                  <Globe size={16} /> Listing Origin
                  <InfoTooltip text="Filter between listings posted directly by platform owners and external listings scraped for market comparison." />
                </label>
                <Select
                  id={`${idPrefix}-origin`}
                  value={filter.externalOnly}
                  onChange={(value) => onChange('externalOnly', value)}
                  options={ORIGIN_OPTIONS}
                  placeholder="All Origins"
                />
              </div>
            </div>
          )}

          {error && <p className={styles.filterError} role="alert">{error}</p>}

          <div className={styles.filterBtnWrapper}>
            <button type="submit" className={styles.filterApplyBtn}>
              <Check size={18} /> Apply Filters {activeCount > 0 && `(${activeCount})`}
            </button>
            {showReset && (
              <button type="button" onClick={onReset} className={styles.filterResetBtn}>
                <X size={18} /> Reset
              </button>
            )}
          </div>
        </form>
      </div>
    </div>
  );
}

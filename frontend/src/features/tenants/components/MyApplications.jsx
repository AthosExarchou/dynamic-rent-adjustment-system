import React, { useEffect, useState, useCallback, useMemo } from 'react';
import { Link, useLocation, useSearchParams } from 'react-router-dom';
import {
  FileText,
  Home,
  MapPin,
  Euro,
  Calendar,
  CheckCircle2,
  Search,
  Clock,
  Building2,
  Globe
} from 'lucide-react';
import apiClient from '../../../shared/api/client';
import { getImageUrl, DEFAULT_LISTING_IMAGE, handleListingImageError } from '../../../shared/utils/imageUtils';
import { Pagination } from '../../../shared/components/Pagination';
import ListingFilterForm from '../../listings/components/ListingFilterForm';
import {
  APPLICATION_FILTER_KEYS,
  buildTenantApplicationFilterParams,
  countTenantApplicationFilters,
  createTenantApplicationFilter,
  filterTenantApplications,
  readTenantApplicationFilterParams,
  validateTenantApplicationFilter,
} from '../models/tenant';
import styles from './MyApplications.module.css';

const PAGE_SIZE = 9;
/* Fields shown in the primary row; the applied date range is added separately. */
const FILTER_FIELDS = APPLICATION_FILTER_KEYS.filter(
  key => key !== 'appliedFrom' && key !== 'appliedTo'
);
const APPLIED_DATE_RANGE = {
  fromKey: 'appliedFrom',
  toKey: 'appliedTo',
  fromLabel: 'Applied From',
  toLabel: 'Applied To',
  fromPlaceholder: 'Earliest application date',
  toPlaceholder: 'Latest application date',
};

const formatAppliedDate = (dateString) => {
  if (!dateString) return null;
  try {
    const d = new Date(dateString);
    if (isNaN(d.getTime())) return null;
    return d.toLocaleDateString(undefined, {
      year: 'numeric',
      month: 'short',
      day: 'numeric'
    });
  } catch {
    return null;
  }
};

const resolveImage = (image) => {
  return image ? (getImageUrl(image) || DEFAULT_LISTING_IMAGE) : DEFAULT_LISTING_IMAGE;
};

function PropertyThumb({ listing, from }) {
  const hasImage = Boolean(listing.image);
  return (
    <div className={styles.imageWrapper}>
      <Link to={`/listings/${listing.listingId}`} state={{ from }} className={styles.imageLink} aria-label={`View ${listing.title || 'property'}`}>
        <img
          src={resolveImage(listing.image)}
          referrerPolicy="no-referrer"
          alt={listing.title || 'Property preview'}
          className={styles.image}
          loading="lazy"
          decoding="async"
          onError={handleListingImageError}
        />
      </Link>
      {!hasImage && (
        <span className={styles.demoBadge} title="Demo image - no photos uploaded">
          Demo Preview
        </span>
      )}
    </div>
  );
}

function ListingDetails({ listing }) {
  return (
    <div className={styles.details}>
      <h3 className={styles.cardTitle}>{listing.title || 'Property'}</h3>
      {listing.subtitle && <p className={styles.subtitle}>{listing.subtitle}</p>}

      <p className={styles.address}>
        <MapPin size={16} /> <span>{listing.address || 'Address unavailable'}</span>
      </p>

      <div className={styles.metaRow}>
        <span className={styles.priceBadge}>
          <Euro size={14} /> {listing.price} /mo
        </span>
        {listing.propertyType && (
          <span className={styles.metaItem}>
            <Home size={14} /> {listing.propertyType}
          </span>
        )}
        {listing.sizeM2 != null && (
          <span className={styles.metaItem}>{listing.sizeM2} m²</span>
        )}
        {listing.bedrooms != null && (
          <span className={styles.metaItem}>{listing.bedrooms} Bed</span>
        )}
        {listing.bathrooms != null && (
          <span className={styles.metaItem}>{listing.bathrooms} Bath</span>
        )}
      </div>
    </div>
  );
}

export default function MyApplications() {
  const location = useLocation();
  const [searchParams, setSearchParams] = useSearchParams();
  const [applications, setApplications] = useState([]);
  const [filter, setFilter] = useState(() => readTenantApplicationFilterParams(
    new URLSearchParams(searchParams)
  ));
  const [filterError, setFilterError] = useState(null);
  const [rentingListing, setRentingListing] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);

  const currentPage = Math.max(1, Number(searchParams.get('page')) || 1);

  const filterParamsString = useMemo(() => {
    const params = new URLSearchParams(searchParams);
    params.delete('page');
    params.sort();
    return params.toString();
  }, [searchParams]);

  const normalizedFilter = useMemo(
    () => readTenantApplicationFilterParams(new URLSearchParams(filterParamsString)),
    [filterParamsString]
  );
  const activeFiltersCount = countTenantApplicationFilters(normalizedFilter);
  const filteredApplications = useMemo(
    () => filterTenantApplications(applications, normalizedFilter),
    [applications, normalizedFilter]
  );

  useEffect(() => {
    setFilter(normalizedFilter);
  }, [normalizedFilter]);

  // Remember the current page so property details can link back here
  const pageFrom = `${location.pathname}${location.search}`;

  const handlePageChange = useCallback((newPage, options = {}) => {
    const nextParams = new URLSearchParams(searchParams);
    if (newPage <= 1) {
      nextParams.delete('page');
    } else {
      nextParams.set('page', String(newPage));
    }
    setSearchParams(nextParams, options);
    if (!options.replace) {
      window.scrollTo({ top: 0, behavior: 'smooth' });
    }
  }, [searchParams, setSearchParams]);

  const handleFilterChange = (field, value) => {
    setFilter(prev => ({ ...prev, [field]: value }));
    setFilterError(null);
  };

  const handleFilterSubmit = (e) => {
    e.preventDefault();
    const validationError = validateTenantApplicationFilter(filter);
    if (validationError) {
      setFilterError(validationError);
      return;
    }
    setFilterError(null);
    setSearchParams(buildTenantApplicationFilterParams(filter));
  };

  const handleFilterReset = () => {
    setFilter(createTenantApplicationFilter());
    setFilterError(null);
    setSearchParams({});
  };

  useEffect(() => {
    const controller = new AbortController();

    const fetchApplications = async () => {
      setLoading(true);
      try {
        const data = await apiClient('/tenant/applications', { signal: controller.signal });
        setApplications(Array.isArray(data?.applications) ? data.applications : []);
        setRentingListing(data?.rentingListing || null);
        setError(null);
      } catch (err) {
        if (err.name === 'AbortError') return;
        console.error('Failed to fetch tenant applications:', err);
        setApplications([]);
        setRentingListing(null);
        setError('Failed to load your applications.');
      } finally {
        if (!controller.signal.aborted)
          setLoading(false);
      }
    };

    fetchApplications();
    return () => controller.abort();
  }, []);

  // Keep the current page in range when the filtered result count changes
  useEffect(() => {
    if (loading) return;
    const maxPage = Math.max(1, Math.ceil(filteredApplications.length / PAGE_SIZE));
    if (currentPage > maxPage) {
      handlePageChange(maxPage, { replace: true });
    }
  }, [filteredApplications.length, currentPage, loading, handlePageChange]);

  const paginatedApplications = useMemo(() => {
    const start = (currentPage - 1) * PAGE_SIZE;
    return filteredApplications.slice(start, start + PAGE_SIZE);
  }, [filteredApplications, currentPage]);

  const hasAnything = Boolean(rentingListing) || applications.length > 0;

  return (
    <div className={styles.container}>
      <div className={styles.header}>
        <h2 className={styles.title}>
          <FileText className={styles.titleIcon} size={28} /> My Applications
        </h2>
        <Link to="/listings" className={`${styles.btn} ${styles.btnPrimary} ${styles.headerBtn}`}>
          <Search size={18} /> Browse Listings
        </Link>
      </div>

      <hr className={styles.divider} />

      {!loading && !error && applications.length > 0 && (
        <ListingFilterForm
          filter={filter}
          onChange={handleFilterChange}
          onSubmit={handleFilterSubmit}
          onReset={handleFilterReset}
          error={filterError}
          activeCount={activeFiltersCount}
          showReset={filterParamsString.length > 0}
          fields={FILTER_FIELDS}
          showAdvanced={false}
          dateRange={APPLIED_DATE_RANGE}
          title="Filter Applications"
          idPrefix="my-applications-filter"
        />
      )}

      {loading ? (
        <div className={styles.emptyState}>
          <p>Loading your applications...</p>
        </div>
      ) : error ? (
        <div className={styles.emptyState}>
          <p className={styles.errorText}>{error}</p>
        </div>
      ) : !hasAnything ? (
        <div className={styles.emptyState}>
          <FileText size={48} className={styles.emptyIcon} />
          <p>You have no pending applications or active rental.</p>
          <Link to="/listings" className={`${styles.btn} ${styles.btnPrimary}`}>
            <Building2 size={18} /> Browse Listings
          </Link>
        </div>
      ) : (
        <>
          {rentingListing && (
            <section className={styles.section}>
              <h5 className={styles.sectionHeading}>
                <Home size={18} /> Current Rental
              </h5>

              <div className={`${styles.card} ${styles.rentalCard}`}>
                <PropertyThumb listing={rentingListing} from={pageFrom} />
                <div className={styles.cardContent}>
                  <div className={styles.statusRow}>
                    <span className={`${styles.badge} ${styles.badgeRenting}`}>
                      <CheckCircle2 size={14} /> Currently Renting
                    </span>
                  </div>

                  <ListingDetails listing={rentingListing} />

                  <div className={styles.cardFooter}>
                    <Link
                      to={`/listings/${rentingListing.listingId}`}
                      state={{ from: pageFrom }}
                      className={`${styles.btn} ${styles.btnOutlinePrimary}`}
                    >
                      View Property
                    </Link>
                  </div>
                </div>
              </div>
            </section>
          )}

          {applications.length > 0 && (
            <section className={styles.section}>
              <h5 className={styles.sectionHeading}>
                <Clock size={18} /> Pending Applications
                <span className={styles.countBadge}>{filteredApplications.length}</span>
              </h5>

              {filteredApplications.length > 0 ? (
                <>
                  <div className={styles.grid}>
                    {paginatedApplications.map((app) => {
                      const appliedDate = formatAppliedDate(app.appliedAt);
                      const listingUnavailable = app.status && app.status !== 'APPROVED';

                      return (
                        <div key={app.applicationId ?? `listing-${app.listingId}`} className={`${styles.card} ${styles.cardHover}`}>
                          <PropertyThumb listing={app} from={pageFrom} />
                          <div className={styles.cardContent}>
                            <div className={styles.statusRow}>
                              <span className={`${styles.badge} ${styles.badgePending}`}>
                                <Clock size={14} /> Awaiting owner review
                              </span>
                              {listingUnavailable && (
                                <span className={`${styles.badge} ${styles.badgeUnavailable}`}>
                                  Listing {app.status.toLowerCase()}
                                </span>
                              )}
                              {app.external && (
                                <span className={`${styles.badge} ${styles.badgeUnavailable}`}>
                                  <Globe size={14} /> External source
                                </span>
                              )}
                            </div>

                            <ListingDetails listing={app} />

                            <div className={styles.applicationMeta}>
                              {appliedDate && (
                                <span className={styles.appliedDate}>
                                  <Calendar size={14} /> Applied on {appliedDate}
                                </span>
                              )}
                              {app.notes && (
                                <div className={styles.notesBox}>
                                  <FileText size={14} className={styles.notesIcon} />
                                  <p>&ldquo;{app.notes}&rdquo;</p>
                                </div>
                              )}
                            </div>

                            <div className={styles.cardFooter}>
                              <Link
                                to={`/listings/${app.listingId}`}
                                state={{ from: pageFrom }}
                                className={`${styles.btn} ${styles.btnOutlinePrimary}`}
                              >
                                View Property
                              </Link>
                            </div>
                          </div>
                        </div>
                      );
                    })}
                  </div>

                  <Pagination
                    currentPage={currentPage}
                    totalItems={filteredApplications.length}
                    pageSize={PAGE_SIZE}
                    onPageChange={handlePageChange}
                  />
                </>
              ) : (
                <div className={styles.emptyState}>
                  <p>No applications match your filters.</p>
                  <button
                    type="button"
                    onClick={handleFilterReset}
                    className={`${styles.btn} ${styles.btnOutlineSecondary}`}
                  >
                    Clear filters
                  </button>
                </div>
              )}
            </section>
          )}
        </>
      )}
    </div>
  );
}

import React, { useEffect, useState, useMemo, useCallback } from 'react';
import { Link, useLocation, useSearchParams } from 'react-router-dom';
import {
  Building2,
  MapPin,
  Bed,
  Bath,
  Maximize,
  ArrowUpToLine,
  Home,
  Clock,
  Search,
  Plus,
  Check,
  Camera,
  Globe
} from 'lucide-react';
import { useAuth } from '../../auth';
import { FavouriteButton } from '../../favourites';
import apiClient from '../../../shared/api/client';
import RoleAccessNotice from '../../../shared/components/RoleAccessNotice';
import styles from './ListingList.module.css';
import PriceDropIndicator from './PriceDropIndicator';
import { Pagination } from '../../../shared/components/Pagination';
import ListingFilterForm from './ListingFilterForm';
import {
  buildListingFilterParams,
  clampListingFilter,
  countActiveListingFilters,
  createListingFilterForm,
  readListingFilterParams,
  validateListingFilter,
} from '../models/listing';
import { getImageUrl, DEFAULT_LISTING_IMAGE, handleListingImageError } from '../../../shared/utils/imageUtils';
import { isRoleAccessRevoked } from '../../../shared/utils/roleAccess';

const PAGE_SIZE = 9;

export default function ListingList() {
  const { isAuthenticated, user, roles, hasAccountAccess } = useAuth();
  const location = useLocation();
  const [searchParams, setSearchParams] = useSearchParams();
  const [listings, setListings] = useState([]);
  const [avgPricePerM2, setAvgPricePerM2] = useState(null);
  const [totalElements, setTotalElements] = useState(0);
  const [totalPages, setTotalPages] = useState(0);
  // Filter params the totals belong to, or null when nothing is loaded
  const [loadedParams, setLoadedParams] = useState(null);
  const [reloadCount, setReloadCount] = useState(0);
  const [filter, setFilter] = useState(() => readListingFilterParams(new URLSearchParams(searchParams)));
  const [filterError, setFilterError] = useState(null);

  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const [appliedListingIds, setAppliedListingIds] = useState([]);
  const [rentingListingId, setRentingListingId] = useState(null);

  useEffect(() => {
    let active = true;
    if (isAuthenticated && roles.includes('TENANT')) {
      apiClient('/tenant/applications')
        .then(data => {
          if (!active) return;
          if (data?.appliedListingIds) {
            setAppliedListingIds(data.appliedListingIds);
          }
          if (data?.rentingListingId != null) {
            setRentingListingId(data.rentingListingId);
          }
        })
        .catch(() => {});
    }
    return () => { active = false; };
  }, [isAuthenticated, roles]);

  // Filter-only query params. `page` is excluded so changing filters resets paging.
  const filterParamsString = useMemo(() => {
    const p = new URLSearchParams(searchParams);
    p.delete('page');
    p.sort();
    return p.toString();
  }, [searchParams]);

  const normalizedFilter = useMemo(
    () => readListingFilterParams(new URLSearchParams(filterParamsString)),
    [filterParamsString]
  );
  const filterValidationError = useMemo(() => validateListingFilter(normalizedFilter), [normalizedFilter]);
  const requestParamsString = useMemo(
    () => buildListingFilterParams(normalizedFilter).toString(),
    [normalizedFilter]
  );

  const searchTerm = searchParams.get('search') || searchParams.get('title') || '';
  const activeFiltersCount = countActiveListingFilters(normalizedFilter);
  const hasActiveFilters = requestParamsString.length > 0;

  const rawPage = searchParams.get('page');
  const parsedPage = rawPage === null ? 1 : Number.parseInt(rawPage, 10);
  const currentPage = rawPage === null
    ? 1
    : (/^\d+$/.test(rawPage) && Number.isSafeInteger(parsedPage) && parsedPage >= 1 ? parsedPage : 1);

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

  // Remember the current page and filters so the detail page can link back here
  const detailFrom = `${location.pathname}${location.search}`;

  const fetchPage = useCallback(async (signal) => {
    setLoading(true);
    try {
      const params = new URLSearchParams(requestParamsString);
      params.set('page', String(currentPage - 1)); // Spring Data page numbers are 0-based
      params.set('size', String(PAGE_SIZE));
      const data = await apiClient(`/listings/filter?${params.toString()}`, signal ? { signal } : {});
      if (signal?.aborted) return;
      const content = data?.content ?? [];
      setListings(content);
      setTotalElements(data?.totalElements ?? 0);
      setTotalPages(data?.totalPages ?? 0);
      setLoadedParams(requestParamsString);
      setAvgPricePerM2(typeof data?.avgPricePerM2 === 'number' ? data.avgPricePerM2 : null);
      setError(null);
    } catch (err) {
      if (err.name === 'AbortError') return;
      console.error('Failed to fetch listings:', err);
      setListings([]);
      setTotalElements(0);
      setTotalPages(0);
      setLoadedParams(null);
      setAvgPricePerM2(null);
      setError('Failed to load listings.');
    } finally {
      if (!signal?.aborted) {
        setLoading(false);
      }
    }
  }, [requestParamsString, currentPage]);

  useEffect(() => {
    setFilter(normalizedFilter);
    setFilterError(filterValidationError);
  }, [normalizedFilter, filterValidationError]);

  useEffect(() => {
    const controller = new AbortController();

    if (filterValidationError) {
      setListings([]);
      setTotalElements(0);
      setTotalPages(0);
      setLoadedParams(null);
      setAvgPricePerM2(null);
      setError(null);
      setLoading(false);
      return () => controller.abort();
    }

    fetchPage(controller.signal);
    return () => controller.abort();
  }, [filterValidationError, fetchPage, reloadCount]);

  // If the current page does not exist, go to the last page
  useEffect(() => {
    const lastPage = Math.max(totalPages, 1);
    if (!loading && loadedParams === requestParamsString && currentPage > lastPage) {
      handlePageChange(lastPage, { replace: true });
    }
  }, [loading, loadedParams, requestParamsString, totalPages, currentPage, handlePageChange]);

  const retryFailedLoad = () => {
    if (error) setReloadCount(prev => prev + 1);
  };

  const handleFilterChange = (field, value) => {
    // Keep URL validation errors visible until Apply sends the draft.
    setFilter(prev => ({ ...prev, [field]: value }));
  };

  const handleFilterSubmit = (e) => {
    e.preventDefault();
    const activeFilter = clampListingFilter(filter);
    setFilter(activeFilter);

    const validationError = validateListingFilter(activeFilter);
    if (validationError) {
      setFilterError(validationError);
      return;
    }
    setFilterError(null);
    retryFailedLoad();
    setSearchParams(buildListingFilterParams(activeFilter));
  };

  const handleFilterReset = () => {
    setFilter(createListingFilterForm());
    setFilterError(null);
    retryFailedLoad();
    setSearchParams({});
  };

  const isUserOnly = isAuthenticated && hasAccountAccess && roles.includes('USER') && !roles.includes('OWNER') && !roles.includes('ADMIN');
  const isOwner = isAuthenticated && hasAccountAccess && roles.includes('OWNER') && !roles.includes('ADMIN');
  // Owners can rent other owners' properties, only admins and the listing's own owner are blocked.
  // Users whose TENANT role was revoked keep their tenant profile but lose apply access.
  const canApplyToListing = (listing) => (
    isAuthenticated
    && hasAccountAccess
    && !roles.includes('ADMIN')
    && (roles.includes('TENANT') || !user?.hasTenantProfile)
    && !(listing?.owner?.userId != null && user?.id != null && listing.owner.userId === user.id)
  );
  const tenantAccessRevoked = isAuthenticated
    && hasAccountAccess
    && isRoleAccessRevoked(user, roles, 'TENANT');

  return (
    <div className={styles.container}>
      <div className={styles.header}>
        <h2 className={styles.pageTitle}>
          <Building2 className={styles.pageIcon} size={28} /> Browse Listings
        </h2>
        {isUserOnly && (
          <Link to="/owner/new" className={`${styles.btn} ${styles.btnSuccess} ${styles.pulseBtn}`}>
            <Plus size={18} /> Become an Owner to List
          </Link>
        )}
        {isOwner && (
          <Link to="/listings/new" className={`${styles.btn} ${styles.btnSuccess} ${styles.pulseBtn}`}>
            <Plus size={18} /> Create Listing
          </Link>
        )}
      </div>

      <hr className={styles.divider} />

      {tenantAccessRevoked && <RoleAccessNotice role="TENANT" />}

      <ListingFilterForm
        filter={filter}
        onChange={handleFilterChange}
        onSubmit={handleFilterSubmit}
        onReset={handleFilterReset}
        error={filterError}
        activeCount={activeFiltersCount}
        showReset={filterParamsString.length > 0}
        title="Filter Listings"
        idPrefix="browse-listings-filter"
      />

      {/* Listing Grid */}
      {loading ? (
        <div className={styles.emptyState}>
          <p>Loading listings...</p>
        </div>
      ) : error ? (
        <div className={styles.emptyState}>
          <p style={{color: 'red'}}>{error}</p>
        </div>
      ) : !loading && totalPages > 0 && currentPage > totalPages ? (
        <div className={styles.emptyState}>
          <p>Loading listings...</p>
        </div>
      ) : listings.length > 0 ? (
        <>
          <div className={styles.grid}>
          {listings.map(l => {
            const hasImages = l.images && l.images.length > 0;
            const cardImageUrl = hasImages ? (getImageUrl(l.images[0]) || DEFAULT_LISTING_IMAGE) : DEFAULT_LISTING_IMAGE;
            return (
              <div key={l.id} className={styles.card}>
                <div className={styles.imageWrapper}>
                  <FavouriteButton listing={l} variant="card" />
                  <Link to={`/listings/${l.id}`} state={{ from: detailFrom }} className={styles.imageLink} aria-label={`View details for ${l.title}`}>
                    <img
                      src={cardImageUrl} referrerPolicy="no-referrer"
                      alt={hasImages ? l.title : 'Generic demo preview'}
                      className={styles.image}
                      loading="lazy"
                      decoding="async"
                      onError={handleListingImageError}
                    />
                  </Link>
                  {hasImages ? (
                    l.images.length > 1 && (
                      <span className={styles.imageCountBadge} title={`${l.images.length} photos available`}>
                        <Camera size={13} /> {l.images.length}
                      </span>
                    )
                  ) : (
                    <span className={styles.demoBadge} title="Demo image - no photos uploaded">
                      <Camera size={12} /> Demo Preview
                    </span>
                  )}
                </div>
                <div className={styles.cardContent}>
                <div className={styles.cardTop}>
                  <h5 className={styles.cardTitle}>
                    <Building2 size={20} className={styles.cardIcon} />
                    {l.title}
                  </h5>
                  <h5 className={styles.priceContainer}>
                    <span className={styles.priceBadge}>{l.price} € /mo</span>
                    <PriceDropIndicator listing={l} avgPricePerM2={avgPricePerM2} />
                  </h5>
                </div>

                <div className={styles.apartmentInfo}>
                  <div className={styles.infoItem}><MapPin size={16} /> <span>{l.address}</span></div>
                  <div className={styles.infoItem}><ArrowUpToLine size={16} /> <span>Floor {l.floor || 'G'}</span></div>
                  <div className={styles.infoItem}><Bath size={16} /> <span>{l.bathrooms} Bath</span></div>
                  <div className={styles.infoItem}><Bed size={16} /> <span>{l.bedrooms} Bed</span></div>
                  <div className={styles.infoItem}><Maximize size={16} /> <span>{l.sizeM2} m²</span></div>
                  <div className={styles.infoItem}><Clock size={16} /> <span>{l.yearBuilt}</span></div>
                  <div className={styles.infoItem}><Home size={16} /> <span>{l.propertyType}</span></div>
                </div>

                <div className={styles.cardFooter}>
                  <Link to={`/listings/${l.id}`} state={{ from: detailFrom }} className={`${styles.btn} ${styles.btnOutlinePrimary} ${styles.actionBtn}`}>
                    <Search size={16} /> View Details
                  </Link>
                  {canApplyToListing(l) && (
                    rentingListingId === Number(l.id) ? (
                      <span className={`${styles.btn} ${styles.btnApplied} ${styles.actionBtn}`} style={{ backgroundColor: '#198754', borderColor: '#198754' }} title="You are currently renting this property">
                        <Check size={16} /> Renting
                      </span>
                    ) : appliedListingIds.includes(Number(l.id)) ? (
                      <span className={`${styles.btn} ${styles.btnApplied} ${styles.actionBtn}`} title="You have already applied for this property">
                        <Check size={16} /> Applied
                      </span>
                    ) : l.external ? (
                      <span
                        className={`${styles.btn} ${styles.btnExternal} ${styles.actionBtn}`}
                        title="Imported from an external source. Applications are not accepted through DRAS."
                      >
                        <Globe size={16} /> External listing
                      </span>
                    ) : (
                      <Link to={`/tenant/rent/${l.id}`} state={{ from: detailFrom }} className={`${styles.btn} ${styles.btnPrimary} ${styles.actionBtn}`}>
                        Apply for Rental
                      </Link>
                    )
                  )}
                </div>
              </div>
            </div>
          );
        })}
        </div>
        <Pagination
          currentPage={currentPage}
          totalItems={totalElements}
          pageSize={PAGE_SIZE}
          onPageChange={handlePageChange}
        />
      </>
    ) : (
        <div className={styles.emptyState}>
          <p>
            {searchTerm
              ? `No listings found matching "${searchTerm}".`
              : hasActiveFilters
                ? 'No listings match your filters.'
                : 'No listings currently available.'}
          </p>
          {hasActiveFilters && (
            <button
              type="button"
              onClick={handleFilterReset}
              className={`${styles.btn} ${styles.btnOutlineSecondary}`}
              style={{ marginTop: '1rem' }}
            >
              Clear filters
            </button>
          )}
        </div>
      )}

      {/* Bottom CTA */}
      <div className={styles.bottomCta}>
        {isUserOnly && (
          <Link to="/owner/new" className={`${styles.btn} ${styles.btnOutlineSuccess} ${styles.pulseBtn}`}>
            <Plus size={18} /> Become an Owner to List
          </Link>
        )}
        {isOwner && (
          <Link to="/listings/new" className={`${styles.btn} ${styles.btnOutlineSuccess} ${styles.pulseBtn}`}>
            <Plus size={18} /> Create Listing
          </Link>
        )}
      </div>
    </div>
  );
}

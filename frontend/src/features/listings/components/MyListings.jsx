import React, { useEffect, useState, useMemo, useCallback } from 'react';
import { Link, useLocation, useSearchParams } from 'react-router-dom';
import { MapPin, Building2, Eye, Pencil, Trash2, Users, Power, PowerOff, AlertCircle, Lock, Camera, Plus, X } from 'lucide-react';
import apiClient from '../../../shared/api/client';
import { useAuth } from '../../auth';
import { useToast } from '../../../shared/components/Toast';
import { ConfirmDialog } from '../../../shared/components/ConfirmDialog';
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
import styles from './MyListings.module.css';

const PAGE_SIZE = 9;
const FILTER_FIELDS = ['title', 'status', 'type', 'id'];

const truncateTitle = (title, maxLength = 35) => {
  if (!title) return 'this property';
  const trimmed = title.trim();
  if (trimmed.length <= maxLength) return trimmed;
  return `${trimmed.substring(0, maxLength)}...`;
};

export default function MyListings() {
  const { roles } = useAuth();
  const toast = useToast();
  const location = useLocation();
  const [searchParams, setSearchParams] = useSearchParams();
  const canCreateListing = !roles.includes('ADMIN');
  const [listings, setListings] = useState([]);
  // Filter params the listings belong to, or null when nothing is loaded
  const [loadedParams, setLoadedParams] = useState(null);
  const [reloadCount, setReloadCount] = useState(0);
  const [filter, setFilter] = useState(() => readListingFilterParams(
    new URLSearchParams(searchParams),
    { keys: FILTER_FIELDS }
  ));
  const [filterError, setFilterError] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const [listingToDelete, setListingToDelete] = useState(null);
  const [listingToToggle, setListingToToggle] = useState(null);
  // Running action per listing id, so actions on several listings can overlap
  const [pendingActions, setPendingActions] = useState({});

  const setPendingAction = (id, action) => setPendingActions(prev => ({ ...prev, [id]: action }));

  // Filter params drive the request, page changes must not refetch the list
  const filterParamsString = useMemo(() => {
    const params = new URLSearchParams(searchParams);
    params.delete('page');
    params.sort();
    return params.toString();
  }, [searchParams]);

  const normalizedFilter = useMemo(
    () => readListingFilterParams(new URLSearchParams(filterParamsString), { keys: FILTER_FIELDS }),
    [filterParamsString]
  );
  const filterValidationError = useMemo(() => validateListingFilter(normalizedFilter), [normalizedFilter]);
  const requestParamsString = useMemo(
    () => buildListingFilterParams(normalizedFilter, FILTER_FIELDS).toString(),
    [normalizedFilter]
  );

  const currentPage = Math.max(1, Number(searchParams.get('page')) || 1);
  const activeFiltersCount = countActiveListingFilters(normalizedFilter, FILTER_FIELDS);

  // Remember the current page so detail and applications pages can link back here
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

  const fetchMyListings = useCallback(async (signal, paramsString = '') => {
    setLoading(true);
    try {
      const endpoint = paramsString ? `/listings/mylisting?${paramsString}` : '/listings/mylisting';
      const data = await apiClient(endpoint, signal ? { signal } : {});
      setListings(data);
      setLoadedParams(paramsString);
      setError(null);
    } catch (err) {
      if (err.name === 'AbortError') return;
      console.error("Failed to fetch my listings:", err);
      setListings([]);
      setLoadedParams(null);
      setError("Failed to load listings.");
    } finally {
      if (!signal?.aborted)
        setLoading(false);
    }
  }, []);

  useEffect(() => {
    const controller = new AbortController();
    setFilter(normalizedFilter);
    setFilterError(filterValidationError);

    if (filterValidationError) {
      setListings([]);
      setLoadedParams(null);
      setError(null);
      setLoading(false);
      return () => controller.abort();
    }

    fetchMyListings(controller.signal, requestParamsString);
    return () => controller.abort();
  }, [normalizedFilter, filterValidationError, requestParamsString, fetchMyListings, reloadCount]);

  // Adjust current page if listings shrink (e.g. after deletion)
  useEffect(() => {
    if (loading || loadedParams !== requestParamsString)
      return;
    const maxPage = Math.max(1, Math.ceil(listings.length / PAGE_SIZE));
    if (currentPage > maxPage) {
      handlePageChange(maxPage, { replace: true });
    }
  }, [listings.length, currentPage, loading, loadedParams, requestParamsString, handlePageChange]);

  const retryFailedLoad = () => {
    if (error)
      setReloadCount(prev => prev + 1);
  };

  const handleFilterChange = (field, value) => {
    // Keep URL validation errors visible until Apply sends the draft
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
    setSearchParams(buildListingFilterParams(activeFilter, FILTER_FIELDS));
  };

  const handleFilterReset = () => {
    setFilter(createListingFilterForm());
    setFilterError(null);
    retryFailedLoad();
    setSearchParams({});
  };

  const paginatedListings = useMemo(() => {
    const start = (currentPage - 1) * PAGE_SIZE;
    return listings.slice(start, start + PAGE_SIZE);
  }, [listings, currentPage]);

  const confirmDelete = (id, title) => setListingToDelete({ id, title });

  const handleDelete = async () => {
    if (!listingToDelete) return;
    const target = listingToDelete;
    setListingToDelete(null);
    setPendingAction(target.id, 'delete');
    try {
      await apiClient(`/listings/delete/${target.id}`, { method: 'POST' });
      toast.success('Listing deleted successfully.');
      await fetchMyListings(undefined, requestParamsString);
    } catch (err) {
      toast.error(err.message || 'Failed to delete listing.');
    } finally {
      setPendingAction(target.id, null);
    }
  };

  const confirmToggle = (id, title, action) => {
    setListingToToggle({ id, title, action });
  };

  const handleToggle = async () => {
    if (!listingToToggle) return;
    const { id, action } = listingToToggle;
    setListingToToggle(null);
    setPendingAction(id, action);
    try {
      await apiClient(`/listings/${action}/${id}`, { method: 'POST' });
      toast.success(`Listing ${action === 'disable' ? 'disabled' : 'enabled'} successfully.`);
      await fetchMyListings(undefined, requestParamsString);
    } catch (err) {
      toast.error(err.message || `Failed to ${action} listing.`);
    } finally {
      setPendingAction(id, null);
    }
  };

  const getStatusBadgeClass = (status) => {
    if (status === 'APPROVED') return styles.badgeApproved;
    if (status === 'PENDING') return styles.badgePending;
    if (status === 'REJECTED') return styles.badgeRejected;
    if (status === 'DISABLED') return styles.badgeDisabled;
    if (status === 'RENTED') return styles.badgeRented;
    return styles.badgeOther;
  };

  return (
    <div className={styles.container}>
      <div className={styles.header}>
        <h2 className={styles.title}>
          <Building2 className={styles.titleIcon} size={28} /> My Properties
        </h2>
        {canCreateListing && (
          <Link to="/listings/new" className={`${styles.btn} ${styles.btnSuccess} ${styles.headerBtn} ${styles.pulseBtn}`}>
            <Plus size={18} /> Create Listing
          </Link>
        )}
      </div>

      <hr className={styles.divider} />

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
        title="Filter My Properties"
        idPrefix="my-listings-filter"
      />

      <div className={styles.grid}>
        {paginatedListings.map(l => {
          const isRented = Boolean(l.rented || l.status === 'RENTED');
          const hasImages = l.images && l.images.length > 0;
          const cardImageUrl = hasImages ? (getImageUrl(l.images[0]) || DEFAULT_LISTING_IMAGE) : DEFAULT_LISTING_IMAGE;

          return (
            <div key={l.id} className={`${styles.card} ${styles.cardHover}`}>
              <div className={styles.imageWrapper}>
                <Link to={`/listings/${l.id}`} state={{ from: pageFrom }} className={styles.imageLink} aria-label={`View ${l.title}`}>
                  <img
                    src={cardImageUrl} referrerPolicy="no-referrer"
                    alt={hasImages ? l.title : 'Generic demo preview'}
                    className={styles.image}
                    loading="lazy"
                    decoding="async"
                    onError={handleListingImageError}
                  />
                </Link>
                <span className={`${styles.imageStatusBadge} ${getStatusBadgeClass(l.status)}`}>
                  {l.status}
                </span>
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
                  <h3 className={styles.cardTitle}>{l.title}</h3>
                  <span className={styles.listingId} title="Listing ID">ID {l.id}</span>
                </div>

                {l.subtitle && <p className={styles.subtitle}>{l.subtitle}</p>}

                <div className={styles.apartmentInfo}>
                  <p className={styles.address}>
                    <MapPin size={16} /> <span>{l.address}</span>
                  </p>
                  <p className={styles.priceInfo}>
                    <span className={styles.priceBadge}>{l.price} € /mo</span>
                  </p>
                </div>

                {l.status === 'REJECTED' && l.rejectionReason && (
                  <div className={styles.rejectionNotice}>
                    <AlertCircle size={16} className={styles.rejectionIcon} />
                    <div>
                      <strong>Rejection Reason:</strong>
                      <p>{l.rejectionReason}</p>
                    </div>
                  </div>
                )}

                {isRented && (
                  <div className={styles.rentedNotice}>
                    <Lock size={16} className={styles.rentedNoticeIcon} />
                    <div>
                      <strong>Active Lease</strong>
                      <p>This property is currently rented and cannot be edited or deleted. To unlock it, unassign its tenant from Applications.</p>
                    </div>
                  </div>
                )}

                <div className={styles.cardFooter}>
                  <Link to={`/listings/${l.id}`} state={{ from: pageFrom }} className={`${styles.btn} ${styles.btnOutlineSecondary}`}>
                    <Eye size={16} /> View
                  </Link>

                  {isRented ? (
                    <button
                      className={`${styles.btn} ${styles.btnDisabledAction}`}
                      disabled
                      title="This property has an active rental agreement and cannot be edited."
                    >
                      <Lock size={14} /> Edit
                    </button>
                  ) : (
                    <Link to={`/listings/edit/${l.id}`} state={{ from: pageFrom }} className={`${styles.btn} ${styles.btnEdit}`} title="Edit property details">
                      <Pencil size={16} /> Edit
                    </Link>
                  )}

                  <Link to={`/my-listings/${l.id}/apps`} state={{ from: pageFrom }} className={`${styles.btn} ${styles.btnPrimary}`}>
                    <Users size={16} /> Applications
                  </Link>

                  {l.status === 'APPROVED' && (
                    <button
                      onClick={() => confirmToggle(l.id, l.title, 'disable')}
                      className={`${styles.btn} ${styles.btnDisable}`}
                      disabled={Boolean(pendingActions[l.id])}
                      aria-busy={pendingActions[l.id] === 'disable'}
                      title="Pause listing (hide from public search)"
                    >
                      <PowerOff size={16} /> {pendingActions[l.id] === 'disable' ? 'Disabling...' : 'Disable'}
                    </button>
                  )}

                  {l.status === 'DISABLED' && (
                    <button
                      onClick={() => confirmToggle(l.id, l.title, 'enable')}
                      className={`${styles.btn} ${styles.btnEnable}`}
                      disabled={Boolean(pendingActions[l.id])}
                      aria-busy={pendingActions[l.id] === 'enable'}
                      title="Re-enable listing (publish to public search)"
                    >
                      <Power size={16} /> {pendingActions[l.id] === 'enable' ? 'Enabling...' : 'Enable'}
                    </button>
                  )}

                  <button
                    onClick={() => confirmDelete(l.id, l.title)}
                    className={`${styles.btn} ${isRented ? styles.btnDisabledAction : styles.btnDanger}`}
                    disabled={isRented || Boolean(pendingActions[l.id])}
                    aria-busy={pendingActions[l.id] === 'delete'}
                    title={isRented ? `"${l.title}" is rented. Unassign its tenant from Applications before deleting it.` : "Delete listing"}
                  >
                    <Trash2 size={16} /> {pendingActions[l.id] === 'delete' ? 'Deleting...' : 'Delete'}
                  </button>
                </div>
              </div>
            </div>
          );
        })}
      </div>

      {!loading && !error && listings.length > 0 && (
        <Pagination
          currentPage={currentPage}
          totalItems={listings.length}
          pageSize={PAGE_SIZE}
          onPageChange={handlePageChange}
        />
      )}

      {loading ? (
        <div className={styles.emptyState}>
          <p>Loading your properties...</p>
        </div>
      ) : error ? (
        <div className={styles.emptyState}>
          <p style={{color: 'red'}}>{error}</p>
        </div>
      ) : listings.length === 0 && (
        <div className={styles.emptyState}>
          {activeFiltersCount > 0 ? (
            <>
              <p>No properties match your filters.</p>
              <button
                type="button"
                onClick={handleFilterReset}
                className={`${styles.btn} ${styles.btnOutlineSecondary}`}
                style={{ marginTop: '1rem' }}
              >
                <X size={18} /> Clear filters
              </button>
            </>
          ) : (
            <>
              <p>You have not listed any properties yet.</p>
              {canCreateListing && (
                <Link to="/listings/new" className={`${styles.btn} ${styles.btnSuccess}`}>
                  <Plus size={18} /> Create Listing
                </Link>
              )}
            </>
          )}
        </div>
      )}

      {listingToToggle && (
        <ConfirmDialog
          title={listingToToggle.action === 'disable' ? 'Disable Listing' : 'Enable Listing'}
          message={
            <span>
              Are you sure you want to {listingToToggle.action}{' '}
              <strong className={styles.modalHighlight}>
                &ldquo;{truncateTitle(listingToToggle.title)}&rdquo;
              </strong>
              ?{' '}
              {listingToToggle.action === 'disable'
                ? 'It will be hidden from public searches and cannot receive new rental applications.'
                : 'It will be published back to public searches.'}
            </span>
          }
          confirmLabel={listingToToggle.action === 'disable' ? 'Confirm Disable' : 'Confirm Enable'}
          variant={listingToToggle.action === 'disable' ? 'warning' : 'primary'}
          onConfirm={handleToggle}
          onCancel={() => setListingToToggle(null)}
        />
      )}

      {listingToDelete && (
        <ConfirmDialog
          title="Confirm Deletion"
          message={
            <span>
              Are you sure you want to delete{' '}
              <strong className={styles.modalHighlight}>
                &ldquo;{truncateTitle(listingToDelete.title)}&rdquo;
              </strong>
              ? This action cannot be undone.
            </span>
          }
          confirmLabel="Confirm Delete"
          variant="danger"
          onConfirm={handleDelete}
          onCancel={() => setListingToDelete(null)}
        />
      )}
    </div>
  );
}

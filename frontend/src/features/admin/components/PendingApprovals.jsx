import React, { useEffect, useState, useMemo, useCallback } from 'react';
import { Link, useLocation, useSearchParams } from 'react-router-dom';
import { MapPin, ClipboardCheck, Eye, Camera, X } from 'lucide-react';
import apiClient from '../../../shared/api/client';
import { useToast } from '../../../shared/components/Toast';
import { Pagination } from '../../../shared/components/Pagination';
import ListingFilterForm from '../../listings/components/ListingFilterForm';
import {
  LISTING_CONSTRAINTS,
  buildListingFilterParams,
  clampListingFilter,
  countActiveListingFilters,
  createListingFilterForm,
  readListingFilterParams,
  validateListingFilter,
} from '../../listings/models/listing';
import { getImageUrl, DEFAULT_LISTING_IMAGE, handleListingImageError } from '../../../shared/utils/imageUtils';
import { InfoTooltip } from '../../../shared/components/InfoTooltip';
import styles from './AdminDashboard.module.css';
import modalStyles from './AdminModals.module.css';

const PAGE_SIZE = 9;
const FILTER_FIELDS = ['title', 'type', 'id'];

export default function PendingApprovals() {
  const location = useLocation();
  const [searchParams, setSearchParams] = useSearchParams();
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
  const [actionLoading, setActionLoading] = useState(null);
  const [rejectTarget, setRejectTarget] = useState(null);
  const [rejectionReason, setRejectionReason] = useState('');
  const [rejectionError, setRejectionError] = useState('');
  const toast = useToast();

  // Filter params drive the request; page changes must not refetch the list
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

  const fetchPendingListings = useCallback(async (signal, paramsString = '') => {
    setLoading(true);
    try {
      const endpoint = paramsString ? `/listings/forapproval?${paramsString}` : '/listings/forapproval';
      const data = await apiClient(endpoint, signal ? { signal } : {});
      setListings(data);
      setLoadedParams(paramsString);
      setError(null);
    } catch (err) {
      if (err.name === 'AbortError') return;
      console.error("Failed to fetch pending approvals:", err);
      setListings([]);
      setLoadedParams(null);
      setError("Failed to load pending approvals.");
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

    fetchPendingListings(controller.signal, requestParamsString);
    return () => controller.abort();
  }, [normalizedFilter, filterValidationError, requestParamsString, fetchPendingListings, reloadCount]);

  // If listings shrink (e.g. after approval/rejection) and current page is out of bounds, adjust it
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

  const handleApprove = async ({ id, version }) => {
    setActionLoading({ id, type: 'approve' });
    try {
      // Refuse a listing the owner edited after it was loaded here
      await apiClient(`/listings/approve/${id}?version=${version}`, { method: 'POST' });
      toast.success('Listing approved successfully.');
      await fetchPendingListings(undefined, requestParamsString);
    } catch (err) {
      if (err.status === 409) {
        toast.error('This listing changed after you opened it. Review it again.');
        await fetchPendingListings(undefined, requestParamsString);
      } else {
        toast.error(err.message || 'Failed to approve listing.');
      }
    } finally {
      setActionLoading(null);
    }
  };

  const openRejectModal = (listing) => {
    setRejectTarget(listing);
    setRejectionReason('');
    setRejectionError('');
  };

  const closeRejectModal = () => {
    setRejectTarget(null);
    setRejectionReason('');
    setRejectionError('');
  };

  const handleReasonChange = (e) => {
    let value = e.target.value;
    if (value.length > LISTING_CONSTRAINTS.REJECTION_REASON_MAX) {
      value = value.slice(0, LISTING_CONSTRAINTS.REJECTION_REASON_MAX);
    }
    setRejectionReason(value);
    if (rejectionError) setRejectionError('');
  };

  const handleConfirmReject = async (e) => {
    e.preventDefault();
    const trimmed = rejectionReason.trim();
    if (!trimmed) {
      setRejectionError('Rejection reason is required.');
      return;
    }
    if (trimmed.length > LISTING_CONSTRAINTS.REJECTION_REASON_MAX) {
      setRejectionError(`Rejection reason cannot exceed ${LISTING_CONSTRAINTS.REJECTION_REASON_MAX} characters.`);
      return;
    }

    setActionLoading({ id: rejectTarget.id, type: 'reject' });
    setRejectionError('');
    try {
      await apiClient(`/listings/reject/${rejectTarget.id}`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ reason: trimmed })
      });
      toast.success('Listing rejected.');
      closeRejectModal();
      await fetchPendingListings(undefined, requestParamsString);
    } catch (err) {
      setRejectionError(err.message || 'Failed to reject listing.');
    } finally {
      setActionLoading(null);
    }
  };

  return (
    <div className={styles.container}>
      <div className={styles.header}>
        <h2 className={styles.title}>
          <ClipboardCheck className={styles.titleIcon} size={28} />
          Pending Listing Approvals
        </h2>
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
        title="Filter Pending Listings"
        idPrefix="pending-approvals-filter"
      />

      <div className={styles.grid}>
        {paginatedListings.map(l => {
          const hasImages = l.images && l.images.length > 0;
          const cardImageUrl = hasImages ? (getImageUrl(l.images[0]) || DEFAULT_LISTING_IMAGE) : DEFAULT_LISTING_IMAGE;
          return (
            <div key={l.id} className={styles.card}>
              <div className={styles.imageWrapper}>
                <Link to={`/listings/${l.id}`} state={{ from: pageFrom }} className={styles.imageLink} aria-label={`View details for ${l.title}`}>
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
                  <h3 className={styles.cardTitle} title={l.title}>{l.title}</h3>
                  <span className={styles.listingId} title="Listing ID">ID {l.id}</span>
                </div>
                <p className={styles.address} title={l.address}>
                  <MapPin size={16} className={styles.addressIcon} />
                  <span className={styles.addressText}>{l.address}</span>
                </p>

                <div className={styles.specs}>
                <span><strong>Rent:</strong> €{l.price}/mo</span>
                <span><strong>Size:</strong> {l.sizeM2} m²</span>
                <span><strong>Bedrooms:</strong> {l.bedrooms}</span>
                <span><strong>Bathrooms:</strong> {l.bathrooms}</span>
                <span><strong>Floor:</strong> {l.floor}</span>
                <span><strong>Year:</strong> {l.yearBuilt}</span>
              </div>

              <div className={styles.actions}>
                <button
                  onClick={() => handleApprove(l)}
                  disabled={actionLoading?.id === l.id}
                  className={styles.approveBtn}
                >
                  {actionLoading?.id === l.id && actionLoading?.type === 'approve' ? 'Approving...' : 'Approve Listing'}
                </button>
                <button
                  onClick={() => openRejectModal(l)}
                  disabled={actionLoading?.id === l.id}
                  className={styles.rejectBtn}
                >
                  Reject Listing
                </button>
                <Link
                  to={`/listings/${l.id}`}
                  state={{ from: pageFrom }}
                  className={styles.viewBtn}
                >
                  <Eye size={16} /> View Details
                </Link>
              </div>
            </div>
          </div>
        );
      })}
        {loading ? (
          <p className={styles.emptyState}>Loading pending approvals...</p>
        ) : error ? (
          <p className={styles.emptyState} style={{color: 'red'}}>{error}</p>
        ) : listings.length === 0 ? (
          <div className={styles.emptyState}>
            <p>
              {activeFiltersCount > 0
                ? 'No pending listings match your filters.'
                : 'No listings pending approval at this moment.'}
            </p>
            {activeFiltersCount > 0 && (
              <button
                type="button"
                onClick={handleFilterReset}
                className={styles.filterResetBtn}
                style={{ marginTop: '1rem' }}
              >
                <X size={18} /> Clear filters
              </button>
            )}
          </div>
        ) : null}
      </div>

      {!loading && !error && listings.length > 0 && (
        <Pagination
          currentPage={currentPage}
          totalItems={listings.length}
          pageSize={PAGE_SIZE}
          onPageChange={handlePageChange}
        />
      )}

      {rejectTarget && (
        <div className={modalStyles.modalOverlay}>
          <div className={modalStyles.modalCard}>
            <div className={modalStyles.modalHeader}>
              <h3>Reject Listing</h3>
              <button onClick={closeRejectModal} className={modalStyles.closeBtn} disabled={actionLoading?.id === rejectTarget.id}>&times;</button>
            </div>
            <div className={modalStyles.modalBody}>
              {rejectionError && <div className={modalStyles.error}>{rejectionError}</div>}
              <p className={modalStyles.instruction}>
                Please specify the reason for rejecting <strong>"{rejectTarget.title}"</strong>. The owner will see this feedback so they can correct and resubmit their listing.
              </p>
              <form onSubmit={handleConfirmReject}>
                <div className={modalStyles.formGroup}>
                  <label htmlFor="rejectionReasonInput" className={modalStyles.label}>
                    Reason for Rejection <span style={{ color: 'var(--color-danger, #ef4444)' }}>*</span>
                    <InfoTooltip text="This feedback is visible to the property owner to help them correct and resubmit their listing." />
                    <span style={{ fontWeight: 400, color: 'var(--text-secondary)', marginLeft: '0.5rem', fontSize: '0.8rem' }}>
                      (max {LISTING_CONSTRAINTS.REJECTION_REASON_MAX} characters)
                    </span>
                  </label>
                  <textarea
                    id="rejectionReasonInput"
                    className={modalStyles.input}
                    rows={4}
                    required
                    maxLength={LISTING_CONSTRAINTS.REJECTION_REASON_MAX}
                    placeholder="e.g. Please provide photos of all bedrooms and verify that the listed square footage matches official property documents."
                    value={rejectionReason}
                    onChange={handleReasonChange}
                    style={{ resize: 'vertical' }}
                    autoFocus
                  />
                  <div style={{
                    display: 'flex',
                    justifyContent: 'space-between',
                    fontSize: '0.8rem',
                    color: rejectionReason.length >= LISTING_CONSTRAINTS.REJECTION_REASON_MAX ? 'var(--color-danger, #ef4444)' : 'var(--text-secondary)',
                    marginTop: '0.25rem'
                  }}>
                    <span>
                      {rejectionReason.length >= LISTING_CONSTRAINTS.REJECTION_REASON_MAX
                        ? 'Maximum limit reached (500 characters)'
                        : `${LISTING_CONSTRAINTS.REJECTION_REASON_MAX - rejectionReason.length} characters remaining`}
                    </span>
                    <span>
                      {rejectionReason.length} / {LISTING_CONSTRAINTS.REJECTION_REASON_MAX}
                    </span>
                  </div>
                </div>
                <div className={modalStyles.modalFooter}>
                  <button
                    type="button"
                    onClick={closeRejectModal}
                    className={modalStyles.cancelBtn}
                    disabled={actionLoading?.id === rejectTarget.id}
                  >
                    Cancel
                  </button>
                  <button
                    type="submit"
                    className={modalStyles.dangerBtn}
                    disabled={actionLoading?.id === rejectTarget.id || !rejectionReason.trim() || rejectionReason.length > LISTING_CONSTRAINTS.REJECTION_REASON_MAX}
                  >
                    {actionLoading?.id === rejectTarget.id && actionLoading?.type === 'reject' ? 'Rejecting...' : 'Confirm Rejection'}
                  </button>
                </div>
              </form>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}

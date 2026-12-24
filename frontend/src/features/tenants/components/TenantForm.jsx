import React, { useState, useEffect } from 'react';
import { useParams, useNavigate, useLocation, Link } from 'react-router-dom';
import { useAuth } from '../../auth';
import { UserPlus, UserCheck, Phone, CheckCircle, ChevronRight, ArrowLeft, Info, FileText } from 'lucide-react';
import apiClient from '../../../shared/api/client';
import { useToast } from '../../../shared/components/Toast';
import { TENANT_CONSTRAINTS } from '../models/tenant';
import { InfoTooltip } from '../../../shared/components/InfoTooltip';
import { getBackLabel } from '../../../shared/utils/routeUtils';
import { isRoleAccessRevoked } from '../../../shared/utils/roleAccess';
import styles from './TenantForm.module.css';

export default function TenantForm() {
  const { listingId } = useParams();
  const { user, roles, refreshUser } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const toast = useToast();
  const fromListingDetail = location.state?.fromListingDetail;
  // The list page the user came from, passed by the page that linked here
  const returnTo = location.state?.from || '/listings';
  const returnLabel = getBackLabel(returnTo);
  const [formData, setFormData] = useState({ firstName: '', lastName: '', phoneNumber: '' });
  const [notes, setNotes] = useState('');
  const [loading, setLoading] = useState(false);
  const [alreadyApplied, setAlreadyApplied] = useState(false);
  const [rentingListingId, setRentingListingId] = useState(null);
  const [listingExternal, setListingExternal] = useState(null);
  const [listingLoadError, setListingLoadError] = useState(false);

  const handleBackToDetails = (e) => {
    e.preventDefault();
    if (fromListingDetail) {
      navigate(-1);
    } else {
      navigate(`/listings/${listingId}`, { replace: true, state: { from: returnTo } });
    }
  };

  const isTenant = roles.includes('TENANT');
  const hasOwnerProfile = Boolean(user?.hasOwnerProfile);
  const hasExistingProfile = isTenant || hasOwnerProfile;
  const tenantAccessRevoked = isRoleAccessRevoked(user, roles, 'TENANT');

  useEffect(() => {
    const controller = new AbortController();
    setListingExternal(null);
    setListingLoadError(false);

    if (!listingId) {
      setListingLoadError(true);
      return () => controller.abort();
    }

    apiClient(`/listings/${listingId}`, { signal: controller.signal })
      .then(data => {
        setListingExternal(Boolean(data?.external));
      })
      .catch(err => {
        if (err.name === 'AbortError') return;
        setListingLoadError(true);
      });

    return () => controller.abort();
  }, [listingId]);

  useEffect(() => {
    let active = true;
    if (isTenant && listingId) {
      apiClient('/tenant/applications')
        .then(data => {
          if (!active) return;
          if (data?.rentingListingId != null) {
            setRentingListingId(data.rentingListingId);
          }
          if (data?.appliedListingIds?.includes(Number(listingId))) {
            setAlreadyApplied(true);
          }
        })
        .catch(() => {});
    }
    return () => { active = false; };
  }, [listingId, isTenant]);

  const handleSubmit = async (e) => {
    e.preventDefault();
    if (listingExternal !== false || alreadyApplied || rentingListingId != null)
      return;
    setLoading(true);

    const requestOptions = {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
    };

    const payload = {};
    if (!hasExistingProfile) {
      payload.firstName = formData.firstName;
      payload.lastName = formData.lastName;
      payload.phoneNumber = formData.phoneNumber;
    }
    if (notes && notes.trim()) {
      payload.notes = notes.trim();
    }
    requestOptions.body = payload;

    try {
      await apiClient(`/tenant/rent/${listingId}`, requestOptions);
      if (!isTenant) await refreshUser();
      toast.success('Application submitted successfully!');
      navigate(returnTo);
    } catch (err) {
      const msg = err.message || 'Failed to submit application. Profile may already exist or there was a server error.';
      toast.error(msg);
      if (msg.toLowerCase().includes('already applied')) {
        setAlreadyApplied(true);
      }
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className={styles.container}>
      <div className={styles.topActions}>
        <a href={`/listings/${listingId}`} onClick={handleBackToDetails} className={styles.backLink}>
          <ArrowLeft size={18} /> Back to Property Details
        </a>
      </div>

      <div className={`${styles.card} ${styles.cardHover}`}>
        <div className={styles.header}>
          <h3 className={styles.title}>
            <UserPlus className={styles.titleIcon} size={28} />
            Tenant Rental Application
          </h3>
        </div>

        <div className={styles.body}>
          {listingLoadError ? (
            <div className={`${styles.alert} ${styles.alertDanger}`}>
              <Info size={22} style={{ flexShrink: 0, marginTop: '2px' }} />
              <div>
                <strong style={{ display: 'block', marginBottom: '0.25rem' }}>Listing Unavailable</strong>
                <span>Could not load listing details. The listing may not exist or there was a temporary error.</span>
                <div style={{ marginTop: '0.75rem' }}>
                  <Link to={returnTo} className={styles.backLinkBtn}>
                    {returnLabel}
                  </Link>
                </div>
              </div>
            </div>
          ) : listingExternal === null ? (
            <p style={{ textAlign: 'center', margin: '1.5rem 0', color: 'var(--text-secondary)' }}>
              Checking listing availability...
            </p>
          ) : listingExternal ? (
            <div className={`${styles.alert} ${styles.alertInfo}`}>
              <Info size={22} style={{ flexShrink: 0, marginTop: '2px' }} />
              <div>
                <strong style={{ display: 'block', marginBottom: '0.25rem' }}>External Listing</strong>
                <span>Imported from an external source. Applications are not accepted through DRAS.</span>
                <div style={{ marginTop: '0.75rem' }}>
                  <Link to={returnTo} className={styles.backLinkBtn}>
                    {returnLabel}
                  </Link>
                </div>
              </div>
            </div>
          ) : tenantAccessRevoked ? (
            <div className={`${styles.alert} ${styles.alertDanger}`}>
              <Info size={22} style={{ flexShrink: 0, marginTop: '2px' }} />
              <div>
                <strong style={{ display: 'block', marginBottom: '0.25rem' }}>Tenant Access Revoked</strong>
                <span>Your TENANT role was removed by an administrator. Contact an administrator to restore it.</span>
                <div style={{ marginTop: '0.75rem' }}>
                  <Link to={returnTo} className={styles.backLinkBtn}>
                    {returnLabel}
                  </Link>
                </div>
              </div>
            </div>
          ) : (
            <>
              {rentingListingId != null ? (
            <div className={`${styles.alert} ${styles.alertInfo}`}>
              <Info size={22} style={{ flexShrink: 0, marginTop: '2px' }} />
              <div>
                <strong style={{ display: 'block', marginBottom: '0.25rem' }}>Active Tenancy In Progress</strong>
                <span>
                  {rentingListingId === Number(listingId)
                    ? 'You are currently renting this property.'
                    : `You are currently renting another property (Property #${rentingListingId}). Platform rules permit renting only one property at a time.`}
                </span>
                <div style={{ marginTop: '0.75rem' }}>
                  <Link to={returnTo} className={styles.backLinkBtn}>
                    {returnLabel}
                  </Link>
                </div>
              </div>
            </div>
          ) : alreadyApplied ? (
            <div className={`${styles.alert} ${styles.alertInfo}`}>
              <Info size={22} style={{ flexShrink: 0, marginTop: '2px' }} />
              <div>
                <strong style={{ display: 'block', marginBottom: '0.25rem' }}>Application Already Submitted</strong>
                <span>You have already submitted a rental application for this listing. The owner will review it shortly.</span>
                <div style={{ marginTop: '0.75rem' }}>
                  <Link to={returnTo} className={styles.backLinkBtn}>
                    {returnLabel}
                  </Link>
                </div>
              </div>
            </div>
          ) : null}

          <form onSubmit={handleSubmit} className={styles.form}>
            {!hasExistingProfile ? (
              <>
                <div className={styles.sectionNotice}>
                  <p>
                    You need to create a Tenant Profile before applying. Please fill out your details below.
                    <InfoTooltip text="Your contact information is shared with the property owner to review your rental application." />
                  </p>
                </div>

                <div className={styles.formGrid}>
                  <div className={styles.formGroup}>
                    <label htmlFor="firstName" className={styles.label}>First Name</label>
                    <input
                      id="firstName"
                      type="text"
                      required
                      maxLength={TENANT_CONSTRAINTS.FIRST_NAME_MAX}
                      value={formData.firstName}
                      onChange={e => setFormData({...formData, firstName: e.target.value})}
                      className={styles.input}
                      placeholder="e.g. John"
                    />
                  </div>

                  <div className={styles.formGroup}>
                    <label htmlFor="lastName" className={styles.label}>Last Name</label>
                    <input
                      id="lastName"
                      type="text"
                      required
                      maxLength={TENANT_CONSTRAINTS.LAST_NAME_MAX}
                      value={formData.lastName}
                      onChange={e => setFormData({...formData, lastName: e.target.value})}
                      className={styles.input}
                      placeholder="e.g. Doe"
                    />
                  </div>

                  <div className={styles.formGroup}>
                    <label htmlFor="phoneNumber" className={styles.label}>
                      <Phone size={16} /> Phone Number
                      <InfoTooltip text="Contact phone number formatted with an international dial code (e.g. +30)." />
                    </label>
                    <input
                      id="phoneNumber"
                      type="tel"
                      required
                      minLength={TENANT_CONSTRAINTS.PHONE_MIN}
                      maxLength={TENANT_CONSTRAINTS.PHONE_MAX}
                      value={formData.phoneNumber}
                      onChange={e => setFormData({...formData, phoneNumber: e.target.value})}
                      className={styles.input}
                      placeholder="+30 690 1234567"
                      pattern={"^\\+?[0-9. \\(\\)\\-]{7,25}$"}
                      title="Enter a valid phone number (7-25 digits)"
                    />
                  </div>
                </div>
              </>
            ) : (
              <div className={styles.existingProfileMsg}>
                <div className={styles.iconCircle}>
                  <UserCheck size={32} color="#10b981" />
                </div>
                <h4>{isTenant ? 'Active Tenant Profile Found' : 'Existing Profile Found'}</h4>
                <p>We will use your existing profile details to submit this rental application.</p>
              </div>
            )}

            <div className={styles.formGroup} style={{ marginTop: '1.5rem' }}>
              <div className={styles.notesLabelRow}>
                <label htmlFor="notes" className={styles.label}>
                  <FileText size={16} /> Rental Notes / Message to Owner
                  <InfoTooltip text="Optional notes for the property owner (e.g. intended lease start date, occupancy, pet details, or a brief introduction)." />
                </label>
                <span className={styles.optionalBadge}>Optional</span>
              </div>
              <textarea
                id="notes"
                rows={4}
                maxLength={TENANT_CONSTRAINTS.NOTES_MAX}
                value={notes}
                onChange={e => setNotes(e.target.value)}
                className={styles.textarea}
                placeholder="Introduce yourself, mention your preferred move-in date, or add any notes for the owner (optional)..."
              />
              <div className={styles.charCount}>
                <span className={notes.length >= TENANT_CONSTRAINTS.NOTES_MAX ? styles.charCountLimit : ''}>
                  {notes.length} / {TENANT_CONSTRAINTS.NOTES_MAX} characters
                </span>
              </div>
            </div>

            <hr className={styles.divider} />

            <div className={styles.formActions}>
              <button
                type="submit"
                disabled={loading || alreadyApplied || rentingListingId != null}
                className={`${styles.btn} ${(alreadyApplied || rentingListingId != null) ? styles.btnDisabled : styles.btnSuccess}`}
              >
                {rentingListingId != null ? (
                  <>
                    <CheckCircle size={20} /> Currently Renting
                  </>
                ) : alreadyApplied ? (
                  <>
                    <CheckCircle size={20} /> Already Applied
                  </>
                ) : loading ? (
                  'Submitting...'
                ) : (
                  <>
                    <CheckCircle size={20} /> Confirm & Apply <ChevronRight size={18} />
                  </>
                )}
              </button>
            </div>
          </form>
            </>
          )}
        </div>
      </div>
    </div>
  );
}

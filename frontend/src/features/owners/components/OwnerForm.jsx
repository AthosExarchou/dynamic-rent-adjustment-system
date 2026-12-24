import React, { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Phone, CheckCircle, ChevronRight, Briefcase } from 'lucide-react';
import apiClient from '../../../shared/api/client';
import { useAuth } from '../../auth';
import { useToast } from '../../../shared/components/Toast';
import { OWNER_CONSTRAINTS } from '../models/owner';
import { InfoTooltip } from '../../../shared/components/InfoTooltip';
import { isRoleAccessRevoked } from '../../../shared/utils/roleAccess';
import styles from './OwnerForm.module.css';

export default function OwnerForm() {
  const { user, roles, refreshUser } = useAuth();
  const navigate = useNavigate();
  const toast = useToast();
  const [formData, setFormData] = useState({ firstName: '', lastName: '', phoneNumber: '' });
  const [loading, setLoading] = useState(false);
  const ownerAccessRevoked = isRoleAccessRevoked(user, roles, 'OWNER');
  const hasTenantProfile = Boolean(user?.hasTenantProfile);

  React.useEffect(() => {
    if (roles?.includes('OWNER')) {
      navigate('/listings/new', { replace: true });
    }
  }, [roles, navigate]);

  const handleUseExistingProfile = async () => {
    setLoading(true);
    try {
      await apiClient('/owner/new', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: { userId: user?.id }
      });
      await refreshUser();
      toast.success('Owner profile created using your existing profile details!');
      navigate('/listings/new', { replace: true });
    } catch (err) {
      toast.error(err.message || 'Failed to create owner profile. Please try again.');
    } finally {
      setLoading(false);
    }
  };

  const handleSubmit = async (e) => {
    e.preventDefault();
    setLoading(true);

    try {
      await apiClient(`/owner/new`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: { ...formData, userId: user?.id }
      });
      await refreshUser();
      toast.success('Owner profile created successfully!');
      navigate('/listings/new', { replace: true });
    } catch (err) {
      const errorMsg = err.message || 'Failed to create owner profile. Please check your details or you might already have one.';
      toast.error(errorMsg);
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className={styles.container}>
      <div className={`${styles.card} ${styles.cardHover}`}>
        <div className={styles.header}>
          <h3 className={styles.title}>
            <Briefcase className={styles.titleIcon} size={28} />
            Register as Owner
            <InfoTooltip
              className={styles.headerTooltip}
              text="An owner profile registers your contact details so prospective tenants and platform administrators can reach you regarding your listings."
            />
          </h3>
        </div>

        <div className={styles.body}>
          {ownerAccessRevoked ? (
            <div className={`${styles.alert} ${styles.alertDanger}`}>
              <strong style={{ display: 'block', marginBottom: '0.25rem' }}>Owner Access Revoked</strong>
              <span>Your OWNER role was removed by an administrator. Contact an administrator to restore it.</span>
            </div>
          ) : hasTenantProfile ? (
            <>
              <div className={styles.sectionNotice}>
                <p>An existing profile was found on your account. We will use its contact details to create your Owner profile.</p>
              </div>
              <div className={styles.formActions}>
                <button
                  type="button"
                  onClick={handleUseExistingProfile}
                  disabled={loading}
                  className={`${styles.btn} ${styles.btnSuccess}`}
                >
                  {loading ? (
                    'Submitting...'
                  ) : (
                    <>
                      <CheckCircle size={20} /> Continue as Owner <ChevronRight size={18} />
                    </>
                  )}
                </button>
              </div>
            </>
          ) : (
          <>
          <div className={styles.sectionNotice}>
            <p>Register as a property owner on DRAS to create and manage property listings.</p>
          </div>

          <form onSubmit={handleSubmit} className={styles.form}>
            <div className={styles.formGrid}>
              <div className={styles.formGroup}>
                <label htmlFor="ownerFirstName" className={styles.label}>First Name</label>
                <input
                  id="ownerFirstName"
                  type="text"
                  required
                  maxLength={OWNER_CONSTRAINTS.FIRST_NAME_MAX}
                  value={formData.firstName}
                  onChange={e => setFormData({...formData, firstName: e.target.value})}
                  className={styles.input}
                  placeholder="e.g. John"
                />
              </div>

              <div className={styles.formGroup}>
                <label htmlFor="ownerLastName" className={styles.label}>Last Name</label>
                <input
                  id="ownerLastName"
                  type="text"
                  required
                  maxLength={OWNER_CONSTRAINTS.LAST_NAME_MAX}
                  value={formData.lastName}
                  onChange={e => setFormData({...formData, lastName: e.target.value})}
                  className={styles.input}
                  placeholder="e.g. Doe"
                />
              </div>

              <div className={styles.formGroup}>
                <label htmlFor="ownerPhone" className={styles.label}>
                  <Phone size={16} /> Phone Number
                  <InfoTooltip text="Contact phone number formatted with an international dial code (e.g. +30)." />
                </label>
                <input
                  id="ownerPhone"
                  type="tel"
                  required
                  minLength={OWNER_CONSTRAINTS.PHONE_MIN}
                  maxLength={OWNER_CONSTRAINTS.PHONE_MAX}
                  value={formData.phoneNumber}
                  onChange={e => setFormData({...formData, phoneNumber: e.target.value})}
                  className={styles.input}
                  placeholder="+30 210 1234567"
                  pattern={"^\\+?[0-9. \\(\\)\\-]{7,25}$"}
                  title="Enter a valid phone number with 7-25 digits."
                />
              </div>
            </div>

            <hr className={styles.divider} />

            <div className={styles.formActions}>
              <button type="submit" disabled={loading} className={`${styles.btn} ${styles.btnSuccess}`}>
                {loading ? (
                  'Submitting...'
                ) : (
                  <>
                    <CheckCircle size={20} /> Create Owner Profile <ChevronRight size={18} />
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

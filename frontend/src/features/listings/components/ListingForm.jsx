import React, { useState, useEffect, useRef } from 'react';
import { useNavigate, useParams, useLocation, Link } from 'react-router-dom';
import { AlertCircle, Lock, UploadCloud, X, Check, AlertTriangle } from 'lucide-react';
import { useAuth } from '../../auth';
import apiClient from '../../../shared/api/client';
import { getSubmittedImages, LISTING_CONSTRAINTS, PROPERTY_TYPE_OPTIONS } from '../models/listing';
import { OWNER_CONSTRAINTS } from '../../owners/models/owner';
import PriceSuggestionWidget from './PriceSuggestionWidget';
import { getImageUrl, getListingImageFallback, prepareImageForUpload } from '../../../shared/utils/imageUtils';
import { ConfirmDialog } from '../../../shared/components/ConfirmDialog';
import { useToast } from '../../../shared/components/Toast';
import { Select } from '../../../shared/components/Select';
import { NumberInput } from '../../../shared/components/NumberInput';
import { InfoTooltip } from '../../../shared/components/InfoTooltip';
import styles from './ListingForm.module.css';

const PROPERTY_TYPE_CHOICES = PROPERTY_TYPE_OPTIONS.filter(({ value }) => value !== '');

const LEASE_TERM_OPTIONS = [
  { value: 'LONG_TERM', label: 'Long Term' },
  { value: 'SHORT_TERM', label: 'Short Term' },
  { value: 'INDEFINITE', label: 'Indefinite' },
  { value: 'FIXED_TERM', label: 'Fixed Term' },
  { value: 'OTHER', label: 'Other' },
];

// Statuses that an owner edit resets to PENDING, with the confirmation text for each
const RESET_CONFIRMATIONS = {
  APPROVED: {
    title: 'Reset to Pending Approval?',
    message: 'Saving changes to this approved listing will reset its status to PENDING. It will be temporarily removed from public searches while waiting for administrator re-approval. Do you want to proceed?',
  },
  REJECTED: {
    title: 'Re-submit for Approval?',
    message: 'Saving changes will reset this rejected listing to PENDING and submit it to the administrator for re-evaluation. Do you want to proceed?',
  },
  DISABLED: {
    title: 'Submit for Approval?',
    message: 'Saving changes to this disabled listing will set its status to PENDING. It will become public once an administrator approves it. Do you want to proceed?',
  },
};

/**
 * Shows a saved image from `src`, or a newly selected `file`. New photos appear
 * once they are shrunk, because drawing the full-size originals freezes the page.
 * `src` takes priority, so a fallback image replaces a file that failed to load.
 */
function PreviewImage({ src, file, alt, ...imgProps }) {
  const [fileUrl, setFileUrl] = useState(null);

  useEffect(() => {
    if (!file) return;
    let active = true;
    let url = null;
    prepareImageForUpload(file).then(prepared => {
      if (!active) return;
      url = URL.createObjectURL(prepared);
      setFileUrl(url);
    });
    return () => {
      active = false;
      if (url) URL.revokeObjectURL(url);
    };
  }, [file]);

  const shownSrc = src || fileUrl;
  return shownSrc ? <img src={shownSrc} alt={alt} {...imgProps} /> : null;
}

export default function ListingForm() {
  const { listingId } = useParams();
  const isEditMode = Boolean(listingId);
  const { user, roles, refreshUser } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const toast = useToast();
  const fileInputRef = useRef(null);
  const [formData, setFormData] = useState({
    title: '', subtitle: '', description: '', price: '', address: '',
    sizeM2: '', propertyType: 'APARTMENT', rentalDuration: 'LONG_TERM',
    floor: '', yearBuilt: '', bedrooms: '', bathrooms: '',
    firstName: '', lastName: '', phoneNumber: ''
  });
  const [images, setImages] = useState([]);
  const [uploadError, setUploadError] = useState('');
  const [isDragging, setIsDragging] = useState(false);
  const maxImages = 10;
  const [error, setError] = useState('');
  const [errorDetails, setErrorDetails] = useState([]);
  const [loading, setLoading] = useState(false);
  const [initialLoading, setInitialLoading] = useState(isEditMode);
  const [loadFailed, setLoadFailed] = useState(false);
  const [loadAttempt, setLoadAttempt] = useState(0);
  const [unauthorized, setUnauthorized] = useState(false);
  const [isRented, setIsRented] = useState(false);
  const [isExternal, setIsExternal] = useState(false);
  const [currentListingStatus, setCurrentListingStatus] = useState(null);
  const [rejectionReason, setRejectionReason] = useState('');
  const [listingVersion, setListingVersion] = useState(null);
  const [showConfirmModal, setShowConfirmModal] = useState(false);

  const isOwner = roles.includes('OWNER');
  // Return to the My Properties page the user came from
  const returnPath = location.state?.from || location.state?.listFrom;
  const backToMyListings = returnPath?.startsWith('/my-listings')
    ? returnPath
    : '/my-listings';
  const willResetToPending = isEditMode && !isRented && !roles.includes('ADMIN') && Boolean(RESET_CONFIRMATIONS[currentListingStatus]);

  useEffect(() => {
    if (!isEditMode) return;
    let active = true;
    setInitialLoading(true);
    // Clear data and errors from any previously loaded listing before the new fetch resolves
    setLoadFailed(false);
    setUnauthorized(false);
    setError('');
    setErrorDetails([]);
    setUploadError('');
    setImages([]);
    setIsRented(false);
    setIsExternal(false);
    setCurrentListingStatus(null);
    setRejectionReason('');
    setListingVersion(null);
    setShowConfirmModal(false);

    apiClient(`/listings/${listingId}`)
      .then((data) => {
        if (!active) return;
        if (data) {
          const isUserAdmin = roles.includes('ADMIN');
          const isListingOwner = user && data.owner && data.owner.userId === user.id;

          if (!isUserAdmin && !isListingOwner) {
            setUnauthorized(true);
            setError('You do not have permission to edit this listing because you are not its owner.');
            return;
          }

          if (data.external) {
            setIsExternal(true);
            return;
          }

          const isListingRented = Boolean(data.rented || data.status === 'RENTED');
          setIsRented(isListingRented);

          if (isListingRented) {
            setError('This listing has an active rental and cannot be edited.');
            return;
          }

          setCurrentListingStatus(data.status);
          setRejectionReason(data.rejectionReason || '');
          setListingVersion(data.version ?? null);
          setFormData({
            title: data.title || '',
            subtitle: data.subtitle || '',
            description: data.description || '',
            price: data.price != null ? String(data.price) : '',
            address: data.address || '',
            sizeM2: data.sizeM2 != null ? String(data.sizeM2) : '',
            propertyType: data.propertyType || 'APARTMENT',
            rentalDuration: data.rentalDuration || 'LONG_TERM',
            floor: data.floor != null ? String(data.floor) : '',
            yearBuilt: data.yearBuilt != null ? String(data.yearBuilt) : '',
            bedrooms: data.bedrooms != null ? String(data.bedrooms) : '',
            bathrooms: data.bathrooms != null ? String(data.bathrooms) : '',
            firstName: '',
            lastName: '',
            phoneNumber: ''
          });
          if (Array.isArray(data.images)) {
            setImages(data.images.map((path, idx) => ({
              id: `existing-${idx}-${path}`,
              type: 'existing',
              path: path,
              preview: getImageUrl(path)
            })));
          }
        } else {
          setLoadFailed(true);
        }
      })
      .catch((err) => {
        if (!active) return;
        setLoadFailed(true);
        setError(err.message || '');
      })
      .finally(() => {
        if (active) setInitialLoading(false);
      });

    return () => { active = false; };
  }, [listingId, isEditMode, user, roles, loadAttempt]);

  /** Clamps a numeric formData field to [min, max] when the input loses focus. */
  const clampField = (field, min, max) => () => {
    const num = Number(formData[field]);
    if (formData[field] === '' || isNaN(num)) return;
    const clamped = String(Math.min(Math.max(num, min), max));
    if (clamped !== formData[field]) setFormData(prev => ({ ...prev, [field]: clamped }));
  };

  const handleAddFiles = (newFiles) => {
    if (!newFiles || !newFiles.length) return;
    setUploadError('');

    if (images.length >= maxImages) {
      setUploadError(`Maximum of ${maxImages} property images reached.`);
      return;
    }

    const validTypes = ['image/jpeg', 'image/png', 'image/webp', 'image/gif'];
    const MAX_FILE_SIZE = 20 * 1024 * 1024; // 20 MB

    const filesArray = Array.from(newFiles);
    const oversized = filesArray.filter(f => f.size > MAX_FILE_SIZE);
    if (oversized.length > 0) {
      setUploadError(`Some files exceed the 20MB limit: ${oversized.map(f => f.name).join(', ')}`);
      return;
    }

    const incoming = filesArray.filter(f => validTypes.includes(f.type));
    if (!incoming.length) {
      setUploadError('Please select valid image files (JPG, PNG, WebP, or GIF).');
      return;
    }

    if (incoming.length < filesArray.length) {
      const skippedCount = filesArray.length - incoming.length;
      setUploadError(`${skippedCount} unsupported file(s) were skipped. Only JPG, PNG, WebP, or GIF are supported.`);
    }

    setImages(prev => {
      const remaining = maxImages - prev.length;
      if (remaining <= 0) return prev;
      const toAdd = incoming.slice(0, remaining).map(file => ({
        id: `file-${Date.now()}-${Math.random()}`,
        type: 'file',
        file,
        name: file.name
      }));
      return [...prev, ...toAdd];
    });
  };

  const handleImageLoadError = (index, event) => {
    const currentSrc = event?.target?.getAttribute('src') || event?.target?.src || '';

    setImages(prev => prev.map((item, idx) => {
      if (idx !== index) return item;

      const origin = item.fallbackOrigin || currentSrc;
      const attempt = item.fallbackAttempt || 0;
      const next = getListingImageFallback(origin, attempt);
      if (!next) return item;

      return {
        ...item,
        hasError: true,
        preview: next,
        fallbackOrigin: origin,
        fallbackAttempt: attempt + 1
      };
    }));
  };

  const handleRemoveImage = (indexToRemove) => {
    setImages(prev => prev.filter((_, idx) => idx !== indexToRemove));
  };

  const executeSubmit = async () => {
    setLoading(true);
    setError('');
    setErrorDetails([]);
    setUploadError('');

    const formDataPayload = new FormData();
    formDataPayload.append('title', formData.title);
    formDataPayload.append('subtitle', formData.subtitle || '');
    formDataPayload.append('description', formData.description || '');
    formDataPayload.append('price', formData.price);
    formDataPayload.append(
      'pricePerM2',
      String(Math.round(Number(formData.sizeM2) > 0 ? Number(formData.price) / Number(formData.sizeM2) : 0))
    );
    formDataPayload.append('address', formData.address);
    formDataPayload.append('sizeM2', formData.sizeM2);
    formDataPayload.append('propertyType', formData.propertyType);
    formDataPayload.append('rentalDuration', formData.rentalDuration);
    formDataPayload.append('floor', formData.floor != null ? formData.floor : '');
    formDataPayload.append('yearBuilt', formData.yearBuilt != null ? formData.yearBuilt : '');
    formDataPayload.append('bedrooms', formData.bedrooms != null ? formData.bedrooms : '');
    formDataPayload.append('bathrooms', formData.bathrooms != null ? formData.bathrooms : '');

    // Send the version the form was loaded with so the server can reject
    // a save that would overwrite another user's edit.
    if (isEditMode && listingVersion != null) {
      formDataPayload.append('version', String(listingVersion));
    }

    if (!isOwner && !isEditMode) {
      formDataPayload.append('firstName', formData.firstName || '');
      formDataPayload.append('lastName', formData.lastName || '');
      formDataPayload.append('phoneNumber', formData.phoneNumber || '');
    }

    const { paths, files } = getSubmittedImages(images);
    for (const path of paths) {
      formDataPayload.append('images', path);
    }
    for (const file of files) {
      formDataPayload.append('imageFiles', await prepareImageForUpload(file));
    }

    const endpoint = isEditMode ? `/listings/edit/${listingId}` : '/listings/new';

    try {
      await apiClient(endpoint, {
        method: 'POST',
        body: formDataPayload
      });
      if (refreshUser && !isEditMode) {
        await refreshUser();
      }
      if (isEditMode) {
        if (roles.includes('ADMIN')) {
          toast.success('Listing updated successfully.');
          navigate(
            `/listings/${listingId}`,
            location.state?.listFrom ? { state: { from: location.state.listFrom } } : undefined
          );
        } else {
          toast.success(
            willResetToPending
              ? 'Listing updated successfully! Your property is pending admin approval.'
              : 'Listing updated successfully.'
          );
          navigate(backToMyListings);
        }
      } else {
        toast.success('Listing created successfully! Awaiting admin approval.');
        navigate(backToMyListings);
      }
    } catch (err) {
      const errorMsg = err.message || (isEditMode ? 'Failed to update listing.' : 'Failed to submit listing. Please correct form validation errors.');
      setError(errorMsg);
      if (Array.isArray(err.details) && err.details.length > 0) {
        setErrorDetails(err.details);
      }
    } finally {
      setLoading(false);
    }
  };

  const handleSubmit = (e) => {
    e.preventDefault();
    setError('');
    setErrorDetails([]);

    if (willResetToPending) {
      setShowConfirmModal(true);
    } else {
      executeSubmit();
    }
  };

  if (unauthorized || (!isEditMode && roles.includes('ADMIN'))) {
    return (
      <div className={styles.container}>
        <div className={styles.card}>
          <h2 className={styles.title} style={{ color: '#dc3545' }}>Access Denied</h2>
          <p style={{ textAlign: 'center', color: '#666', padding: '1.5rem 0' }}>
            {error || 'Administrators are not permitted to create listings. You can only edit existing listings.'}
          </p>
        </div>
      </div>
    );
  }

  if (isRented || isExternal) {
    return (
      <div className={styles.container}>
        <div className={styles.card}>
          <h2 className={styles.title} style={{ color: 'var(--color-primary-600)', display: 'flex', alignItems: 'center', gap: '0.5rem' }}>
            <Lock size={26} /> Property Locked
          </h2>
          <div className={styles.noticeBanner} style={{ backgroundColor: '#eff6ff', borderColor: '#bfdbfe', color: '#1e40af' }}>
            <Lock className={styles.noticeIcon} size={22} style={{ color: '#2563eb' }} />
            {isExternal ? (
              <div>
                <strong>External Listing:</strong> This listing is imported from an external source and cannot be edited.
              </div>
            ) : (
              <div>
                <strong>Active Rental Agreement:</strong> This listing is currently rented and cannot be edited until the rental agreement concludes.
              </div>
            )}
          </div>
          <div style={{ textAlign: 'center', marginTop: '1.5rem' }}>
            <Link
              to={roles.includes('ADMIN') ? `/listings/${listingId}` : backToMyListings}
              state={roles.includes('ADMIN') && location.state?.listFrom ? { from: location.state.listFrom } : undefined}
              className={styles.backActionBtn}
              style={{ textDecoration: 'none', display: 'inline-block' }}
            >
              {roles.includes('ADMIN') ? 'Back to Property Details' : 'Back to My Properties'}
            </Link>
          </div>
        </div>
      </div>
    );
  }

  if (initialLoading) {
    return (
      <div className={styles.container}>
        <div className={styles.card}>
          <p style={{ textAlign: 'center', padding: '2rem' }}>Loading property details...</p>
        </div>
      </div>
    );
  }

  // Saving a form that never loaded would overwrite the listing and delete its photos
  if (loadFailed) {
    return (
      <div className={styles.container}>
        <div className={styles.card}>
          <h2 className={styles.title}>Edit Property Listing</h2>
          <div className={styles.error} role="alert">
            Failed to load property details for editing.{error && ` ${error}`}
          </div>
          <div style={{ textAlign: 'center' }}>
            <button
              type="button"
              onClick={() => setLoadAttempt(prev => prev + 1)}
              className={styles.backActionBtn}
            >
              Try again
            </button>
          </div>
        </div>
      </div>
    );
  }

  return (
    <div className={styles.container}>
      <div className={`${styles.card} ${styles.cardHover}`}>
        <h2 className={styles.title}>{isEditMode ? 'Edit Property Listing' : 'Submit Property Listing'}</h2>
        {currentListingStatus === 'REJECTED' && rejectionReason && (
          <div className={styles.rejectionBanner}>
            <AlertCircle className={styles.rejectionIcon} size={22} />
            <div>
              <strong>Administrator Feedback:</strong>
              <p className={styles.rejectionText}>{rejectionReason}</p>
            </div>
          </div>
        )}
        {willResetToPending && (
          <div className={styles.noticeBanner}>
            <AlertCircle className={styles.noticeIcon} size={22} />
            <div>
              <strong>Important Notice:</strong> This listing is currently <strong>{currentListingStatus}</strong>.
              Saving your changes will reset its status to <strong>PENDING</strong> and {currentListingStatus === 'DISABLED' ? 'keep it hidden from' : 'remove it from'} public search results until an administrator reviews and approves it.
            </div>
          </div>
        )}
        {error && (
          <div className={styles.error}>
            {errorDetails && errorDetails.length > 1 ? (
              <div>
                <div>Please resolve the following errors:</div>
                <ul style={{ marginTop: '0.5rem', marginBottom: 0, paddingLeft: '1.25rem' }}>
                  {errorDetails.map((detail, idx) => (
                    <li key={idx}>{detail}</li>
                  ))}
                </ul>
              </div>
            ) : (
              <div>{error}</div>
            )}
          </div>
        )}

        <form onSubmit={handleSubmit}>
          <div className={styles.formGroup}>
            <label htmlFor="title" className={styles.label}>Title</label>
            <input id="title" type="text" required maxLength={LISTING_CONSTRAINTS.TITLE_MAX} value={formData.title}
                   onChange={e => setFormData(
                       {...formData, title: e.target.value})} className={styles.input} placeholder="Modern 2BR near Downtown" />
          </div>

          <div className={styles.formGroup}>
            <label htmlFor="subtitle" className={styles.label}>Subtitle</label>
            <input id="subtitle" type="text" maxLength={LISTING_CONSTRAINTS.SUBTITLE_MAX} value={formData.subtitle}
                   onChange={e => setFormData(
                       {...formData, subtitle: e.target.value})} className={styles.input} placeholder="Optional subtitle details" />
          </div>

          <div className={styles.formGroup}>
            <label htmlFor="description" className={styles.label}>Description</label>
            <textarea id="description" rows="4" required maxLength={LISTING_CONSTRAINTS.DESCRIPTION_MAX} value={formData.description}
                      onChange={e => setFormData(
                          {...formData, description: e.target.value})} className={styles.textarea}></textarea>
          </div>

          <div className={styles.grid2}>
            <div>
              <label htmlFor="price" className={styles.label}>
                Rent / Month (€)
                <InfoTooltip text="Monthly base rental price requested for the property, excluding utility bills." />
              </label>
              <NumberInput
                id="price"
                required
                min={LISTING_CONSTRAINTS.PRICE_MIN}
                max={LISTING_CONSTRAINTS.PRICE_MAX}
                value={formData.price}
                onChange={e => setFormData(prev => ({ ...prev, price: e.target.value }))}
                onBlur={clampField('price', LISTING_CONSTRAINTS.PRICE_MIN, LISTING_CONSTRAINTS.PRICE_MAX)}
                className={styles.input}
              />
            </div>
            <div>
              <label htmlFor="sizeM2" className={styles.label}>
                Area Size (m²)
                <InfoTooltip text="Usable internal living area in square meters." />
              </label>
              <NumberInput
                id="sizeM2"
                required
                min={LISTING_CONSTRAINTS.SIZE_M2_MIN}
                max={LISTING_CONSTRAINTS.SIZE_M2_MAX}
                value={formData.sizeM2}
                onChange={e => setFormData(prev => ({ ...prev, sizeM2: e.target.value }))}
                onBlur={clampField('sizeM2', LISTING_CONSTRAINTS.SIZE_M2_MIN, LISTING_CONSTRAINTS.SIZE_M2_MAX)}
                className={styles.input}
              />
            </div>
          </div>

          <PriceSuggestionWidget
            formData={formData}
            onApplyPrice={(suggestedPrice) =>
              setFormData(prev => ({ ...prev, price: String(suggestedPrice) }))
            }
          />

          <div className={styles.formGroup}>
            <label htmlFor="address" className={styles.label}>Address</label>
            <input id="address" type="text" required maxLength={LISTING_CONSTRAINTS.ADDRESS_MAX} value={formData.address}
                   onChange={e => setFormData(
                       {...formData, address: e.target.value})} className={styles.input} placeholder="123 Main Street, Athens" />
          </div>

          <div className={styles.grid3}>
            <div>
              <label htmlFor="propertyType" className={styles.label}>Property Type</label>
              <Select
                id="propertyType"
                value={formData.propertyType}
                onChange={val => setFormData({ ...formData, propertyType: val })}
                options={PROPERTY_TYPE_CHOICES}
                className={styles.selectTrigger}
              />
            </div>
            <div>
              <label htmlFor="rentalDuration" className={styles.label}>
                Lease Term
                <InfoTooltip text="Indicates the preferred duration or structure of the lease agreement for this property." />
              </label>
              <Select
                id="rentalDuration"
                value={formData.rentalDuration}
                onChange={val => setFormData({ ...formData, rentalDuration: val })}
                options={LEASE_TERM_OPTIONS}
                className={styles.selectTrigger}
              />
            </div>
            <div>
              <label htmlFor="floor" className={styles.label}>
                Floor
                <InfoTooltip text="Use 0 for ground floor, negative numbers for basement levels, and positive numbers for upper floors." />
              </label>
              <NumberInput
                id="floor"
                required
                min={LISTING_CONSTRAINTS.FLOOR_MIN}
                max={LISTING_CONSTRAINTS.FLOOR_MAX}
                value={formData.floor}
                onChange={e => setFormData(prev => ({ ...prev, floor: e.target.value }))}
                onBlur={clampField('floor', LISTING_CONSTRAINTS.FLOOR_MIN, LISTING_CONSTRAINTS.FLOOR_MAX)}
                className={styles.input}
              />
            </div>
          </div>

          <div className={styles.grid3Last}>
            <div>
              <label htmlFor="bedrooms" className={styles.label}>Bedrooms</label>
              <NumberInput
                id="bedrooms"
                required
                min={LISTING_CONSTRAINTS.BEDROOMS_MIN}
                max={LISTING_CONSTRAINTS.BEDROOMS_MAX}
                value={formData.bedrooms}
                onChange={e => setFormData(prev => ({ ...prev, bedrooms: e.target.value }))}
                onBlur={clampField('bedrooms', LISTING_CONSTRAINTS.BEDROOMS_MIN, LISTING_CONSTRAINTS.BEDROOMS_MAX)}
                className={styles.input}
              />
            </div>
            <div>
              <label htmlFor="bathrooms" className={styles.label}>Bathrooms</label>
              <NumberInput
                id="bathrooms"
                required
                min={LISTING_CONSTRAINTS.BATHROOMS_MIN}
                max={LISTING_CONSTRAINTS.BATHROOMS_MAX}
                value={formData.bathrooms}
                onChange={e => setFormData(prev => ({ ...prev, bathrooms: e.target.value }))}
                onBlur={clampField('bathrooms', LISTING_CONSTRAINTS.BATHROOMS_MIN, LISTING_CONSTRAINTS.BATHROOMS_MAX)}
                className={styles.input}
              />
            </div>
            <div>
              <label htmlFor="yearBuilt" className={styles.label}>Year Built</label>
              <NumberInput
                id="yearBuilt"
                required
                min={1900}
                max={new Date().getFullYear()}
                value={formData.yearBuilt}
                onChange={e => setFormData(prev => ({ ...prev, yearBuilt: e.target.value }))}
                onBlur={clampField('yearBuilt', 1900, new Date().getFullYear())}
                className={styles.input}
              />
            </div>
          </div>

          {!isOwner && !isEditMode && (
            <div className={styles.ownerSection}>
              <h4 className={styles.ownerTitle}>
                Register Owner Profile
                <InfoTooltip text="Required for publishing listings so prospective tenants and administrators can contact the property owner." />
              </h4>
              <div className={styles.grid2}>
                <div>
                  <label htmlFor="firstName" className={styles.label}>First Name</label>
                  <input id="firstName" type="text" required maxLength={OWNER_CONSTRAINTS.FIRST_NAME_MAX} value={formData.firstName}
                         onChange={e => setFormData(
                             {...formData, firstName: e.target.value})} className={styles.input} />
                </div>
                <div>
                  <label htmlFor="lastName" className={styles.label}>Last Name</label>
                  <input id="lastName" type="text" required maxLength={OWNER_CONSTRAINTS.LAST_NAME_MAX} value={formData.lastName}
                         onChange={e => setFormData(
                             {...formData, lastName: e.target.value})} className={styles.input} />
                </div>
              </div>
              <div>
                <label htmlFor="phoneNumber" className={styles.label}>Phone Number</label>
                <input id="phoneNumber" type="tel" required
                       minLength={OWNER_CONSTRAINTS.PHONE_MIN}
                       maxLength={OWNER_CONSTRAINTS.PHONE_MAX}
                       pattern={"^\\+?[0-9. \\(\\)\\-]{7,25}$"}
                       title="Enter a valid phone number with 7-25 digits."
                       value={formData.phoneNumber}
                       onChange={e => setFormData(
                           {...formData, phoneNumber: e.target.value})} className={styles.input} placeholder="+30 690 1234567" />
              </div>
            </div>
          )}

          <div className={styles.formGroup}>
            <div className={styles.imagesHeader}>
              <label className={styles.label} style={{ marginBottom: 0 }}>
                Property Images ({images.length}/{maxImages})
              </label>
            </div>

            {images.length >= maxImages ? (
              <div className={styles.maxImagesNotice}>
                <Check size={16} /> Maximum of {maxImages} property images added. Remove any photo below to add different ones.
              </div>
            ) : (
              /* Drag & Drop File Upload Area */
              <>
                <div
                  className={`${styles.dropzone} ${isDragging ? styles.dropzoneActive : ''} ${uploadError ? styles.dropzoneError : ''}`}
                  onDragOver={(e) => {
                    e.preventDefault();
                    setIsDragging(true);
                  }}
                  onDragLeave={() => setIsDragging(false)}
                  onDrop={(e) => {
                    e.preventDefault();
                    setIsDragging(false);
                    if (e.dataTransfer.files) {
                      handleAddFiles(e.dataTransfer.files);
                    }
                  }}
                  onClick={() => {
                    setUploadError('');
                    fileInputRef.current?.click();
                  }}
                  role="button"
                  tabIndex={0}
                  onKeyDown={(e) => {
                    if (e.key === 'Enter' || e.key === ' ') {
                      setUploadError('');
                      fileInputRef.current?.click();
                    }
                  }}
                >
                  <input
                    type="file"
                    ref={fileInputRef}
                    onChange={(e) => {
                      if (e.target.files) {
                        handleAddFiles(e.target.files);
                      }
                      e.target.value = '';
                    }}
                    multiple
                    accept="image/jpeg,image/png,image/webp,image/gif"
                    style={{ display: 'none' }}
                  />
                  <UploadCloud size={36} className={styles.dropzoneIcon} />
                  <p className={styles.dropzoneTitle}>
                    Drag & drop property photos here, or <span className={styles.browseLink}>browse</span>
                  </p>
                  <p className={styles.dropzoneSubtitle}>
                    Supports JPG, PNG, WebP or GIF (maximum {maxImages} photos)
                  </p>
                </div>
                {uploadError && (
                  <p className={styles.uploadErrorMessage}>
                    <AlertCircle size={15} />
                    {uploadError}
                  </p>
                )}
              </>
            )}

            {/* Instant Thumbnail Previews Grid */}
            {images.length > 0 && (
              <div className={styles.previewGrid}>
                {images.map((item, index) => {
                  const isBroken = Boolean(item.hasError);
                  return (
                    <div
                      key={item.id || index}
                      className={`${styles.previewCard} ${isBroken ? styles.previewCardError : ''}`}
                    >
                      <PreviewImage
                        src={item.preview}
                        file={item.file}
                        alt={`Property preview ${index + 1}`}
                        className={`${styles.previewImage} ${isBroken ? styles.previewImageError : ''}`}
                        decoding="async"
                        onError={(e) => handleImageLoadError(index, e)}
                      />
                      {index === 0 && !isBroken && (
                        <span className={styles.coverBadge}>
                          <Check size={11} /> Cover
                        </span>
                      )}
                      {isBroken ? (
                        <span
                          className={styles.brokenBadge}
                          title={item.type === 'existing'
                            ? 'This photo could not be displayed. It is kept unless you remove it.'
                            : 'This file could not be read and will not be uploaded.'}
                        >
                          <AlertTriangle size={11} /> {item.type === 'existing' ? 'No preview' : 'Broken Image'}
                        </span>
                      ) : null}
                      <button
                        type="button"
                        onClick={() => handleRemoveImage(index)}
                        className={styles.removeImageBtn}
                        title="Remove this photo"
                        aria-label={`Remove photo ${index + 1}`}
                      >
                        <X size={14} />
                      </button>
                      <span className={styles.imageIndexBadge}>#{index + 1}</span>
                    </div>
                  );
                })}
              </div>
            )}
          </div>

          <button type="submit" disabled={loading} className={styles.submitBtn}>
            {loading ? (isEditMode ? 'Saving Changes...' : 'Submitting...') : (isEditMode ? 'Save Changes' : 'Submit Property')}
          </button>
        </form>
      </div>

      {showConfirmModal && (
        <ConfirmDialog
          title={RESET_CONFIRMATIONS[currentListingStatus]?.title}
          message={RESET_CONFIRMATIONS[currentListingStatus]?.message}
          confirmLabel="Confirm & Save"
          variant="warning"
          onConfirm={() => {
            setShowConfirmModal(false);
            executeSubmit();
          }}
          onCancel={() => setShowConfirmModal(false)}
        />
      )}
    </div>
  );
}

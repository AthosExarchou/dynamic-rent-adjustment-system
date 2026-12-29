import React, { Suspense, lazy } from 'react';
import { createBrowserRouter, useRouteError, useParams } from 'react-router-dom';
import ProtectedRoute from '../../shared/components/ProtectedRoute';
import MainLayout from '../../shared/layouts/MainLayout';
import styles from './Loading.module.css';

// Lazy load all feature components so the pages load faster
const LandingPage = lazy(() => import('../../features/public/components/LandingPage'));
const AboutPage = lazy(() => import('../../features/public/components/AboutPage'));
const ContactPage = lazy(() => import('../../features/public/components/ContactPage'));
const PrivacyPolicy = lazy(() => import('../../features/public/components/PrivacyPolicy'));
const TermsOfService = lazy(() => import('../../features/public/components/TermsOfService'));
const NotFoundPage = lazy(() => import('../../features/public/components/NotFoundPage'));

const LoginForm = lazy(() => import('../../features/auth/components/LoginForm'));
const RegisterForm = lazy(() => import('../../features/auth/components/RegisterForm'));
const ForgotPassword = lazy(() => import('../../features/auth/components/ForgotPassword'));

const ListingList = lazy(() => import('../../features/listings/components/ListingList'));
const ListingDetail = lazy(() => import('../../features/listings/components/ListingDetail'));
const ListingForm = lazy(() => import('../../features/listings/components/ListingForm'));
const MyListings = lazy(() => import('../../features/listings/components/MyListings'));
const ListingApplications = lazy(() => import('../../features/listings/components/ListingApplications'));
const FavouritesPage = lazy(() => import('../../features/favourites/components/FavouritesPage'));

const Profile = lazy(() => import('../../features/users/components/Profile'));
const ProfileEditForm = lazy(() => import('../../features/users/components/ProfileEditForm'));
const ChangePasswordForm = lazy(() => import('../../features/users/components/ChangePasswordForm'));
const DeleteAccountConfirm = lazy(() => import('../../features/users/components/DeleteAccountConfirm'));

const UserManagement = lazy(() => import('../../features/admin/components/UserManagement'));
const PendingApprovals = lazy(() => import('../../features/admin/components/PendingApprovals'));
const SystemStatus = lazy(() => import('../../features/admin/components/SystemStatus'));
const MacroTrendsDashboard = lazy(() => import('../../features/analytics/components/MacroTrendsDashboard'));

const TenantForm = lazy(() => import('../../features/tenants/components/TenantForm'));
const MyApplications = lazy(() => import('../../features/tenants/components/MyApplications'));
const OwnerForm = lazy(() => import('../../features/owners/components/OwnerForm'));

// Professional loading fallback
const PageLoader = () => (
  <div className={styles.loaderContainer}>
    <div className={styles.spinner}></div>
  </div>
);

// Wrapper to apply Suspense to a route component
const withSuspense = (Component) => (
  <Suspense fallback={<PageLoader />}>
    <Component />
  </Suspense>
);

// Remount the listing form when the route changes so create/edit state and
// previously loaded listing data never leak between listings.
const ListingFormRoute = () => {
  const { listingId } = useParams();
  return <ListingForm key={listingId ?? 'new'} />;
};

const CHUNK_RELOAD_KEY = 'dras_chunk_reload_at';
const CHUNK_RELOAD_INTERVAL_MS = 60 * 1000;
let reloadingForChunk = false;

// A deploy removes the old page files, so an open tab can fail to load a page
window.addEventListener('vite:preloadError', () => {
  if (reloadingForChunk)
    return;
  try {
    const lastReload = Number(sessionStorage.getItem(CHUNK_RELOAD_KEY)) || 0;
    if (Date.now() - lastReload < CHUNK_RELOAD_INTERVAL_MS)
      return;
    sessionStorage.setItem(CHUNK_RELOAD_KEY, String(Date.now()));
  } catch {
    return;
  }
  reloadingForChunk = true;
  window.location.reload();
});

const GlobalErrorBoundary = () => {
  const error = useRouteError();

  if (reloadingForChunk) {
    return <PageLoader />;
  }

  return (
    <div style={{ padding: '4rem 2rem', textAlign: 'center', fontFamily: 'system-ui' }}>
      <h2 style={{ marginBottom: '1rem' }}>Oops! Something went wrong.</h2>
      <p style={{ color: '#666', marginBottom: '2rem', wordBreak: 'break-word', overflowWrap: 'anywhere', maxWidth: '600px', margin: '0 auto 2rem' }}>
        {error?.message || "An unexpected error occurred."}
      </p>
      <button
        onClick={() => window.location.href = '/'}
        style={{ padding: '0.5rem 1.5rem', backgroundColor: 'var(--color-primary-600)', color: '#fff', border: 'none', borderRadius: '4px', cursor: 'pointer' }}
      >
        Return to Home
      </button>
    </div>
  );
};

export const router = createBrowserRouter([
  {
    path: '/',
    element: <MainLayout />,
    errorElement: <GlobalErrorBoundary />,
    children: [
      // Public Routes
      { index: true, element: withSuspense(LandingPage) },
      { path: 'about', element: withSuspense(AboutPage) },
      { path: 'contact', element: withSuspense(ContactPage) },
      { path: 'privacy', element: withSuspense(PrivacyPolicy) },
      { path: 'terms', element: withSuspense(TermsOfService) },
      { path: 'listings', element: withSuspense(ListingList) },
      { path: 'listings/:id', element: withSuspense(ListingDetail) },
      { path: 'favourites', element: withSuspense(FavouritesPage) },
      { path: 'login', element: withSuspense(LoginForm) },
      { path: 'register', element: withSuspense(RegisterForm) },
      { path: 'forgot-password', element: withSuspense(ForgotPassword) },

      // Protected User Routes
      { path: 'profile', element: <ProtectedRoute>{withSuspense(Profile)}</ProtectedRoute> },
      { path: 'profile/edit', element: <ProtectedRoute>{withSuspense(ProfileEditForm)}</ProtectedRoute> },
      { path: 'profile/password', element: <ProtectedRoute>{withSuspense(ChangePasswordForm)}</ProtectedRoute> },
      { path: 'profile/delete', element: <ProtectedRoute>{withSuspense(DeleteAccountConfirm)}</ProtectedRoute> },
      { path: 'owner/new', element: <ProtectedRoute>{withSuspense(OwnerForm)}</ProtectedRoute> },
      { path: 'listings/new', element: <ProtectedRoute requiredRole="OWNER">{withSuspense(ListingFormRoute)}</ProtectedRoute> },
      { path: 'listings/edit/:listingId', element: <ProtectedRoute requiredRole={['OWNER', 'ADMIN']}>{withSuspense(ListingFormRoute)}</ProtectedRoute> },
      { path: 'tenant/rent/:listingId', element: <ProtectedRoute>{withSuspense(TenantForm)}</ProtectedRoute> },
      { path: 'my-applications', element: <ProtectedRoute requiredRole="TENANT">{withSuspense(MyApplications)}</ProtectedRoute> },

      // Owner Routes
      { path: 'my-listings', element: <ProtectedRoute requiredRole="OWNER">{withSuspense(MyListings)}</ProtectedRoute> },
      { path: 'my-listings/:listingId/apps', element: <ProtectedRoute requiredRole="OWNER">{withSuspense(ListingApplications)}</ProtectedRoute> },

      // Market Intelligence & Macro Trends (Owner & Admin)
      { path: 'market-trends', element: <ProtectedRoute requiredRole={['ADMIN', 'OWNER']}>{withSuspense(MacroTrendsDashboard)}</ProtectedRoute> },

      // Admin Routes
      { path: 'admin/users', element: <ProtectedRoute requiredRole="ADMIN">{withSuspense(UserManagement)}</ProtectedRoute> },
      { path: 'admin/approvals', element: <ProtectedRoute requiredRole="ADMIN">{withSuspense(PendingApprovals)}</ProtectedRoute> },
      { path: 'admin/system', element: <ProtectedRoute requiredRole="ADMIN">{withSuspense(SystemStatus)}</ProtectedRoute> },

      // Catch-all (404 Not Found)
      { path: '*', element: withSuspense(NotFoundPage) }
    ]
  }
]);

export default router;

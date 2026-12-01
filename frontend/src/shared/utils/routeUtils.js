import { matchPath } from 'react-router-dom';

/**
 * List of registered navigable route patterns in the application.
 * Excludes intermediate/grouping segments that are not standalone pages and the catch-all wildcard.
 */
export const NAVIGABLE_ROUTES = [
  '/',
  '/about',
  '/contact',
  '/privacy',
  '/terms',
  '/listings',
  '/listings/:id',
  '/favourites',
  '/listings/new',
  '/listings/edit/:listingId',
  '/login',
  '/register',
  '/forgot-password',
  '/profile',
  '/profile/edit',
  '/profile/password',
  '/profile/delete',
  '/owner/new',
  '/tenant/rent/:listingId',
  '/my-applications',
  '/my-listings',
  '/my-listings/:listingId/apps',
  '/market-trends',
  '/admin/users',
  '/admin/approvals',
  '/admin/system',
];

/**
 * Checks whether a given pathname corresponds to a registered navigable route.
 * @param {string} pathname - Path to validate (e.g., '/my-listings/6')
 * @returns {boolean} - True if navigable, false if it would hit 404 or an unroutable state.
 */
export const isNavigablePath = (pathname) => {
  if (!pathname) return false;
  return NAVIGABLE_ROUTES.some((pattern) => matchPath({ path: pattern, end: true }, pathname) !== null);
};

/**
 * Label for a link that returns to the list page a user came from.
 * @param {string} path
 * @returns {string}
 */
export const getBackLabel = (path) => {
  if (path.startsWith('/my-listings')) return 'Back to My Properties';
  if (path.startsWith('/my-applications')) return 'Back to My Applications';
  if (path.startsWith('/favourites')) return 'Back to Favourites';
  if (path.startsWith('/admin/approvals')) return 'Back to Approval Queue';
  return 'Back to Listings';
};

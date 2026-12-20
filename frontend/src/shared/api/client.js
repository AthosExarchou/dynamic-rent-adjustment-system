/**
 * Centralized API client for communicating with the DRAS backend.
 *
 * All feature-level `api/` modules should import this client
 * rather than calling fetch() directly, to ensure consistent
 * base URL, credentials, headers, and error handling.
 */

import config from '../../config';
import NProgress from 'nprogress';
import 'nprogress/nprogress.css';

NProgress.configure({ showSpinner: true });

let activeRequests = 0;

const API_BASE_URL = config.apiBaseUrl;

/**
 * Wrapper around fetch() pre-configured for the DRAS backend.
 *
 * - Automatically prepends the API base URL.
 * - Sends credentials (cookies/session) with every request.
 * - Sets JSON content-type for non-GET requests.
 * - Throws on non-2xx responses with a parsed error message.
 *
 * @param {string} endpoint - Path relative to the API base (e.g. '/listings')
 * @param {RequestInit} [options={}] - Standard fetch options (method, body, headers, etc.)
 * @returns {Promise<any>} Parsed JSON response body
 */
async function apiClient(endpoint, options = {}) {
  const { headers: customHeaders, body, ...restOptions } = options;

  const headers = {
    ...customHeaders,
  };

  /* Set JSON content-type for requests with a body */
  if (body && !(body instanceof FormData) && !headers['Content-Type']) {
    headers['Content-Type'] = 'application/json';
  }

  // Extract CSRF token and append it
  const method = (restOptions.method || 'GET').toUpperCase();
  if (['POST', 'PUT', 'DELETE', 'PATCH'].includes(method)) {
    const match = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN-DRAS=([^;]*)/);
    if (match && match[1]) {
      headers['X-XSRF-TOKEN'] = decodeURIComponent(match[1]);
    }
  }

  const fetchConfig = {
    ...restOptions,
    headers,
    credentials: 'include', // send session cookies cross-origin
  };

  if (body) {
    fetchConfig.body = (body instanceof FormData || typeof body === 'string')
      ? body
      : JSON.stringify(body);
  }

  activeRequests++;
  if (activeRequests === 1) {
    NProgress.start();
  }

  try {
    const response = await fetch(`${API_BASE_URL}${endpoint}`, fetchConfig);

    if (!response.ok) {
      let errorMessage = `API Error: ${response.status} ${response.statusText}`;
      let errorDetails = null;
      let errorBody = null;

      try {
        errorBody = await response.json();

        const formatDetail = (d) => {
          if (typeof d === 'string') return d;
          if (d && typeof d === 'object') {
            const msg = d.defaultMessage || d.message;
            if (d.field && msg) {
              return `${d.field}: ${msg}`;
            }
            return msg || (d.field ? `${d.field} is invalid` : JSON.stringify(d));
          }
          return String(d);
        };

        if (Array.isArray(errorBody.details) && errorBody.details.length > 0) {
          errorDetails = errorBody.details.map(formatDetail).filter(Boolean);
        } else if (typeof errorBody.details === 'string') {
          errorDetails = [errorBody.details];
        } else if (Array.isArray(errorBody.errors) && errorBody.errors.length > 0) {
          errorDetails = errorBody.errors.map(formatDetail).filter(Boolean);
        } else if (errorBody.errors && typeof errorBody.errors === 'object') {
          errorDetails = Object.entries(errorBody.errors).map(([field, msg]) => `${field}: ${msg}`);
        } else if (Array.isArray(errorBody.fieldErrors) && errorBody.fieldErrors.length > 0) {
          errorDetails = errorBody.fieldErrors.map(formatDetail).filter(Boolean);
        }

        const baseMessage = errorBody.message || errorBody.error;

        if (errorDetails && errorDetails.length > 0) {
          if (errorDetails.length === 1) {
            errorMessage = errorDetails[0];
          } else {
            const detailText = errorDetails.join(', ');
            if (baseMessage && baseMessage.toLowerCase() !== 'validation failed' && baseMessage.toLowerCase() !== 'bad request') {
              errorMessage = `${baseMessage}: ${detailText}`;
            } else {
              errorMessage = `Validation failed: ${detailText}`;
            }
          }
        } else if (baseMessage) {
          errorMessage = baseMessage;
        }
      } catch {
        /* Response body is not JSON - use default message */
      }

      const error = new Error(errorMessage);
      error.status = response.status;
      if (errorBody?.code) {
        error.code = errorBody.code;
      }
      if (errorDetails) {
        error.details = errorDetails;
      }
      if (errorBody) {
        error.body = errorBody;
      }
      if (error.code === 'ACCOUNT_DISABLED' && typeof window !== 'undefined') {
        window.dispatchEvent(new CustomEvent('dras:account-disabled', {
          detail: { message: errorMessage },
        }));
      }
      if (error.code === 'SESSION_EXPIRED' && typeof window !== 'undefined') {
        window.dispatchEvent(new CustomEvent('dras:session-expired'));
      }
      throw error;
    }

    /* Handle 204 No Content */
    if (response.status === 204) {
      return null;
    }

    const contentType = response.headers.get('content-type');
    if (contentType && contentType.includes('application/json')) {
      return response.json();
    }

    return response.text();
  } finally {
    activeRequests--;
    if (activeRequests === 0) {
      NProgress.done();
    }
  }
}

export default apiClient;

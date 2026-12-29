import React, { createContext, useContext, useState, useEffect, useCallback, useMemo } from 'react';
import apiClient from '../../../shared/api/client';

/**
 * Authentication Context for the DRAS frontend.
 *
 * This context provides:
 * - `user`       - The current authenticated user object, or null.
 * - `roles`      - Array of role name strings (e.g. ['USER', 'OWNER']).
 * - `isLoading`  - True while initial auth check is in progress.
 * - `isAuthenticated` - True when `user` is loaded and has account access.
 * - `loggedOut`  - True from `logout()` until the next login. False when a session expires.
 * - `login(email, password)` - Authenticates and sets user state.
 * - `logout()`   - Ends session and clears user state. Throws and keeps the user if the request fails.
 *                  Pass `{ force: true }` to clear anyway when the server already ended the session.
 * - `hasRole(roleName)` - Check if user has a specific role.
 * - `refreshUser()` - Reload the user state from the server.
 */

const AuthContext = createContext(null);

const ACCOUNT_REVOKED_MESSAGE =
  'Your account access was revoked by an administrator. Contact an administrator to restore it.';

function userHasAccountAccess(user) {
  const roles = user?.roles?.map((r) => (typeof r === 'string' ? r : r.name)) || [];
  return roles.includes('USER') || roles.includes('ADMIN');
}

/* True when the server says there is no usable session. Network and 5xx errors say nothing about it. */
function isSessionEnded(error) {
  return error?.status === 401 || error?.code === 'ACCOUNT_DISABLED';
}

export function AuthProvider({ children }) {
  const [user, setUser] = useState(null);
  const [isLoading, setIsLoading] = useState(true);
  const [loggedOut, setLoggedOut] = useState(false);
  const [accountRevokedMessage, setAccountRevokedMessage] = useState(null);

  const clearAccountRevokedMessage = useCallback(() => {
    setAccountRevokedMessage(null);
  }, []);

  useEffect(() => {
    const handleAccountDisabled = (event) => {
      setUser(null);
      setAccountRevokedMessage(event.detail?.message || ACCOUNT_REVOKED_MESSAGE);
    };
    const handleSessionExpired = () => {
      // Keep the revoked message. Requests sent after a revocation also report an expired session.
      setUser(null);
    };
    window.addEventListener('dras:account-disabled', handleAccountDisabled);
    window.addEventListener('dras:session-expired', handleSessionExpired);
    return () => {
      window.removeEventListener('dras:account-disabled', handleAccountDisabled);
      window.removeEventListener('dras:session-expired', handleSessionExpired);
    };
  }, []);

  const checkSession = useCallback(async (signal) => {
    try {
      const currentUser = await apiClient('/auth/me', signal ? { signal } : {});
      if (signal?.aborted)
        return;
      if (!currentUser || typeof currentUser !== 'object' || Array.isArray(currentUser)) {
        setUser(null);
        return;
      }
      if (!userHasAccountAccess(currentUser)) {
        setUser(null);
        setAccountRevokedMessage(ACCOUNT_REVOKED_MESSAGE);
        return;
      }
      setUser(currentUser);
      setAccountRevokedMessage(null);
    } catch (err) {
      if (err.name === 'AbortError' || signal?.aborted)
        return;
      if (err?.code === 'ACCOUNT_DISABLED') {
        setAccountRevokedMessage(err.message || ACCOUNT_REVOKED_MESSAGE);
      }
      if (isSessionEnded(err)) {
        setUser(null);
      }
    } finally {
      if (!signal?.aborted) {
        setIsLoading(false);
      }
    }
  }, []);

  /* Check if user has an active session on mount */
  useEffect(() => {
    const controller = new AbortController();
    checkSession(controller.signal);
    return () => controller.abort();
  }, [checkSession]);

  const refreshUser = useCallback(async () => {
    await checkSession();
  }, [checkSession]);

  const register = useCallback(async (username, email, password) => {
    const formData = new FormData();
    formData.append('username', username);
    formData.append('email', email);
    formData.append('password', password);

    const result = await apiClient('/saveUser', {
      method: 'POST',
      body: formData,
    });
    return result;
  }, []);

  const login = useCallback(async (email, password) => {
    // Expected: POST /auth/login { email, password } -> User JSON + session cookie
    try {
      const loggedInUser = await apiClient('/auth/login', {
        method: 'POST',
        body: { email, password },
      });
      if (!userHasAccountAccess(loggedInUser)) {
        const error = new Error(ACCOUNT_REVOKED_MESSAGE);
        error.code = 'ACCOUNT_DISABLED';
        setUser(null);
        setAccountRevokedMessage(ACCOUNT_REVOKED_MESSAGE);
        throw error;
      }
      setAccountRevokedMessage(null);
      setUser(loggedInUser);
      setLoggedOut(false);
      return loggedInUser;
    } catch (err) {
      if (err?.code === 'ACCOUNT_DISABLED') {
        setAccountRevokedMessage(err.message || ACCOUNT_REVOKED_MESSAGE);
      }
      throw err;
    }
  }, []);

  const logout = useCallback(async ({ force = false } = {}) => {
    // Set before the request, because an expired session clears the user during it
    setLoggedOut(true);
    try {
      await apiClient('/auth/logout', { method: 'POST' });
    } catch (err) {
      if (!force && !isSessionEnded(err)) {
        setLoggedOut(false);
        throw new Error('Sign out failed. You are still signed in. Try again.');
      }
    }
    try {
      if (user?.id) {
        localStorage.removeItem(`dras_user_favourites_${user.id}`);
      }
      localStorage.removeItem('dras_guest_favourites');
      localStorage.removeItem('dras_favourites');
    } catch {
      /* Ignore localStorage errors */
    }
    setUser(null);
    setAccountRevokedMessage(null);
  }, [user]);

  // Memoize `roles` so it has a stable reference between renders
  const roles = useMemo(
    () => user?.roles?.map((r) => (typeof r === 'string' ? r : r.name)) || [],
    [user]
  );

  const hasAccountAccess = useMemo(
    () => roles.includes('USER') || roles.includes('ADMIN'),
    [roles]
  );

  const hasRole = useCallback(
    (roleName) => roles.includes(roleName),
    [roles]
  );

  const value = {
    user,
    roles,
    hasAccountAccess,
    accountRevokedMessage,
    clearAccountRevokedMessage,
    isLoading,
    isAuthenticated: user !== null && hasAccountAccess,
    loggedOut,
    register,
    login,
    logout,
    hasRole,
    refreshUser,
  };

  return (
    <AuthContext.Provider value={value}>
      {children}
    </AuthContext.Provider>
  );
}

/**
 * Hook to access authentication state and actions.
 * Must be used within an <AuthProvider>.
 */
export function useAuth() {
  const context = useContext(AuthContext);
  if (!context) {
    throw new Error('useAuth must be used within an <AuthProvider>');
  }
  return context;
}

export default AuthContext;

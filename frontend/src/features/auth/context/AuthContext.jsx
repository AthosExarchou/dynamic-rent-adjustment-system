import React, { createContext, useContext, useState, useEffect, useCallback, useMemo } from 'react';
import apiClient from '../../../shared/api/client';

/**
 * Authentication Context for the DRAS frontend.
 *
 * This context provides:
 * - `user`       - The current authenticated user object, or null.
 * - `roles`      - Array of role name strings (e.g. ['USER', 'OWNER']).
 * - `isLoading`  - True while initial auth check is in progress.
 * - `isAuthenticated` - Shorthand for user !== null.
 * - `login(email, password)` - Authenticates and sets user state.
 * - `logout()`   - Ends session and clears user state.
 * - `hasRole(roleName)` - Check if user has a specific role.
 * - `refreshUser()` - Reload the user state from the server.
 */

const AuthContext = createContext(null);

export function AuthProvider({ children }) {
  const [user, setUser] = useState(null);
  const [isLoading, setIsLoading] = useState(true);

  const checkSession = useCallback(async (signal) => {
    try {
      const currentUser = await apiClient('/auth/me', signal ? { signal } : {});
      if (signal?.aborted)
        return;
      setUser(currentUser);
    } catch (err) {
      if (err.name === 'AbortError' || signal?.aborted)
        return;
      setUser(null);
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
    const loggedInUser = await apiClient('/auth/login', {
      method: 'POST',
      body: { email, password },
    });
    setUser(loggedInUser);
    return loggedInUser;
  }, []);

  const logout = useCallback(async () => {
    try {
      await apiClient('/auth/logout', { method: 'POST' });
    } catch {
      /* Proceed with client-side cleanup regardless */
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
  }, [user]);

  // Memoize `roles` so it has a stable reference between renders
  const roles = useMemo(
    () => user?.roles?.map((r) => (typeof r === 'string' ? r : r.name)) || [],
    [user]
  );

  const hasRole = useCallback(
    (roleName) => roles.includes(roleName),
    [roles]
  );

  const value = {
    user,
    roles,
    isLoading,
    isAuthenticated: user !== null,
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

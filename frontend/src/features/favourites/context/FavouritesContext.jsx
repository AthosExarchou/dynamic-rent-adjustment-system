import React, { createContext, useContext, useState, useEffect, useCallback, useMemo, useRef } from 'react';
import apiClient from '../../../shared/api/client';
import { useAuth } from '../../auth';
import { useToast } from '../../../shared/components/Toast';

const FavouritesContext = createContext(null);

const GUEST_STORAGE_KEY = 'dras_guest_favourites';
const USER_STORAGE_PREFIX = 'dras_user_favourites_';
const LEGACY_STORAGE_KEY = 'dras_favourites';

// Clean up legacy un-scoped storage key if present
try {
  localStorage.removeItem(LEGACY_STORAGE_KEY);
} catch {
  // ignore
}

export const getGuestFavouriteIds = () => {
  try {
    const raw = localStorage.getItem(GUEST_STORAGE_KEY);
    return raw ? JSON.parse(raw) : [];
  } catch (err) {
    console.error('Failed to parse guest favourites from localStorage', err);
    return [];
  }
};

export const setGuestFavouriteIds = (ids) => {
  try {
    if (!ids || ids.length === 0) {
      localStorage.removeItem(GUEST_STORAGE_KEY);
    } else {
      localStorage.setItem(GUEST_STORAGE_KEY, JSON.stringify(ids));
    }
  } catch (err) {
    console.error('Failed to store guest favourites in localStorage', err);
  }
};

const updateGuestFavourite = (listingId, saved) => {
  const otherIds = getGuestFavouriteIds().filter(id => Number(id) !== listingId);
  setGuestFavouriteIds(saved ? [...otherIds, listingId] : otherIds);
};

export const clearGuestFavourites = () => {
  try {
    localStorage.removeItem(GUEST_STORAGE_KEY);
    localStorage.removeItem(LEGACY_STORAGE_KEY);
  } catch {
    // ignore
  }
};

export const getUserFavouriteIds = (userId) => {
  if (!userId) return [];
  try {
    const raw = localStorage.getItem(USER_STORAGE_PREFIX + userId);
    return raw ? JSON.parse(raw) : [];
  } catch {
    return [];
  }
};

export const setUserFavouriteIds = (userId, ids) => {
  if (!userId) return;
  try {
    localStorage.setItem(USER_STORAGE_PREFIX + userId, JSON.stringify(ids));
  } catch (err) {
    console.error('Failed to store user favourites in localStorage', err);
  }
};

export const clearUserFavourites = (userId) => {
  if (!userId) return;
  try {
    localStorage.removeItem(USER_STORAGE_PREFIX + userId);
  } catch {
    // ignore
  }
};

export function FavouritesProvider({ children }) {
  const { user, isAuthenticated, isLoading: authLoading } = useAuth();
  const toast = useToast();

  const prevAuthRef = useRef(isAuthenticated);
  const prevUserIdRef = useRef(user?.id);

  const [favouriteIds, setFavouriteIds] = useState(() => {
    return isAuthenticated && user?.id ? getUserFavouriteIds(user.id) : getGuestFavouriteIds();
  });
  const [favourites, setFavourites] = useState([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);
  const [syncing, setSyncing] = useState(false);
  const [guestFavouritesPending, setGuestFavouritesPending] = useState(() => {
    return isAuthenticated && user?.id ? getGuestFavouriteIds().length : 0;
  });

  // Keep refs in sync with the latest state so async updates don't overwrite newer changes
  const favouriteIdsRef = useRef(favouriteIds);
  const favouritesRef = useRef(favourites);
  useEffect(() => { favouriteIdsRef.current = favouriteIds; }, [favouriteIds]);
  useEffect(() => { favouritesRef.current = favourites; }, [favourites]);

  // Sync / fetch favourite IDs whenever authentication state changes
  useEffect(() => {
    if (authLoading) return;

    let active = true;

    async function handleAuthChange() {
      if (isAuthenticated && user?.id) {
        // Authenticated user:
        // Check if there are guest favourites waiting to be imported
        const guestIds = getGuestFavouriteIds();
        if (guestIds.length > 0) {
          setGuestFavouritesPending(guestIds.length);
        } else {
          setGuestFavouritesPending(0);
        }

        // Fetch the user's authentic account favourites from server
        try {
          const ids = await apiClient('/favourites/ids');
          if (active && Array.isArray(ids)) {
            setFavouriteIds(ids);
            setUserFavouriteIds(user.id, ids);
          }
        } catch (err) {
          console.error('Failed to fetch user favourite IDs', err);
          if (active) {
            setFavouriteIds(getUserFavouriteIds(user.id));
          }
        }
      } else {
        // Logged out / Guest mode:
        setGuestFavouritesPending(0);

        if (prevAuthRef.current && !isAuthenticated) {
          // User just logged out: clean wipe
          clearGuestFavourites();
          if (prevUserIdRef.current) {
            clearUserFavourites(prevUserIdRef.current);
          }
          setFavouriteIds([]);
          setFavourites([]);
        } else {
          // Regular guest visit: restore guest favourites
          setFavouriteIds(getGuestFavouriteIds());
        }
      }

      prevAuthRef.current = isAuthenticated;
      prevUserIdRef.current = user?.id;
    }

    handleAuthChange();

    return () => {
      active = false;
    };
  }, [isAuthenticated, user?.id, authLoading]);

  // Explicitly import guest favourites into the current user's account
  const importGuestFavourites = useCallback(async () => {
    if (!isAuthenticated || !user?.id) return;
    const guestIds = getGuestFavouriteIds();
    if (guestIds.length === 0) {
      setGuestFavouritesPending(0);
      return;
    }

    setSyncing(true);
    try {
      const res = await apiClient('/favourites/sync', {
        method: 'POST',
        body: { listingIds: guestIds }
      });
      if (res?.favouriteIds) {
        const merged = Array.from(res.favouriteIds);
        setFavouriteIds(merged);
        setUserFavouriteIds(user.id, merged);
        clearGuestFavourites();
        setGuestFavouritesPending(0);

        // Refresh favourites list if on Favourites page
        try {
          const updatedListings = await apiClient('/favourites');
          if (Array.isArray(updatedListings)) {
            setFavourites(updatedListings);
          }
        } catch {
          // ignore
        }
        toast.success('Favourites imported successfully!');
      }
    } catch (err) {
      console.error('Failed to import guest favourites into account', err);
      toast.error(err.message || 'Failed to import favourites into your account.');
    } finally {
      setSyncing(false);
    }
  }, [isAuthenticated, user?.id, toast]);

  // Explicitly discard guest favourites without modifying account
  const discardGuestFavourites = useCallback(() => {
    clearGuestFavourites();
    setGuestFavouritesPending(0);
  }, []);

  // Check if a specific listing is in favourites
  const isFavourite = useCallback((listingId) => {
    if (!listingId) return false;
    const numId = Number(listingId);
    return favouriteIds.some(id => Number(id) === numId);
  }, [favouriteIds]);

  // Toggle favourite status
  const toggleFavourite = useCallback(async (listing) => {
    if (!listing || !listing.id) return;
    const listingId = Number(listing.id);
    const currentIds = favouriteIdsRef.current;
    const currentlyFav = currentIds.some(id => Number(id) === listingId);
    const removedItem = currentlyFav
      ? (favouritesRef.current.find(item => Number(item.id) === listingId) || listing)
      : null;

    // Optimistic state update
    const nextIds = currentlyFav
      ? currentIds.filter(id => Number(id) !== listingId)
      : [...currentIds, listingId];

    favouriteIdsRef.current = nextIds;
    setFavouriteIds(nextIds);

    if (isAuthenticated && user?.id) {
      setUserFavouriteIds(user.id, nextIds);
    } else {
      updateGuestFavourite(listingId, !currentlyFav);
    }

    // Also update full listings list if loaded
    if (currentlyFav) {
      setFavourites(prev => prev.filter(item => Number(item.id) !== listingId));
    }

    if (!isAuthenticated)
      return;

    try {
      if (currentlyFav) {
        await apiClient(`/favourites/${listingId}`, { method: 'DELETE' });
      } else {
        await apiClient(`/favourites/${listingId}`, { method: 'POST' });
      }
    } catch (err) {
      console.error('Failed to update favourite on server', err);
      // Roll back only this listing so concurrent toggles are preserved
      const rolledBackIds = currentlyFav
        ? (favouriteIdsRef.current.some(id => Number(id) === listingId)
            ? favouriteIdsRef.current
            : [...favouriteIdsRef.current, listingId])
        : favouriteIdsRef.current.filter(id => Number(id) !== listingId);

      favouriteIdsRef.current = rolledBackIds;
      setFavouriteIds(rolledBackIds);
      if (user?.id) {
        setUserFavouriteIds(user.id, rolledBackIds);
      } else {
        setGuestFavouriteIds(rolledBackIds);
      }

      if (currentlyFav && removedItem) {
        setFavourites(prev => (
          prev.some(item => Number(item.id) === listingId) ? prev : [...prev, removedItem]
        ));
      }

      toast.error(err.message || 'Failed to update favourite.');
    }
  }, [isAuthenticated, user?.id, toast]);

  // Remove favourite explicitly
  const removeFavourite = useCallback(async (listingId) => {
    if (!listingId) return;
    const numId = Number(listingId);
    setFavouriteIds(prev => {
      const nextIds = prev.filter(id => Number(id) !== numId);
      if (isAuthenticated && user?.id) {
        setUserFavouriteIds(user.id, nextIds);
      } else {
        updateGuestFavourite(numId, false);
      }
      return nextIds;
    });

    setFavourites(prev => prev.filter(item => Number(item.id) !== numId));

    if (isAuthenticated) {
      try {
        await apiClient(`/favourites/${numId}`, { method: 'DELETE' });
      } catch (err) {
        console.error('Failed to remove favourite on server', err);
        toast.error(err.message || 'Failed to remove favourite.');
      }
    }
  }, [isAuthenticated, user?.id, toast]);

  // Clear all favourites across state, storage, and server
  const clearAllFavourites = useCallback(async () => {
    const idsToDelete = [...favouriteIds];
    if (idsToDelete.length === 0) return;

    if (isAuthenticated && user?.id) {
      const results = await Promise.allSettled(
        idsToDelete.map(id => apiClient(`/favourites/${id}`, { method: 'DELETE' }))
      );
      const failures = results.filter(r => r.status === 'rejected');
      if (failures.length > 0) {
        console.error('Failed to clear some favourites on server', failures);
        try {
          const remaining = await apiClient('/favourites');
          if (Array.isArray(remaining)) {
            setFavourites(remaining);
            const remainingIds = remaining.map(l => l.id);
            setFavouriteIds(remainingIds);
            setUserFavouriteIds(user.id, remainingIds);
          }
        } catch {
          // If refetch fails, keep existing state
        }
        if (failures.length === idsToDelete.length) {
          throw new Error('Failed to remove favourites from server.');
        } else {
          throw new Error(`Failed to remove ${failures.length} of ${idsToDelete.length} favourites.`);
        }
      }
      setFavouriteIds([]);
      setFavourites([]);
      clearUserFavourites(user.id);
    } else {
      setFavouriteIds([]);
      setFavourites([]);
      clearGuestFavourites();
    }
  }, [favouriteIds, isAuthenticated, user?.id]);

  // Fetch full listings for Favourites page
  const fetchFavourites = useCallback(async (signal) => {
    setLoading(true);
    setError(null);
    try {
      if (isAuthenticated) {
        const data = await apiClient('/favourites', signal ? { signal } : {});
        if (Array.isArray(data)) {
          setFavourites(data);
          const ids = data.map(l => l.id);
          setFavouriteIds(ids);
          if (user?.id) {
            setUserFavouriteIds(user.id, ids);
          }
        }
      } else {
        // Guest mode: fetch all listings and filter by stored guest favourite IDs
        const localIds = getGuestFavouriteIds();
        if (localIds.length === 0) {
          setFavourites([]);
        } else {
          const allListings = await apiClient('/listings', signal ? { signal } : {});
          if (Array.isArray(allListings)) {
            const idSet = new Set(localIds.map(Number));
            const filtered = allListings.filter(l => idSet.has(Number(l.id)));
            setFavourites(filtered);
          }
        }
      }
    } catch (err) {
      if (err.name === 'AbortError') return;
      console.error('Failed to fetch full favourites list', err);
      setError(err.message || 'Failed to load favourite listings.');
    } finally {
      if (!signal?.aborted)
        setLoading(false);
    }
  }, [isAuthenticated, user?.id]);

  const value = useMemo(() => ({
    favouriteIds,
    favourites,
    isFavourite,
    toggleFavourite,
    removeFavourite,
    clearAllFavourites,
    fetchFavourites,
    favouriteCount: favouriteIds.length,
    loading,
    error,
    syncing,
    isAuthenticated,
    guestFavouritesPending,
    importGuestFavourites,
    discardGuestFavourites,
  }), [
    favouriteIds,
    favourites,
    isFavourite,
    toggleFavourite,
    removeFavourite,
    clearAllFavourites,
    fetchFavourites,
    loading,
    error,
    syncing,
    isAuthenticated,
    guestFavouritesPending,
    importGuestFavourites,
    discardGuestFavourites,
  ]);

  return (
    <FavouritesContext.Provider value={value}>
      {children}
    </FavouritesContext.Provider>
  );
}

export function useFavourites() {
  const context = useContext(FavouritesContext);
  if (!context) {
    throw new Error('useFavourites must be used within a FavouritesProvider');
  }
  return context;
}

export default FavouritesContext;

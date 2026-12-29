import React, { useState, useEffect } from 'react';
import { NavLink, Link, useNavigate, useLocation } from 'react-router-dom';
import { Home, Building2, Key, CheckSquare, Users, Info, MessageSquare, X, Search, Heart, TrendingUp, Activity, FileText, LogOut } from 'lucide-react';
import { useAuth } from '../../features/auth';
import { useFavourites } from '../../features/favourites';
import { useToast } from '../components/Toast';
import styles from './Sidebar.module.css';

export default function Sidebar({ isOpen, onClose }) {
  const { roles, isAuthenticated, logout } = useAuth();
  const { favouriteCount, guestFavouritesPending } = useFavourites();
  const toast = useToast();
  const handleLogout = async () => {
    onClose();
    try {
      await logout();
    } catch (error) {
      toast.error(error.message);
    }
  };
  const navigate = useNavigate();
  const location = useLocation();
  const [mobileSearch, setMobileSearch] = useState('');

  const isAdmin = isAuthenticated && roles.includes('ADMIN');
  const isOwner = isAuthenticated && roles.includes('OWNER');
  const isTenant = isAuthenticated && roles.includes('TENANT');

  useEffect(() => {
    if (location.pathname === '/listings') {
      const params = new URLSearchParams(location.search);
      setMobileSearch(params.get('search') || params.get('title') || '');
    } else {
      setMobileSearch('');
    }
  }, [location.pathname, location.search]);

  const handleMobileSearch = (e) => {
    e.preventDefault();
    onClose();
    const query = mobileSearch.trim();
    if (query) {
      navigate(`/listings?search=${encodeURIComponent(query)}`);
    } else {
      navigate('/listings');
    }
  };

  const handleMobileClear = () => {
    setMobileSearch('');
    if (location.pathname === '/listings') {
      navigate('/listings');
    }
  };

  return (
    <>
      {/* Mobile overlay */}
      {isOpen && <div className={styles.mobileOverlay} onClick={onClose}></div>}

      <aside className={`${styles.sidebar} ${isOpen ? styles.open : ''}`}>
        <div className={styles.sidebarHeader}>
          <span className={styles.mobileToggleSpacer} aria-hidden="true" />
          <Link to="/" className={styles.sidebarBrand} onClick={onClose}>
            <span className={styles.sidebarLogo}>DRAS</span>
          </Link>
        </div>

        <nav className={styles.sidebarNav}>
          {/* Mobile Search Bar */}
          <form className={styles.mobileSearchForm} onSubmit={handleMobileSearch} role="search">
            <div className={styles.mobileSearchContainer}>
              <button
                type="submit"
                className={styles.mobileSearchIconBtn}
                aria-label="Search"
              >
                <Search size={16} className={styles.mobileSearchIcon} />
              </button>
              <input
                type="text"
                placeholder="Search listings..."
                value={mobileSearch}
                onChange={(e) => setMobileSearch(e.target.value)}
                className={styles.mobileSearchInput}
              />
              {mobileSearch && (
                <button
                  type="button"
                  onClick={handleMobileClear}
                  className={styles.mobileSearchClearBtn}
                  aria-label="Clear search"
                >
                  <X size={14} />
                </button>
              )}
            </div>
          </form>

          <NavLink to="/" className={({ isActive }) =>
              isActive ? `${styles.sidebarLink} ${styles.active}` : styles.sidebarLink} onClick={onClose} end>
            <Home size={20} />
            Home
          </NavLink>

          <NavLink to="/listings" className={({ isActive }) =>
              isActive ? `${styles.sidebarLink} ${styles.active}` : styles.sidebarLink} onClick={onClose}>
            <Building2 size={20} />
            Listings
          </NavLink>

          <NavLink to="/favourites" className={({ isActive }) =>
              isActive ? `${styles.sidebarLink} ${styles.active}` : styles.sidebarLink} onClick={onClose}>
            <Heart size={20} />
            Favourites
            {favouriteCount > 0 && <span className={styles.badge}>{favouriteCount}</span>}
            {favouriteCount === 0 && guestFavouritesPending > 0 && (
              <span className={styles.pendingBadge}>{guestFavouritesPending}</span>
            )}
          </NavLink>

          {isTenant && (
            <NavLink to="/my-applications" className={({ isActive }) =>
                isActive ? `${styles.sidebarLink} ${styles.active}` : styles.sidebarLink} onClick={onClose}>
              <FileText size={20} />
              My Applications
            </NavLink>
          )}

          {isOwner && (
            <>
              <NavLink to="/my-listings" className={({ isActive }) =>
                  isActive ? `${styles.sidebarLink} ${styles.active}` : styles.sidebarLink} onClick={onClose}>
                <Key size={20} />
                My Properties
              </NavLink>
              {!isAdmin && (
                <NavLink to="/market-trends" className={({ isActive }) =>
                    isActive ? `${styles.sidebarLink} ${styles.active}` : styles.sidebarLink} onClick={onClose}>
                  <TrendingUp size={20} />
                  Market Trends
                </NavLink>
              )}
            </>
          )}

          {isAdmin && (
            <>
              <NavLink to="/admin/approvals" className={({ isActive }) =>
                  isActive ? `${styles.sidebarLink} ${styles.active}` : styles.sidebarLink} onClick={onClose}>
                <CheckSquare size={20} />
                Approval Queue
              </NavLink>

              <NavLink to="/admin/users" className={({ isActive }) =>
                  isActive ? `${styles.sidebarLink} ${styles.active}` : styles.sidebarLink} onClick={onClose}>
                <Users size={20} />
                Users
              </NavLink>

              <NavLink to="/market-trends" className={({ isActive }) =>
                  isActive ? `${styles.sidebarLink} ${styles.active}` : styles.sidebarLink} onClick={onClose}>
                <TrendingUp size={20} />
                Market Intelligence
              </NavLink>

              <NavLink to="/admin/system" className={({ isActive }) =>
                  isActive ? `${styles.sidebarLink} ${styles.active}` : styles.sidebarLink} onClick={onClose}>
                <Activity size={20} />
                System Status
              </NavLink>
            </>
          )}

          <div className={styles.divider}></div>

          <NavLink to="/about" className={({ isActive }) =>
              isActive ? `${styles.sidebarLink} ${styles.active}` : styles.sidebarLink} onClick={onClose}>
            <Info size={20} />
            About Us
          </NavLink>

          <NavLink to="/contact" className={({ isActive }) =>
              isActive ? `${styles.sidebarLink} ${styles.active}` : styles.sidebarLink} onClick={onClose}>
            <MessageSquare size={20} />
            Contact Us
          </NavLink>
        </nav>

        {isAuthenticated && (
          <div className={styles.signoutWrapper}>
            <button
              type="button"
              onClick={handleLogout}
              className={styles.signoutBtnLink}
              title="Sign out"
            >
              <LogOut size={20} />
            </button>
          </div>
        )}

        <div className={styles.sidebarFooter}>
          Version 1.0
        </div>
      </aside>
    </>
  );
}

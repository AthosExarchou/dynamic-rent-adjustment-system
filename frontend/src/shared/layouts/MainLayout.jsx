import React, { useState, useRef, useEffect } from 'react';
import { Outlet, useNavigate, Link, useLocation, ScrollRestoration } from 'react-router-dom';
import { Sun, Moon, UserCircle, LogIn, UserPlus, LogOut, ChevronRight, Search, Bell, X, Heart, Trash2 } from 'lucide-react';
import { useAuth } from '../../features/auth';
import { useFavourites } from '../../features/favourites';
import apiClient from '../api/client';
import { isNavigablePath } from '../utils/routeUtils';
import { useToast } from '../components/Toast';
import UserAvatar from '../components/UserAvatar';
import Sidebar from './Sidebar';
import styles from './MainLayout.module.css';

export default function MainLayout() {
  const { isAuthenticated, logout, roles, user, accountRevokedMessage } = useAuth();
  const toast = useToast();
  const {
    favouriteCount,
    guestFavouritesPending,
    importGuestFavourites,
    discardGuestFavourites,
    syncing
  } = useFavourites();
  const navigate = useNavigate();
  const dropdownRef = useRef(null);
  const mobileToggleRef = useRef(null);

  const [theme, setTheme] = useState(() => {
    return localStorage.getItem('theme') || 'light';
  });

  useEffect(() => {
    document.documentElement.setAttribute('data-theme', theme);
  }, [theme]);

  const [isDropdownOpen, setIsDropdownOpen] = useState(false);
  const [isNotifOpen, setIsNotifOpen] = useState(false);
  const [isMobileMenuOpen, setIsMobileMenuOpen] = useState(false);
  const [searchQuery, setSearchQuery] = useState('');

  const notifRef = useRef(null);

  // Close dropdowns when clicking outside
  useEffect(() => {
    const handleClickOutside = (event) => {
      if (dropdownRef.current && !dropdownRef.current.contains(event.target)) {
        setIsDropdownOpen(false);
      }
      if (notifRef.current && !notifRef.current.contains(event.target)) {
        setIsNotifOpen(false);
      }
    };
    document.addEventListener('mousedown', handleClickOutside);
    return () => document.removeEventListener('mousedown', handleClickOutside);
  }, []);

  const handleLogout = async () => {
    setIsDropdownOpen(false);
    try {
      await logout();
      navigate('/');
    } catch (error) {
      toast.error(error.message);
    }
  };

  const toggleTheme = () => {
    const nextTheme = theme === 'light' ? 'dark' : 'light';
    setTheme(nextTheme);
    localStorage.setItem('theme', nextTheme);
    document.documentElement.setAttribute('data-theme', nextTheme);
  };

  const location = useLocation();
  const pathnames = location.pathname.split('/').filter(x => x);
  const revokedRedirectRef = useRef(false);

  useEffect(() => {
    if (!accountRevokedMessage) {
      revokedRedirectRef.current = false;
      return;
    }
    if (!revokedRedirectRef.current) {
      revokedRedirectRef.current = true;
      if (location.pathname !== '/login') {
        navigate('/login', { replace: true });
      }
    }
  }, [accountRevokedMessage, location.pathname, navigate]);

  const closeMobileMenu = () => setIsMobileMenuOpen(false);

  useEffect(() => {
    if (!isMobileMenuOpen)
      return;

    const mediaQuery = window.matchMedia('(max-width: 991px)');

    const handleResize = () => {
      if (!mediaQuery.matches) {
        setIsMobileMenuOpen(false);
      }
    };

    const handleKeyDown = (e) => {
      if (e.key === 'Escape') {
        setIsMobileMenuOpen(false);
        mobileToggleRef.current?.focus();
        return;
      }

      if (!mediaQuery.matches)
        return;

      const target = e.target instanceof Element ? e.target : null;
      const tag = target?.tagName;
      const isEditable = tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT' || target?.isContentEditable;
      const isSpaceOnButton = e.key === ' ' && (tag === 'BUTTON' || target?.closest('[role="button"]'));
      const scrollableNav = target?.closest('aside nav');
      const canScrollNav = scrollableNav && scrollableNav.scrollHeight > scrollableNav.clientHeight;
      const scrollKeys = ['ArrowUp', 'ArrowDown', 'PageUp', 'PageDown', 'Home', 'End', ' '];

      if (!isEditable && !isSpaceOnButton && !canScrollNav && scrollKeys.includes(e.key)) {
        e.preventDefault();
      }
    };

    const preventBackgroundScroll = (e) => {
      if (!mediaQuery.matches)
        return;

      const target = e.target instanceof Element ? e.target : null;
      const scrollableNav = target?.closest('aside nav');
      if (scrollableNav && scrollableNav.scrollHeight > scrollableNav.clientHeight) {
        return;
      }

      e.preventDefault();
    };

    handleResize();
    mediaQuery.addEventListener('change', handleResize);
    document.addEventListener('keydown', handleKeyDown);
    window.addEventListener('wheel', preventBackgroundScroll, { passive: false });
    window.addEventListener('touchmove', preventBackgroundScroll, { passive: false });

    return () => {
      mediaQuery.removeEventListener('change', handleResize);
      document.removeEventListener('keydown', handleKeyDown);
      window.removeEventListener('wheel', preventBackgroundScroll);
      window.removeEventListener('touchmove', preventBackgroundScroll);
    };
  }, [isMobileMenuOpen]);

  // Synchronize the search bar with the active URL search param when on /listings
  useEffect(() => {
    if (location.pathname === '/listings') {
      const params = new URLSearchParams(location.search);
      const query = params.get('search') || params.get('title') || '';
      setSearchQuery(query);
    } else {
      setSearchQuery('');
    }
  }, [location.pathname, location.search]);

  const handleSearchSubmit = (e) => {
    e.preventDefault();
    const query = searchQuery.trim();
    if (query) {
      navigate(`/listings?search=${encodeURIComponent(query)}`);
    } else if (location.pathname === '/listings') {
      navigate('/listings');
    }
  };

  const handleSearchClear = () => {
    setSearchQuery('');
    if (location.pathname === '/listings') {
      navigate('/listings');
    }
  };

  const [notifications, setNotifications] = useState([]);
  const [unreadCount, setUnreadCount] = useState(0);

  const notifRequestRef = useRef(null);

  // Stops a pending load, so its older response cannot undo a later change
  const cancelNotificationLoad = () => notifRequestRef.current?.abort();

  // Start empty for each user, so one user's notifications are never shown to the next
  useEffect(() => {
    setNotifications([]);
    setUnreadCount(0);
    setIsNotifOpen(false);
    if (isAuthenticated) {
      fetchNotifications();
    }
    return cancelNotificationLoad;
  }, [isAuthenticated, user?.id]);

  const fetchNotifications = async () => {
    cancelNotificationLoad();
    const controller = new AbortController();
    notifRequestRef.current = controller;
    try {
      const data = await apiClient('/notifications', { signal: controller.signal });
      if (controller.signal.aborted) return;
      setNotifications(data || []);
      setUnreadCount((data || []).filter(n => !n.read).length);
    } catch (error) {
      if (controller.signal.aborted) return;
      console.error("Failed to fetch notifications", error);
    }
  };

  const handleToggleNotifications = () => {
    if (!isNotifOpen) {
      fetchNotifications();
    }
    setIsNotifOpen(!isNotifOpen);
  };

  const handleMarkAsRead = async (id, currentReadStatus) => {
    if (currentReadStatus) return; // Already read
    cancelNotificationLoad();
    try {
      await apiClient(`/notifications/${id}/read`, { method: 'PUT' });
      setNotifications(prev => prev.map(n => n.id === id ? { ...n, read: true } : n));
      setUnreadCount(prev => Math.max(0, prev - 1));
    } catch (error) {
      console.error("Failed to mark as read", error);
      toast.error(error.message || 'Failed to mark notification as read.');
    }
  };

  const handleMarkAllAsRead = async () => {
    cancelNotificationLoad();
    try {
      await apiClient('/notifications/read-all', { method: 'PUT' });
      setNotifications(prev => prev.map(n => ({ ...n, read: true })));
      setUnreadCount(0);
    } catch (error) {
      console.error("Failed to mark all as read", error);
      toast.error(error.message || 'Failed to mark all notifications as read.');
    }
  };

  const handleDeleteNotification = async (e, id) => {
    e.stopPropagation();
    cancelNotificationLoad();
    const target = notifications.find(n => n.id === id);
    setNotifications(prev => prev.filter(n => n.id !== id));
    if (target && !target.read) {
      setUnreadCount(prev => Math.max(0, prev - 1));
    }
    try {
      await apiClient(`/notifications/${id}`, { method: 'DELETE' });
    } catch (error) {
      console.error("Failed to delete notification", error);
      fetchNotifications();
      toast.error(error.message || 'Failed to delete notification.');
    }
  };

  const handleClearAllNotifications = async () => {
    cancelNotificationLoad();
    setNotifications([]);
    setUnreadCount(0);
    try {
      await apiClient('/notifications', { method: 'DELETE' });
    } catch (error) {
      console.error("Failed to clear notifications", error);
      fetchNotifications();
      toast.error(error.message || 'Failed to clear notifications.');
    }
  };

  const formatTimeAgo = (dateString) => {
    if (!dateString) return '';
    const date = new Date(dateString.endsWith('Z') ? dateString : dateString + 'Z');
    const diffInSeconds = Math.floor((new Date() - date) / 1000);
    if (diffInSeconds < 60) return 'Just now';
    const diffInMinutes = Math.floor(diffInSeconds / 60);
    if (diffInMinutes < 60) return `${diffInMinutes} min ago`;
    const diffInHours = Math.floor(diffInMinutes / 60);
    if (diffInHours < 24) return `${diffInHours} hour${diffInHours > 1 ? 's' : ''} ago`;
    const diffInDays = Math.floor(diffInHours / 24);
    return `${diffInDays} day${diffInDays > 1 ? 's' : ''} ago`;
  };

  const generateBreadcrumbs = () => {
    if (pathnames.length === 0) return <span className={styles.breadcrumbActive}>Home</span>;
    return (
      <nav className={styles.breadcrumbs} aria-label="breadcrumb">
        <Link to="/" className={styles.breadcrumbLink}>Home</Link>
        {pathnames.map((value, index) => {
          const last = index === pathnames.length - 1;
          const to = `/${pathnames.slice(0, index + 1).join('/')}`;
          const title = value.charAt(0).toUpperCase() + value.slice(1).replace(/-/g, ' ');
          const isClickable = !last && isNavigablePath(to);

          return (
            <React.Fragment key={to}>
              <ChevronRight size={14} className={styles.breadcrumbSeparator} />
              {last ? (
                <span className={styles.breadcrumbActive} aria-current="page">{title}</span>
              ) : isClickable ? (
                <Link to={to} className={styles.breadcrumbLink}>{title}</Link>
              ) : (
                <span className={styles.breadcrumbDisabled} aria-disabled="true">{title}</span>
              )}
            </React.Fragment>
          );
        })}
      </nav>
    );
  };

  return (
      <div className={styles.appContainer}>
        {/* Single Mobile Menu Toggle pinned above Header (1050) and Sidebar (1060) */}
        <button
            ref={mobileToggleRef}
            type="button"
            className={styles.mobileToggle}
            data-sidebar-open={isMobileMenuOpen}
            onClick={() => setIsMobileMenuOpen(prev => !prev)}
            aria-expanded={isMobileMenuOpen}
            aria-label={isMobileMenuOpen ? 'Close navigation' : 'Toggle navigation'}
        >
          <span className={`${styles.togglerBar} ${styles.bar1}`}></span>
          <span className={`${styles.togglerBar} ${styles.bar2}`}></span>
          <span className={`${styles.togglerBar} ${styles.bar3}`}></span>
        </button>

        <Sidebar isOpen={isMobileMenuOpen} onClose={closeMobileMenu} />

        <div className={styles.mainWrapper} inert={isMobileMenuOpen}>
          {/* Header */}
          <header className={styles.header} onClick={closeMobileMenu}>
            <div className={styles.container}>
              <div className={styles.topbar}>
                <div className={styles.topbarLeft}>
                  <span className={styles.mobileToggleSpacer} aria-hidden="true" />

                  {/* Brand is visible on mobile only since desktop has sidebar */}
                  <Link to="/" className={styles.mobileBrand} onClick={closeMobileMenu}>
                    DRAS
                  </Link>

                  {/* Desktop Breadcrumbs */}
                  <div className={styles.desktopBreadcrumbs}>
                    {generateBreadcrumbs()}
                  </div>
                </div>

              {/* Center Search Bar */}
              <div className={styles.topbarCenter}>
                <form className={styles.searchContainer} onSubmit={handleSearchSubmit} role="search">
                  <button
                    type="submit"
                    className={styles.searchBtn}
                    aria-label="Search"
                  >
                    <Search className={styles.searchIcon} size={16} />
                  </button>
                  <input
                    type="text"
                    placeholder="Search listings..."
                    className={styles.searchInput}
                    value={searchQuery}
                    onChange={(e) => setSearchQuery(e.target.value)}
                  />
                  {searchQuery && (
                    <button
                      type="button"
                      onClick={handleSearchClear}
                      className={styles.searchClearBtn}
                      aria-label="Clear search"
                    >
                      <X size={16} />
                    </button>
                  )}
                </form>
              </div>

              <div className={styles.navActions}>
                {/* Favourites Shortcut */}
                <Link
                  to="/favourites"
                  className={styles.iconBtn}
                  aria-label="Favourites"
                  title={
                    guestFavouritesPending > 0
                      ? `${guestFavouritesPending} guest ${guestFavouritesPending === 1 ? 'favourite' : 'favourites'} pending import`
                      : favouriteCount > 0
                      ? `${favouriteCount} saved favourites`
                      : 'View favourites'
                  }
                >
                  <Heart size={20} />
                  {(favouriteCount > 0 || guestFavouritesPending > 0) && (
                    <span className={styles.notificationDot}></span>
                  )}
                </Link>

                {/* Notification Bell - only for authenticated users */}
                {isAuthenticated && (
                  <div className={styles.dropdown} ref={notifRef}>
                    <button
                      className={styles.iconBtn}
                      aria-label={unreadCount > 0 ? `Notifications (${unreadCount} unread)` : 'Notifications'}
                      title={unreadCount > 0 ? `${unreadCount} unread notification${unreadCount === 1 ? '' : 's'}` : 'Notifications'}
                      onClick={handleToggleNotifications}
                    >
                      <Bell size={20} />
                      {unreadCount > 0 && (
                        <span
                          className={`${styles.notificationBadge} ${unreadCount < 10 ? styles.singleDigit : ''}`}
                        >
                          <span className={styles.badgeText}>
                            {unreadCount > 99 ? '99+' : unreadCount}
                          </span>
                        </span>
                      )}
                    </button>

                    {isNotifOpen && (
                      <div className={styles.notifDropdownMenu}>
                        <div className={styles.notifHeader}>
                          <h6 className={styles.notifTitle}>Notifications</h6>
                          <div className={styles.notifHeaderActions}>
                            {unreadCount > 0 && (
                              <button
                                className={styles.notifActionBtn}
                                onClick={handleMarkAllAsRead}
                                title="Mark all notifications as read"
                              >
                                Mark all read
                              </button>
                            )}
                            {notifications.length > 0 && (
                              <button
                                className={`${styles.notifActionBtn} ${styles.notifClearAllBtn}`}
                                onClick={handleClearAllNotifications}
                                title="Delete all notifications"
                              >
                                Clear all
                              </button>
                            )}
                          </div>
                        </div>
                        <div className={styles.notifBody}>
                          {notifications.length === 0 ? (
                            <div className={styles.notifEmpty}>No notifications</div>
                          ) : (
                            notifications.map(notif => (
                              <div
                                key={notif.id}
                                className={`${styles.notifItem} ${!notif.read ? styles.unread : ''}`}
                                onClick={() => handleMarkAsRead(notif.id, notif.read)}
                              >
                                <div className={styles.notifItemHeader}>
                                  <div className={styles.notifItemTitle}>{notif.title}</div>
                                  <button
                                    type="button"
                                    className={styles.notifDeleteBtn}
                                    onClick={(e) => handleDeleteNotification(e, notif.id)}
                                    title="Delete notification"
                                    aria-label="Delete notification"
                                  >
                                    <Trash2 size={13} />
                                  </button>
                                </div>
                                <div className={styles.notifItemMsg}>{notif.message}</div>
                                <div className={styles.notifItemTime}>{formatTimeAgo(notif.createdAt)}</div>
                              </div>
                            ))
                          )}
                        </div>
                      </div>
                    )}
                  </div>
                )}

                <button
                  onClick={toggleTheme}
                  className={styles.themeToggle}
                  aria-label="Toggle theme"
                >
                  {theme === 'light' ? <Moon size={20} /> : <Sun size={20} />}
                </button>

                {/* Account Dropdown */}
                <div className={styles.dropdown} ref={dropdownRef}>
                  <button
                    className={styles.dropdownToggle}
                    onClick={() => setIsDropdownOpen(!isDropdownOpen)}
                    aria-expanded={isDropdownOpen}
                    aria-haspopup="true"
                    aria-label="Account menu"
                  >
                    {isAuthenticated ? <UserAvatar user={user} size={22} /> : <UserCircle size={18} />}
                    <span className={styles.accountLabel}>Account</span>
                  </button>

                  {isDropdownOpen && (
                    <ul className={styles.dropdownMenu}>
                      {!isAuthenticated ? (
                        <>
                          <li>
                            <Link to="/login" className={styles.dropdownItem} onClick={() => setIsDropdownOpen(false)}>
                              <LogIn size={16} className={styles.iconPrimary} /> Login
                            </Link>
                          </li>
                          <li>
                            <Link to="/register" className={styles.dropdownItem} onClick={() => setIsDropdownOpen(false)}>
                              <UserPlus size={16} className={styles.iconSuccess} /> Register
                            </Link>
                          </li>
                        </>
                      ) : (
                        <>
                          <li>
                            <Link to="/profile" className={styles.dropdownItem} onClick={() => setIsDropdownOpen(false)}>
                              <UserCircle size={16} className={styles.iconInfo} /> My Profile
                            </Link>
                          </li>
                          <li>
                            <button onClick={handleLogout} className={styles.dropdownItemSignout}>
                              <LogOut size={16} className={styles.iconDanger} /> Sign Out
                            </button>
                          </li>
                        </>
                      )}
                    </ul>
                  )}
                </div>
              </div>
            </div>
          </div>
        </header>

        {/* Pending Guest Favourites Notice Bar */}
        {isAuthenticated && guestFavouritesPending > 0 && location.pathname !== '/favourites' && (
          <div className={styles.guestSyncNotice} role="region" aria-label="Guest favourites prompt">
            <div className={styles.container}>
              <div className={styles.guestSyncNoticeInner}>
                <div className={styles.guestSyncNoticeLeft}>
                  <Heart size={16} className={styles.guestSyncNoticeIcon} fill="currentColor" />
                  <span className={styles.guestSyncNoticeText}>
                    You saved <strong>{guestFavouritesPending}</strong> {guestFavouritesPending === 1 ? 'property' : 'properties'} before signing in. Would you like to import {guestFavouritesPending === 1 ? 'it' : 'them'} to your account?
                  </span>
                </div>
                <div className={styles.guestSyncNoticeActions}>
                  <button
                    type="button"
                    onClick={importGuestFavourites}
                    disabled={syncing}
                    className={styles.guestSyncNoticeImportBtn}
                  >
                    {syncing ? 'Importing...' : 'Import to Account'}
                  </button>
                  <button
                    type="button"
                    onClick={discardGuestFavourites}
                    disabled={syncing}
                    className={styles.guestSyncNoticeDiscardBtn}
                  >
                    Discard
                  </button>
                  <Link to="/favourites" className={styles.guestSyncNoticeReviewLink}>
                    Review
                  </Link>
                </div>
              </div>
            </div>
          </div>
        )}

      {/* Main Content Area */}
      <main className={styles.mainContent}>
        <ScrollRestoration />
        <Outlet />
      </main>

      {/* Footer */}
      <footer className={styles.footer}>
        <div className={styles.container}>
          <div className={styles.footerGrid}>

            <div className={styles.footerCol}>
              <h5 className={styles.footerBrand}>Dynamic Rent Adjustment System</h5>
              <p className={styles.footerText}>
                Helping you find the perfect place to live, with a wide selection of rental properties.
                Trusted, secure, and easy to use.
              </p>
            </div>

            <div className={styles.footerCol}>
              <h6 className={styles.footerTitle}>Explore</h6>
              <ul className={styles.footerList}>
                <li><Link to="/" className={styles.footerLink}>Home</Link></li>
                <li><Link to="/listings" className={styles.footerLink}>Browse Listings</Link></li>
                <li><Link to="/about" className={styles.footerLink}>About</Link></li>
                <li><Link to="/contact" className={styles.footerLink}>Contact</Link></li>
              </ul>
            </div>

            <div className={styles.footerCol}>
              <h6 className={styles.footerTitle}>Legal</h6>
              <ul className={styles.footerList}>
                <li><Link to="/privacy" className={styles.footerLink}>Privacy</Link></li>
                <li><Link to="/terms" className={styles.footerLink}>Terms</Link></li>
              </ul>
            </div>

            <div className={styles.footerCol}>
              <h6 className={styles.footerTitle}>Account</h6>
              {isAuthenticated ? (
                <>
                  <p className={styles.footerText}>Signed in as <strong>{user?.username}</strong></p>
                  <p className={styles.footerRoles}>Roles: <span>{roles.join(', ')}</span></p>
                </>
              ) : (
                <p className={styles.footerText}>You are not signed in.</p>
              )}
            </div>

          </div>

          <hr className={styles.footerDivider} />

          <div className={styles.footerBottom}>
            <p className={styles.copyright}>&copy; {new Date().getFullYear()} Dynamic Rent Adjustment System. All rights reserved.</p>
            <div className={styles.socials}>
              <a href="https://facebook.com" target="_blank" rel="noreferrer" className={styles.socialLink} aria-label="Facebook"><i className="fab fa-facebook-f fa-lg"></i></a>
              <a href="https://x.com" target="_blank" rel="noreferrer" className={styles.socialLink} aria-label="X"><i className="fab fa-x-twitter fa-lg"></i></a>
              <a href="https://linkedin.com/in/athos-exarchou" target="_blank" rel="noreferrer" className={styles.socialLink} aria-label="LinkedIn"><i className="fab fa-linkedin-in fa-lg"></i></a>
              <a href="https://github.com/AthosExarchou" target="_blank" rel="noreferrer" className={styles.socialLink} aria-label="GitHub"><i className="fab fa-github fa-lg"></i></a>
            </div>
          </div>
        </div>
      </footer>
      </div>
    </div>
  );
}

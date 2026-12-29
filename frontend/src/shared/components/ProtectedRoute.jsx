import React, { useState } from 'react';
import { Navigate, useLocation } from 'react-router-dom';
import { useAuth } from '../../features/auth';

export default function ProtectedRoute({ children, requiredRole }) {
  const { isAuthenticated, isLoading, loggedOut, hasRole } = useAuth();
  const location = useLocation();

  // True once this page has been open with a signed-in user
  const [wasAuthenticated, setWasAuthenticated] = useState(isAuthenticated);
  if (isAuthenticated && !wasAuthenticated) {
    setWasAuthenticated(true);
  }

  if (isLoading) {
    return (
      <div style={{ display: 'flex', justifyContent: 'center', padding: '4rem' }}>
        <div style={{
          width: '30px', height: '30px', border: '3px solid #f3f3f3',
          borderTop: '3px solid var(--color-primary-600)', borderRadius: '50%', animation: 'spin 1s linear infinite'
        }} />
        <style>{`@keyframes spin { 0% { transform: rotate(0deg); } 100% { transform: rotate(360deg); } }`}</style>
      </div>
    );
  }

  if (!isAuthenticated) {
    // Forget the page the user logged out from, because the next user may be someone else.
    // Pages opened after the logout are remembered.
    const loginState = loggedOut && wasAuthenticated
      ? null
      : { from: location, sessionExpired: wasAuthenticated };
    return <Navigate to="/login" state={loginState} replace />;
  }

  if (requiredRole) {
    const requiredRoles = Array.isArray(requiredRole) ? requiredRole : [requiredRole];
    if (!requiredRoles.some(r => hasRole(r))) {
      return (
        <div style={{ padding: '4rem 2rem', textAlign: 'center', fontFamily: 'system-ui' }}>
          <h2 style={{ color: '#dc3545' }}>Access Denied</h2>
          <p style={{ color: '#666' }}>You do not have the required permissions to view this page.</p>
        </div>
      );
    }
  }

  return children;
}

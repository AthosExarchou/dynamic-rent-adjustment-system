import React from 'react';
import { AlertTriangle } from 'lucide-react';
import styles from './RoleAccessNotice.module.css';

const ROLE_LABELS = {
  OWNER: 'Owner',
  TENANT: 'Tenant',
};

export default function RoleAccessNotice({ role, compact = false }) {
  const label = ROLE_LABELS[role] || role;

  return (
    <div className={`${styles.notice} ${compact ? styles.compact : ''}`} role="status">
      <AlertTriangle size={compact ? 18 : 22} className={styles.icon} aria-hidden="true" />
      <div className={styles.content}>
        <strong className={styles.title}>{label} Access Revoked</strong>
        <span className={styles.message}>
          Your {role} role was removed by an administrator. Contact an administrator to restore it.
        </span>
      </div>
    </div>
  );
}

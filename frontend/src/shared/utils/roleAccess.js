/**
 * Role/profile access helpers shared by profile and application pages.
 *
 * Administrators keep access to all areas without holding OWNER or TENANT
 * roles, so a missing role on an admin account is not a revoked role.
 */
const PROFILE_FLAGS = {
  OWNER: 'hasOwnerProfile',
  TENANT: 'hasTenantProfile',
};

export function isRoleAccessRevoked(user, roles, role) {
  const profileFlag = PROFILE_FLAGS[role];
  if (!user || !profileFlag) {
    return false;
  }
  const roleList = Array.isArray(roles) ? roles : [];
  if (roleList.includes('ADMIN') || roleList.includes(role)) {
    return false;
  }
  return Boolean(user[profileFlag]);
}

import assert from 'node:assert/strict';
import test from 'node:test';

import { isRoleAccessRevoked } from './roleAccess.js';

test('profile role is not revoked when the role is still assigned', () => {
  const user = { hasOwnerProfile: true, hasTenantProfile: true };

  assert.equal(isRoleAccessRevoked(user, ['USER', 'OWNER'], 'OWNER'), false);
  assert.equal(isRoleAccessRevoked(user, ['USER', 'TENANT'], 'TENANT'), false);
});

test('profile role is revoked when only the profile remains', () => {
  const user = { hasOwnerProfile: true, hasTenantProfile: true };

  assert.equal(isRoleAccessRevoked(user, ['USER'], 'OWNER'), true);
  assert.equal(isRoleAccessRevoked(user, ['USER'], 'TENANT'), true);
});

test('admin accounts are never shown as having a revoked role', () => {
  const user = { hasOwnerProfile: true, hasTenantProfile: true };

  assert.equal(isRoleAccessRevoked(user, ['ADMIN'], 'OWNER'), false);
  assert.equal(isRoleAccessRevoked(user, ['ADMIN'], 'TENANT'), false);
});

test('users without a profile are not shown as revoked', () => {
  const user = { hasOwnerProfile: false, hasTenantProfile: false };

  assert.equal(isRoleAccessRevoked(user, ['USER'], 'OWNER'), false);
  assert.equal(isRoleAccessRevoked(user, ['USER'], 'TENANT'), false);
  assert.equal(isRoleAccessRevoked(null, ['USER'], 'OWNER'), false);
});

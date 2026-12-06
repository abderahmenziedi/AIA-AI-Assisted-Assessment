/**
 * Global search module — cross-entity full-text search over one
 * organization (architecture doc §9, roadmap gap B2). Read-only, org-scoped
 * by construction: every repository query carries the resolved org id so a
 * hit can never leak across tenants.
 */
package com.acadelys.aia.search;
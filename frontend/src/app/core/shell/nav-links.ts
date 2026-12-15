/**
 * Ecrans du menu et de l'accueil. Une seule definition : le menu lateral et les raccourcis de la page
 * d'accueil montrent les memes ecrans, filtres de la meme facon (affichage seulement : le serveur
 * controle chaque acces).
 */

/**
 * Ecrans du socle (CRM, fournisseurs et documents), visibles par tout utilisateur d'agence, avant les
 * modules. Les demandes d'abord : point d'entree de l'activite commerciale.
 */
export const CRM_LINKS = [
  {
    id: 'requests',
    path: '/requests',
    key: 'nav.requests',
    description: 'home.shortcut.requests',
  },
  {
    id: 'customers',
    path: '/customers',
    key: 'nav.customers',
    description: 'home.shortcut.customers',
  },
  {
    id: 'travelers',
    path: '/travelers',
    key: 'nav.travelers',
    description: 'home.shortcut.travelers',
  },
  {
    id: 'suppliers',
    path: '/suppliers',
    key: 'nav.suppliers',
    description: 'home.shortcut.suppliers',
  },
  // Documents internes de l'agence : socle (pas de module), visible de tous.
  {
    id: 'documents',
    path: '/documents',
    key: 'nav.documents',
    description: 'home.shortcut.documents',
  },
] as const;

/** Ecrans d'administration, dans l'ordre du menu. */
export const ADMIN_LINKS = [
  {
    id: 'users',
    path: '/administration/utilisateurs',
    permission: 'user.manage',
    key: 'nav.adminUsers',
    description: 'home.shortcut.adminUsers',
  },
  {
    id: 'audit',
    path: '/administration/journal',
    permission: 'audit.read',
    key: 'nav.adminAudit',
    description: 'home.shortcut.adminAudit',
  },
  // Logo et couleurs de l'agence (US-108).
  {
    id: 'branding',
    path: '/administration/identite-visuelle',
    permission: 'settings.manage',
    key: 'nav.adminBranding',
    description: 'home.shortcut.adminBranding',
  },
] as const;

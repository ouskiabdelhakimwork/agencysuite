import { Routes } from '@angular/router';
import { authGuard } from './core/auth/auth.guard';
import { requiresPermission } from './core/auth/requires-permission.guard';
import { MODULE_CODES, modulePath } from './core/modules/module-code';
import { requiresModule } from './core/modules/requires-module.guard';
import { leaveWithUploads } from './features/documents/leave-guard';

/** Une route par module activable, dans l'ordre du catalogue. */
const moduleRoutes: Routes = MODULE_CODES.map((code) => ({
  path: modulePath(code),
  canMatch: [requiresModule(code)],
  data: { module: code, crumbs: ['module.' + code + '.name'] },
  // TODO(module): remplacer par le vrai module quand il sera construit.
  loadComponent: () =>
    import('./features/module-placeholder/module-placeholder').then((m) => m.ModulePlaceholder),
}));

export const routes: Routes = [
  // Pages publiques (sans garde), placees avant la route protegee : elles s'affichent
  // meme sans session ou quand le fournisseur d'identite est injoignable.
  {
    path: 'connexion-indisponible',
    loadComponent: () =>
      import('./features/auth-unavailable/auth-unavailable').then((m) => m.AuthUnavailable),
  },
  {
    path: 'acces-refuse',
    loadComponent: () =>
      import('./features/access-denied/access-denied').then((m) => m.AccessDenied),
  },
  // Application : la garde de connexion du parent est evaluee avant celles des enfants
  // (requiresModule), donc aucun appel a l'API n'est fait sans session.
  {
    path: '',
    canMatch: [authGuard],
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./features/home/home').then((m) => m.Home),
      },
      ...moduleRoutes,
      // CRM (socle, sans module activable) : lecture ouverte a tout utilisateur de l'agence,
      // creation reservee a crm.write. Confort d'affichage : le serveur controle chaque appel.
      // Demandes : colonnes par defaut, liste avec ?view=list (meme ecran, meme chunk).
      {
        path: 'requests',
        data: { crumbs: ['nav.requests'] },
        loadComponent: () =>
          import('./features/requests/requests-page').then((m) => m.RequestsPage),
      },
      {
        path: 'requests/new',
        canMatch: [requiresPermission('crm.write')],
        loadComponent: () =>
          import('./features/requests/request-detail').then((m) => m.RequestDetail),
      },
      {
        path: 'requests/:id',
        loadComponent: () =>
          import('./features/requests/request-detail').then((m) => m.RequestDetail),
      },
      {
        path: 'customers',
        data: { crumbs: ['nav.customers'] },
        loadComponent: () =>
          import('./features/customers/customer-list').then((m) => m.CustomerList),
      },
      {
        path: 'customers/new',
        canMatch: [requiresPermission('crm.write')],
        loadComponent: () =>
          import('./features/customers/customer-detail').then((m) => m.CustomerDetail),
      },
      {
        path: 'customers/:id',
        // L'onglet Documents de la fiche peut avoir un envoi en cours : on ne le quitte pas sans confirmer
        canDeactivate: [leaveWithUploads],
        loadComponent: () =>
          import('./features/customers/customer-detail').then((m) => m.CustomerDetail),
      },
      {
        path: 'travelers',
        data: { crumbs: ['nav.travelers'] },
        loadComponent: () =>
          import('./features/travelers/traveler-list').then((m) => m.TravelerList),
      },
      {
        path: 'travelers/new',
        canMatch: [requiresPermission('crm.write')],
        loadComponent: () =>
          import('./features/travelers/traveler-detail').then((m) => m.TravelerDetail),
      },
      {
        path: 'travelers/:id',
        // L'onglet Documents de la fiche peut avoir un envoi en cours : on ne le quitte pas sans confirmer
        canDeactivate: [leaveWithUploads],
        loadComponent: () =>
          import('./features/travelers/traveler-detail').then((m) => m.TravelerDetail),
      },
      // Fournisseurs et prestations : socle, lecture pour tout utilisateur d'agence ; la creation
      // demande supplier.write (confort : le serveur controle chaque appel).
      {
        path: 'suppliers',
        data: { crumbs: ['nav.suppliers'] },
        loadComponent: () =>
          import('./features/suppliers/supplier-list').then((m) => m.SupplierList),
      },
      {
        path: 'suppliers/new',
        canMatch: [requiresPermission('supplier.write')],
        loadComponent: () =>
          import('./features/suppliers/supplier-detail').then((m) => m.SupplierDetail),
      },
      {
        path: 'suppliers/:id',
        loadComponent: () =>
          import('./features/suppliers/supplier-detail').then((m) => m.SupplierDetail),
      },
      {
        path: 'products/:id',
        loadComponent: () =>
          import('./features/products/product-detail').then((m) => m.ProductDetail),
      },
      // Documents internes de l'agence : socle, tout utilisateur d'agence. Les documents d'un client ou
      // d'un voyageur sont dans l'onglet « Documents » de leur fiche (meme composant d'espace).
      {
        path: 'documents',
        data: { crumbs: ['nav.documents'] },
        // Un envoi en cours : on ne quitte pas l'ecran sans confirmer (les envois sont alors annules)
        canDeactivate: [leaveWithUploads],
        loadComponent: () =>
          import('./features/documents/documents-page').then((m) => m.DocumentsPage),
      },
      // Administration : confort d'affichage, le serveur controle chaque appel (@RequiresPermission).
      {
        path: 'administration/utilisateurs',
        data: { crumbs: ['nav.admin', 'nav.adminUsers'] },
        canMatch: [requiresPermission('user.manage')],
        loadComponent: () => import('./features/admin-users/admin-users').then((m) => m.AdminUsers),
      },
      {
        path: 'administration/journal',
        data: { crumbs: ['nav.admin', 'nav.adminAudit'] },
        canMatch: [requiresPermission('audit.read')],
        loadComponent: () => import('./features/admin-audit/admin-audit').then((m) => m.AdminAudit),
      },
      // Identite visuelle de l'agence (US-108) : logo et couleurs, permission settings.manage.
      {
        path: 'administration/identite-visuelle',
        data: { crumbs: ['nav.admin', 'nav.adminBranding'] },
        canMatch: [requiresPermission('settings.manage')],
        loadComponent: () =>
          import('./features/admin-branding/admin-branding').then((m) => m.AdminBranding),
      },
      {
        path: 'module-non-active',
        loadComponent: () =>
          import('./features/module-not-enabled/module-not-enabled').then(
            (m) => m.ModuleNotEnabled,
          ),
      },
    ],
  },
  // Doit rester la derniere route.
  { path: '**', redirectTo: '' },
];

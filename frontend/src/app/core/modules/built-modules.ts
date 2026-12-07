import { InjectionToken } from '@angular/core';
import { ModuleCode } from './module-code';

/**
 * Modules dont les écrans sont construits : leur route ne mène plus à ModulePlaceholder
 * (app.routes.ts). Dans le menu, ils sont des liens ; les autres modules souscrits y figurent avec la
 * pastille « Bientôt », non cliquables (affichage seulement : la route et son garde restent en place,
 * le serveur contrôle l'accès).
 *
 * À mettre à jour, avec la route, quand un module est livré. Aucun n'est construit pour l'instant.
 */
export const BUILT_MODULE_CODES: readonly ModuleCode[] = [];

/** Injectable pour que les tests puissent simuler un module construit. */
export const BUILT_MODULES = new InjectionToken<readonly ModuleCode[]>('BUILT_MODULES', {
  providedIn: 'root',
  factory: () => BUILT_MODULE_CODES,
});

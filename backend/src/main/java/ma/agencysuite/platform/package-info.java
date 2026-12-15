/**
 * Module Plateforme : agences (tenants), paliers, modules souscrits, back-office
 * editeur, agence de demonstration, reversibilite.
 *
 * <p>Dependances autorisees (03-decisions-architecture.md, section 2) : shared uniquement.
 *
 * <p>Identite visuelle de l'agence (etape 6, lot 4, US-108) : couleurs et logo, dans {@code AgencyBranding}. Le logo est
 * chiffre avec la cle de l'agence par {@code shared.crypto.EncryptedObjectStore} (cle d'objet
 * {@code branding/<agence>/logo-<version>.png}, ADR-44), ce qui exige un perimetre agence : l'editeur (back-office,
 * perimetre plateforme) lit l'identite et modifie les couleurs, jamais le logo. La detection du type du logo appelle
 * Tika directement (la detection de {@code files} n'est pas utilisable ici) : dette assumee, la detection de type existe
 * a deux endroits.
 */
@ApplicationModule(displayName = "Platform", allowedDependencies = "shared")
package ma.agencysuite.platform;

import org.springframework.modulith.ApplicationModule;

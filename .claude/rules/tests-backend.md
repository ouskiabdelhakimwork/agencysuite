---
paths:
  - "backend/src/test/**"
---

# Tests backend

| Type | Outil | Exigence |
|---|---|---|
| Unitaires | JUnit 5, AssertJ, Mockito | Règles métier (marge et devises, TVA, numérotation, MRZ, index aveugle, UBL) couvertes |
| Intégration | Spring Boot Test + Testcontainers (PostgreSQL, SeaweedFS, ClamAV) | Chaque endpoint ; en local (Rancher Desktop) et dans GitHub Actions ; **sans Keycloak réel** |
| Isolation multi-tenant | Tests d'intégration dédiés | Agence A ne voit jamais agence B, sur chaque endpoint, recherche globale et export complet compris ; garde « chaque table à `agency_id` a une politique RLS » |
| Sécurité | Jetons simulés (`spring-security-test`, aide `TestTokens`) | Mauvais realm, utilisateur inconnu, désactivé ou d'une autre agence refusés ; permission absente → 403 |
| Adaptateurs externes | `MockRestServiceServer` + fausse implémentation en mémoire du port (`FakeIdentityProviderAdmin`) | Forme exacte des appels ; pannes simulées pour tester la compensation |
| Audit | Tests d'intégration dédiés | Une entrée par action, aucune pour une action annulée ou refusée, aucune donnée personnelle dans `details` |
| Liens sécurisés | Tests d'intégration dédiés | Expiration, révocation, usage épuisé, finalité respectée |
| Architecture | Spring Modulith (`ModularityTests`) | Dépendances entre modules respectées ; diagrammes dans `target/spring-modulith-docs` |
| OCR | Jeu de documents fictifs et spécimens | Taux de lecture mesuré à chaque changement de moteur |
| UBL | Validation contre le schéma UBL | À chaque modification de la facture |
| PDF | Rendu d'un document FR et AR de référence | Contrôle visuel à chaque changement de modèle ou de moteur |

Règles d'écriture :
- pas de `@Transactional` sur une méthode de test qui ouvre un périmètre : utiliser `TenantContext` + `TransactionTemplate` ;
- avec des aides génériques (`asAgency(..., Supplier<T>)`), éviter les références de méthode surchargées (`repo::findAll`) : passer par une variable typée ;
- données de test avec des sous-domaines à suffixe aléatoire, nettoyées en périmètre plateforme ;
- agence et utilisateur courants simulés par des jetons (`TestTokens`), qui passent par la vraie chaîne de sécurité ; aucun en-tête de test ne permet de simuler une agence ;
- pendant un lot, tests ciblés (`-Dtest=...`) ; un seul `verify` complet à la fin (environ 2 minutes) ; pas de backend `spring-boot:run` pendant un `verify` (jar verrouillé). Lancer par l'agent `test-runner` ;
- pour vérifier qu'une valeur envoyée n'est pas renvoyée : `ResponseEcho.assertNotEchoed` (ignore `instance`, les UUID et les horodatages) ; jamais `doesNotContain` sur tout le corps ; valeurs de test qui ne peuvent pas apparaître dans un UUID ; libphonenumber convertit les lettres en chiffres ;
- un ordre n'est affirmé que s'il est garanti : deux entrées de la même transaction ont le même horodatage, un UUID v7 est aléatoire dans une même milliseconde ; un test qui dépend de « aujourd'hui » calcule la date avant et après l'action.

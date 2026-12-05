import { AuthConfig } from 'angular-oauth2-oidc';
import { OidcConfig } from '../config/app-config';

/**
 * Configuration OIDC du realm des agences (code + PKCE, client public). L'emetteur et le client
 * viennent de /config.json, lu au demarrage (AppConfigService) : aucune adresse n'est ecrite ici.
 *
 * Options verifiees dans les types de angular-oauth2-oidc 22.0.2 (classe AuthConfig) :
 * - requireHttps n'est pas renseigne : sa valeur par defaut 'remoteOnly' n'autorise HTTP
 *   que pour localhost ;
 * - PKCE est actif par defaut avec responseType 'code' (disablePKCE = false) ;
 * - le stockage des jetons est sessionStorage par defaut (aucun OAuthStorage fourni).
 */
export function createAuthConfig(origin: string, oidc: OidcConfig): AuthConfig {
  return {
    issuer: oidc.issuer,
    clientId: oidc.clientId,
    responseType: 'code',
    scope: 'openid profile email organization',
    redirectUri: origin + '/',
    postLogoutRedirectUri: origin + '/',
  };
}

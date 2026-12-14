import { provideHttpClient, withInterceptors, withXhr } from '@angular/common/http';
import {
  ApplicationConfig,
  inject,
  provideAppInitializer,
  provideBrowserGlobalErrorListeners,
} from '@angular/core';
import { provideRouter } from '@angular/router';
import { provideTranslateService } from '@ngx-translate/core';
import { provideTranslateHttpLoader } from '@ngx-translate/http-loader';
import { provideOAuthClient } from 'angular-oauth2-oidc';
import { routes } from './app.routes';
import { AuthService } from './core/auth/auth.service';
import { acceptLanguageInterceptor } from './core/http/accept-language.interceptor';
import { authTokenInterceptor } from './core/http/auth-token.interceptor';
import { DEFAULT_LANGUAGE, LanguageService } from './core/i18n/language.service';
import { registerAppLocales } from './core/i18n/locale-data';

// Donnees de langue fr et ar pour le DatePipe (dates affichees dans la langue courante).
registerAppLocales();

export const appConfig: ApplicationConfig = {
  providers: [
    provideBrowserGlobalErrorListeners(),
    provideRouter(routes),
    // XHR et non fetch : depuis Angular 22, le backend par defaut est FetchBackend, qui ne rapporte
    // aucune progression d'envoi (typings @angular/common/http 22.3, withFetch : « The Fetch API
    // doesn't support progress report on uploads » ; withXhr : « Use this feature if you want to
    // report progress on uploads as the Xhr API supports it »). Necessaire a la barre de progression
    // des envois de fichiers (ecrans Documents) ; tous les appels de l'application passent par XHR.
    // Intercepteurs fonctionnels seulement : l'intercepteur de la bibliotheque OIDC, enregistre
    // en HTTP_INTERCEPTORS par provideOAuthClient, n'est pas actif (pas de withInterceptorsFromDi).
    provideHttpClient(
      withXhr(),
      withInterceptors([acceptLanguageInterceptor, authTokenInterceptor]),
    ),
    // Sans configuration : aucun envoi automatique du jeton (authTokenInterceptor s'en charge).
    provideOAuthClient(),
    // Traductions chargees depuis public/i18n/<langue>.json
    provideTranslateService({
      loader: provideTranslateHttpLoader({ prefix: '/i18n/', suffix: '.json' }),
      fallbackLang: DEFAULT_LANGUAGE.code,
      lang: DEFAULT_LANGUAGE.code,
    }),
    // Langue appliquee (traductions + lang/dir sur <html>) avant le premier affichage
    provideAppInitializer(() => inject(LanguageService).init()),
    // Connexion OIDC, apres la langue (la langue courante est fixee de facon synchrone par
    // l'initialiseur precedent). Exception assumee au demarrage non bloquant : le retour de
    // connexion doit etre traite avant le routeur. init() ne rejette jamais.
    provideAppInitializer(() => inject(AuthService).init()),
  ],
};

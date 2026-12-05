# Image Keycloak optimisee (recette, lot 1). Construction depuis le dossier deploy/keycloak/ :
#   docker build -t agencysuite-keycloak .
# Options de build figees ici (liste de "kc.sh build --help" en 26.8.2) : base PostgreSQL et sondes
# de sante. Tout le reste est a l'execution (lot 2) : KC_DB_URL, KC_DB_USERNAME, KC_DB_PASSWORD,
# KC_HOSTNAME, KC_PROXY_HEADERS, KC_HTTP_ENABLED, import des realms. Aucun realm, aucun utilisateur,
# aucun mot de passe dans l'image. Le docker-compose.yml local reste en start-dev.

FROM quay.io/keycloak/keycloak:26.8.2 AS build
ENV KC_DB=postgres
ENV KC_HEALTH_ENABLED=true
RUN /opt/keycloak/bin/kc.sh build

FROM quay.io/keycloak/keycloak:26.8.2
COPY --from=build /opt/keycloak/ /opt/keycloak/
ENTRYPOINT ["/opt/keycloak/bin/kc.sh"]
CMD ["start", "--optimized"]

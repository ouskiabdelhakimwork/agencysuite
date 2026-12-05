# Image du frontend AgencySuite (recette, lot 1). Construction depuis le dossier frontend/ :
#   docker build -t agencysuite-frontend .
# L'image contient public/config.json avec les valeurs locales : en recette, ce fichier est
# remplace par un montage en lecture seule sur /srv/config.json.

# --- Build : Node 24 LTS (version exacte figee, plage d'Angular 22 : ^22.22.3 || ^24.15.0 || >=26).
FROM node:24.23.0-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
RUN npx ng build --configuration production

# --- Execution : Caddy 2 (version exacte figee), fichiers statiques sur le port 8080, non root.
FROM caddy:2.11.9-alpine
# Le binaire garde sa capacite cap_net_bind_service "permise" (=p, non effective) : il demarre sans
# capacites (cap_drop: ALL) et sous no-new-privileges, et n'en a pas besoin sur le port 8080.
RUN addgroup -S -g 10001 agencysuite \
    && adduser -S -D -H -u 10001 -G agencysuite -s /sbin/nologin agencysuite \
    && chown -R agencysuite:agencysuite /data /config
COPY Caddyfile /etc/caddy/Caddyfile
COPY --from=build /app/dist/frontend/browser/ /srv/
USER agencysuite
EXPOSE 8080

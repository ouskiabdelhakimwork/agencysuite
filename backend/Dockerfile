# Image du backend AgencySuite (recette, lot 1). Construction depuis le dossier backend/ :
#   docker build -t agencysuite-backend --build-arg GIT_SHA=<commit> .
# Aucune configuration ni aucun secret dans l'image : tout passe par les variables d'environnement
# (DB_URL, DB_USERNAME, DB_PASSWORD, KEYCLOAK_*, APP_BASE_URL, STORAGE_S3_*, AGENCYSUITE_MASTER_KEY).

# --- Build : JDK Temurin 25 (version exacte figee), tests lances par la CI, pas ici.
FROM eclipse-temurin:25.0.5.1_2-jdk-noble AS build
WORKDIR /workspace
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
COPY src/ src/
# Cache Maven de BuildKit : les dependances ne sont pas retelechargees a chaque construction
# (le cache reste sur la machine de build, jamais dans l'image). "sh ./mvnw" : le script n'a pas
# le bit executable dans le depot.
RUN --mount=type=cache,target=/root/.m2 sh ./mvnw -B -DskipTests package
# Extraction en couches (mode tools de Spring Boot 4.1) : dependances, chargeur, dependances
# SNAPSHOT, puis le code de l'application, chacun dans sa propre couche Docker.
RUN java -Djarmode=tools -jar target/agencysuite-backend-*.jar \
        extract --layers --application-filename application.jar --destination extracted

# --- Execution : JRE Temurin 25 (meme version), utilisateur non root.
FROM eclipse-temurin:25.0.5.1_2-jre-noble
RUN groupadd --system --gid 10001 agencysuite \
    && useradd --system --uid 10001 --gid agencysuite --no-create-home --shell /usr/sbin/nologin agencysuite
WORKDIR /app
# Du plus stable au plus changeant. Sans --launcher, application.jar est un jar ordinaire qui cite
# ses dependances (lib/) dans son manifeste : la couche spring-boot-loader est alors vide.
COPY --from=build /workspace/extracted/dependencies/ ./
COPY --from=build /workspace/extracted/spring-boot-loader/ ./
COPY --from=build /workspace/extracted/snapshot-dependencies/ ./
COPY --from=build /workspace/extracted/application/ ./
USER agencysuite
EXPOSE 8080
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"
# En dernier : le commit change a chaque build, les couches ci-dessus restent en cache.
ARG GIT_SHA=unknown
LABEL org.opencontainers.image.title="agencysuite-backend" \
      org.opencontainers.image.revision="${GIT_SHA}"
ENTRYPOINT ["java", "-jar", "application.jar"]

FROM eclipse-temurin:21-jdk-jammy AS build

WORKDIR /workspace

COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
COPY apps/api/pom.xml apps/api/pom.xml
COPY packages/rules-catalog/rules/ packages/rules-catalog/rules/

RUN ./mvnw --batch-mode --no-transfer-progress -pl apps/api -am dependency:go-offline

COPY apps/api/src/ apps/api/src/

RUN ./mvnw --batch-mode --no-transfer-progress -pl apps/api -am -DskipTests package

FROM eclipse-temurin:21-jre-jammy

RUN groupadd --system siteprobe \
    && useradd --system --gid siteprobe --home-dir /app siteprobe \
    && mkdir -p /app /var/lib/siteprobe/artifacts \
    && chown -R siteprobe:siteprobe /app /var/lib/siteprobe

WORKDIR /app

COPY --from=build --chown=siteprobe:siteprobe \
    /workspace/apps/api/target/siteprobe-api-*.jar /app/siteprobe-api.jar

ENV PORT=10000 \
    SITEPROBE_ARTIFACT_DIRECTORY=/var/lib/siteprobe/artifacts

USER siteprobe

EXPOSE 10000

ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/siteprobe-api.jar"]

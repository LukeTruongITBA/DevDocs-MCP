# Shared by all services. Pick one with: --build-arg MODULE=mcp-kb-server
FROM maven:3.9-eclipse-temurin-21 AS build
ARG MODULE
WORKDIR /app
COPY . .
# Tests run in CI, not in the image build.
RUN mvn -B -q -pl "$MODULE" -am package -DskipTests \
    && cp "$MODULE/target/$MODULE.jar" /app/app.jar

FROM eclipse-temurin:21-jre
RUN useradd --system --no-create-home app
WORKDIR /app
COPY --from=build /app/app.jar app.jar
USER app
ENTRYPOINT ["java", "-jar", "app.jar"]

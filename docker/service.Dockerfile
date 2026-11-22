# One Dockerfile for every Nimbus service. The jar is built on your machine first:
#   mvnw -q package -DskipTests
FROM eclipse-temurin:21-jre
ARG MODULE
COPY ${MODULE}/target/${MODULE}-0.1.0.jar /app/app.jar
ENTRYPOINT ["java", "-jar", "/app/app.jar"]

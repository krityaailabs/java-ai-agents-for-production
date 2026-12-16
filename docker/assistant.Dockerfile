# The assistant's image (section 24). Build the jar on your machine first, then the image:
#   ./mvnw -q -pl nimbus-assistant -am package -DskipTests
#   docker build -f docker/assistant.Dockerfile -t nimbus-assistant:0.1.0 .
#
# Stage one takes the jar apart into the layers that Spring Boot writes into it: the libraries in
# one, our own code with its recordings in another. Stage two copies them in that order, so that a
# change to our code rebuilds and ships the last layer only. (The jar also names a layer for the
# loader and one for snapshot libraries. Both are empty here: no launcher is extracted, because the
# image starts the jar with java -jar, and we use no snapshot versions.)
FROM eclipse-temurin:21-jre AS layers
WORKDIR /build
COPY nimbus-assistant/target/nimbus-assistant-0.1.0.jar application.jar
RUN java -Djarmode=tools -jar application.jar extract --layers --destination extracted

FROM eclipse-temurin:21-jre
# A user with no rights: what runs as this user cannot change the files of the image.
RUN useradd --system --uid 10001 --no-create-home nimbus
WORKDIR /app
COPY --from=layers /build/extracted/dependencies/ ./
COPY --from=layers /build/extracted/application/ ./
USER 10001
# The heap is sized from the memory limit of the container, not from the memory of the machine.
# And a process that has run out of heap ends, so that the cluster starts a new one, instead of going on half broken.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "application.jar"]

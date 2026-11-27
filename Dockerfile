# Build stage
FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -B -ntp dependency:go-offline
COPY src src
RUN ./mvnw -B -ntp -DskipTests package

# Runtime stage
FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S mediq && adduser -S mediq -G mediq
WORKDIR /app
COPY --from=build /workspace/target/*.jar app.jar
USER mediq
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]

# Stage 1: build the jar
FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /src
COPY pom.xml .
COPY src ./src
RUN mvn -B -DskipTests clean package

# Stage 2: run it
FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=build /src/target/smart-irrigation-backend.jar app.jar
COPY public ./public
EXPOSE 5000
CMD ["java", "-XX:MaxRAMPercentage=70", "-jar", "app.jar"]

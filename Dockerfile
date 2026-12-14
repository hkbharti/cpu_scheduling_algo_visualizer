FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
COPY src ./src
RUN mvn -B -ntp -DskipTests package \
    && mv target/*.jar /build/app.jar

FROM eclipse-temurin:21-jre-noble
WORKDIR /app
COPY --from=build /build/app.jar ./app.jar
USER 10001:10001
ENV PORT=8081
EXPOSE 8081
ENTRYPOINT ["java", "-jar", "/app/app.jar"]

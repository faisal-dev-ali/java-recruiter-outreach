FROM maven:3.9-eclipse-temurin-17 AS build

WORKDIR /app

COPY pom.xml .
COPY src ./src

RUN mvn clean package -DskipTests

FROM eclipse-temurin:17-jre

WORKDIR /app

COPY --from=build /app/target/*.jar app.jar

# Accounts are the only thing kept on disk. Mount a volume here to keep them.
ENV OUTREACH_USERS_FILE=/data/outreach-users.tsv
RUN mkdir /data

EXPOSE 80

ENTRYPOINT ["sh", "-c", "java -jar app.jar --server.port=${PORT:-80}"]
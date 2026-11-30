# Builds one service of the multi-module project: docker build --build-arg MODULE=ledgerflow-account-service .
FROM maven:3.9.9-eclipse-temurin-17 AS build
WORKDIR /workspace
COPY pom.xml .
COPY ledgerflow-common/pom.xml ledgerflow-common/
COPY ledgerflow-messaging/pom.xml ledgerflow-messaging/
COPY ledgerflow-account-service/pom.xml ledgerflow-account-service/
COPY ledgerflow-transfer-service/pom.xml ledgerflow-transfer-service/
ARG MODULE
RUN mvn -q -B -pl ${MODULE} -am dependency:go-offline -DskipTests || true
COPY . .
RUN mvn -q -B -pl ${MODULE} -am package -DskipTests -DskipITs \
    && cp ${MODULE}/target/*-service.jar /workspace/app.jar

FROM eclipse-temurin:17-jre
RUN useradd --system --uid 10001 ledgerflow
WORKDIR /app
COPY --from=build /workspace/app.jar app.jar
USER ledgerflow
ENV JAVA_OPTS="-Xms128m -Xmx384m -Duser.timezone=UTC"
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]

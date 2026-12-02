FROM maven:3.9.10-eclipse-temurin-21 AS build
WORKDIR /app

COPY pom.xml .
COPY .mvn .mvn
COPY mvnw .
RUN chmod +x mvnw

COPY src src
RUN mvn -B clean package -DskipTests

FROM eclipse-temurin:21-jre
WORKDIR /app

# Mitigacion CVE-2026-114938 (Java4Shell): corrupcion de memoria en el decoder
# Base64 intrinseco de HotSpot x86-64 (AVX-512 VBMI). -XX:-UseBASE64Intrinsics
# desactiva el fast path vulnerable; retirar al fijar un Temurin >= 21.0.13.1+2.
#
# Gate Trivy: parches de seguridad del SO (openssl) que la imagen base aun no trae,
# y se retira pebble (binario Go de la base, sin paquete apt y sin uso: el
# ENTRYPOINT arranca java directamente).
RUN apt-get update \
    && apt-get upgrade -y \
    && rm -rf /var/lib/apt/lists/* \
    && rm -f /usr/bin/pebble

COPY --from=build /app/target/*.jar java-app.jar

EXPOSE 8080
ENTRYPOINT ["sh", "-c", "java -XX:-UseBASE64Intrinsics -Duser.timezone=UTC -jar java-app.jar --server.port=${PORT:-8080}"]

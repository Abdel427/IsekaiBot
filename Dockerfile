FROM eclipse-temurin:17-jdk-alpine

# Installer Maven
RUN apk add --no-cache maven

WORKDIR /app

# Copier le projet Maven
COPY pom.xml .
COPY src ./src

# Construire le projet (télécharge les dépendances et compile)
RUN mvn -q -DskipTests package

# Lancer le bot (utilise le exec-maven-plugin dans pom.xml)
CMD ["mvn", "-q", "exec:java"]


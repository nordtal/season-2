# The preview's runtime: the JDK the build runs on, and pg_restore of the server's major version for --dump.
FROM eclipse-temurin:25-jdk-noble@sha256:0538ad255ad3893e3598b0b46f0314ae258481d483428c28f0ec3743602ac210

RUN apt-get update \
    && apt-get install --yes --no-install-recommends curl postgresql-common \
    && /usr/share/postgresql-common/pgdg/apt.postgresql.org.sh -y \
    && apt-get install --yes --no-install-recommends postgresql-client-17 \
    && rm -rf /var/lib/apt/lists/*

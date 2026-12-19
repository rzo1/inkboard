# syntax=docker/dockerfile:1.7
#
# Inkboard image: the official Apache TomEE 11.0.0-M2 MicroProfile zip (Maven Central, checksum-pinned) with
# Inkboard's container changes, the WAR pre-unpacked as webapps/ROOT, on eclipse-temurin:25-jre-alpine.
#
# Build (the WAR and the container jars come from Maven; the image build itself downloads only TomEE and the
# container libraries):
#   mvn -q -pl inkboard-app -am package -DskipTests        # inkboard-app/target/inkboard.war + target/tomee-lib/*.jar
#   docker build -t inkboard:latest .
# or simply: scripts/build-image.sh  (multi-arch: scripts/build-image.sh --platform linux/amd64,linux/arm64 --push ...)
#
# What the image contains (THIRD_PARTY.md "Docker image"):
#   /usr/local/tomee   TomEE MicroProfile, trimmed (no Windows launchers, no native sources, no default webapps),
#                      lib/ changes: - slf4j-jdk14, + Log4j2 (api, core, jul, slf4j2-impl), + PostgreSQL JDBC,
#                      + inkboard-resolver.jar (JEP 418 resolver guard), + inkboard-tomcat.jar (start guard);
#                      bin/setenv.sh, conf/server.xml and conf/log4j2.xml from inkboard-app/src/main/tomee;
#                      webapps/ROOT = the unpacked Inkboard WAR. Root-owned, read-only for the app user.
#   /data              volume: secret.key, weather cache (UID/GID 568)
#   temp/ work/ logs/  below /usr/local/tomee, writable by 568 (tmpfs mounts with a read-only root file system)
#
# The <libs> list of inkboard-app/pom.xml (tomee:run, the DistributionIT distribution) and the ARGs below must name the
# same versions; DockerfileTest (inkboard-app) checks them against the POMs.

ARG BASE=eclipse-temurin:25-jre-alpine

# ---- build stage: architecture independent (unzip, javac), runs on the build machine's platform -----------------
FROM --platform=$BUILDPLATFORM eclipse-temurin:25-jdk AS build
ARG TOMEE_VERSION=11.0.0-M2
ARG LOG4J_VERSION=2.26.1
ARG POSTGRESQL_VERSION=42.7.15
ARG CENTRAL=https://repo.maven.apache.org/maven2

# SHA-256 of the artifacts whose SHA-1 equals Maven Central's .sha1. --chmod=644: ADD from a URL creates 0600 root
# files, which the app user could not read (JUL would fall back, OpenEJB would not start).
ADD --chmod=644 --checksum=sha256:f6c3c756e4bb3ff859da93f497c0b53e845bf2c2f0ce7579a2e031f0579639d7 \
    ${CENTRAL}/org/apache/tomee/apache-tomee/${TOMEE_VERSION}/apache-tomee-${TOMEE_VERSION}-microprofile.zip /tmp/tomee.zip
ADD --chmod=644 --checksum=sha256:f1810a4704ccce019d02bba029dc02a4f2ac0c997f647b465e7d409c1927f822 \
    ${CENTRAL}/org/apache/logging/log4j/log4j-api/${LOG4J_VERSION}/log4j-api-${LOG4J_VERSION}.jar /tmp/lib/
ADD --chmod=644 --checksum=sha256:2ec8c3bf5a6d7c89be8620116a2fc973f7dda1ad0261ad393c4d4726edfd3dcb \
    ${CENTRAL}/org/apache/logging/log4j/log4j-core/${LOG4J_VERSION}/log4j-core-${LOG4J_VERSION}.jar /tmp/lib/
ADD --chmod=644 --checksum=sha256:6ac54ce38bdf0334d36b9ff30433c2a650e37747b907d6e040e9d47d12659e9f \
    ${CENTRAL}/org/apache/logging/log4j/log4j-jul/${LOG4J_VERSION}/log4j-jul-${LOG4J_VERSION}.jar /tmp/lib/
ADD --chmod=644 --checksum=sha256:cbdfb4c2bcc10f0927c61036db54924250f3924ecd13ea913cefe4f99c08fa66 \
    ${CENTRAL}/org/apache/logging/log4j/log4j-slf4j2-impl/${LOG4J_VERSION}/log4j-slf4j2-impl-${LOG4J_VERSION}.jar /tmp/lib/
ADD --chmod=644 --checksum=sha256:9776fca62dfc84f312d5c1aff9791f6f3cf56d518a8eca4a3a8dca7a95ef8881 \
    ${CENTRAL}/org/postgresql/postgresql/${POSTGRESQL_VERSION}/postgresql-${POSTGRESQL_VERSION}.jar /tmp/lib/

# the healthcheck probe (docker/HealthProbe.java)
COPY docker/HealthProbe.java /src/probe/
RUN javac --release 25 -d /out/probe /src/probe/HealthProbe.java

RUN mkdir -p /out && cd /out && jar -xf /tmp/tomee.zip && mv apache-tomee-microprofile-${TOMEE_VERSION} tomee \
 && cd /out/tomee \
 # trim: Windows launchers, native sources, *.original copies, docs, default webapps, logs/temp/work of the zip
 && rm -rf bin/*.bat bin/*.exe bin/*.tar.gz bin/*.original conf/*.original logs temp work webapps/* \
           BUILDING.txt CONTRIBUTING.md README.md RELEASE-NOTES RUNNING.txt \
 # Log4j2 is the only SLF4J provider (TomEE's SLF4J -> JUL binding removed)
 && rm lib/slf4j-jdk14-*.jar \
 && cp /tmp/lib/*.jar lib/ \
 # created at build time: conf/ is read-only at runtime
 && mkdir -p conf/Catalina/localhost conf/conf.d logs temp work webapps/ROOT
# TomEE's defaults of its server services: TomEE writes them on first start if missing, which fails on a read-only conf/
COPY docker/conf.d/ /out/tomee/conf/conf.d/
# Inkboard's container configuration, the same files as tomee:run and DistributionIT use
COPY inkboard-app/src/main/tomee/bin/setenv.sh /out/tomee/bin/setenv.sh
COPY inkboard-app/src/main/tomee/conf/server.xml inkboard-app/src/main/tomee/conf/log4j2.xml /out/tomee/conf/
# JEP 418 resolver guard and the start guard (built by inkboard-app into target/tomee-lib)
COPY inkboard-app/target/tomee-lib/inkboard-resolver.jar inkboard-app/target/tomee-lib/inkboard-tomcat.jar /out/tomee/lib/
COPY inkboard-app/target/inkboard.war /tmp/ROOT.war

RUN cd /out/tomee/webapps/ROOT && jar -xf /tmp/ROOT.war \
 && cd /out/tomee \
 # image-only server.xml changes: no shutdown port (the container is stopped with SIGTERM), no auto deployment
 # (webapps/ROOT is immutable); the build fails if the stock values are not there to replace
 && grep -q '<Server port="8005" shutdown="SHUTDOWN">' conf/server.xml \
 && grep -q 'autoDeploy="true"' conf/server.xml \
 && sed -i -e 's|<Server port="8005" shutdown="SHUTDOWN">|<Server port="-1" shutdown="SHUTDOWN">|' \
           -e 's|autoDeploy="true"|autoDeploy="false"|' conf/server.xml \
 && grep -q '<Server port="-1"' conf/server.xml && grep -q 'autoDeploy="false"' conf/server.xml \
 # no EJB-over-HTTP endpoint (/tomee/ejb): tomee.remote.support must not be switched on anywhere
 && ! grep -rqE '^[[:space:]]*tomee\.remote\.support[[:space:]]*=[[:space:]]*true' conf \
 # the start guard is declared, the resolver guard is on the JVM class path (setenv.sh), the container jars exist
 && grep -q 'dev.inkboard.tomcat.ApplicationStartGuard' conf/server.xml \
 && grep -q 'lib/inkboard-resolver.jar' bin/setenv.sh \
 && ! ls lib/slf4j-jdk14-*.jar >/dev/null 2>&1 \
 && ls lib/log4j-api-*.jar lib/log4j-core-*.jar lib/log4j-jul-*.jar lib/log4j-slf4j2-impl-*.jar lib/postgresql-*.jar \
       lib/inkboard-resolver.jar lib/inkboard-tomcat.jar >/dev/null \
 && ls webapps/ROOT/WEB-INF/lib/inkboard-core-*.jar webapps/ROOT/index.html >/dev/null \
 # readable for everybody, owned by root; whatever the modes in the build context were
 && chmod -R a+rX,go-w /out/tomee && chmod 755 bin/*.sh

# ---- runtime stage --------------------------------------------------------------------------------------------------
FROM ${BASE}
LABEL org.opencontainers.image.title="Inkboard" \
      org.opencontainers.image.description="E-ink dashboard server for jailbroken Kindles (TomEE 11 MicroProfile, PostgreSQL)"

# fixed UID/GID 568 = the TrueNAS SCALE "apps" user; written directly, so it works on Alpine, Ubuntu and UBI bases.
# temp/work/logs belong to it (writable without tmpfs too); with read_only they are tmpfs mounts (docker-compose.yml).
RUN echo 'inkboard:x:568:' >> /etc/group \
 && echo 'inkboard:x:568:568:Inkboard:/nonexistent:/sbin/nologin' >> /etc/passwd \
 && mkdir -p /data && chown 568:568 /data && chmod 750 /data
COPY --from=build /out/tomee /usr/local/tomee
COPY --from=build /out/probe /opt/inkboard/probe
COPY --chmod=755 docker/inkboard-healthcheck /usr/local/bin/inkboard-healthcheck
RUN chown 568:568 /usr/local/tomee/temp /usr/local/tomee/work /usr/local/tomee/logs

ENV CATALINA_HOME=/usr/local/tomee \
    CATALINA_BASE=/usr/local/tomee \
    INKBOARD_DATA_DIR=/data
ENV PATH=${CATALINA_HOME}/bin:${PATH}
WORKDIR /usr/local/tomee
USER 568:568
VOLUME /data
EXPOSE 8080
# healthy only on HTTP 200 from /health/ready (503: database down or starting; 404: no application)
HEALTHCHECK --interval=30s --timeout=10s --start-period=120s --start-interval=5s --retries=3 \
  CMD ["/usr/local/bin/inkboard-healthcheck"]
# catalina.sh "run" ends with exec: the JVM is PID 1 and gets SIGTERM from "docker stop" directly; Tomcat's shutdown
# hook undeploys the application and closes the pools (stop_grace_period 30 s in docker-compose.yml)
STOPSIGNAL SIGTERM
ENTRYPOINT ["/usr/local/tomee/bin/catalina.sh", "run"]

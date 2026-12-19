#!/bin/sh
#
# Read by bin/catalina.sh of the Inkboard TomEE distribution (target/inkboard-tomee, Docker image).
# Makes Log4j2 the only logging backend of the server; the configuration is conf/log4j2.xml.
#
# The Log4j2 jars are in lib/ (see <libs> of the tomee-maven-plugin in inkboard-app/pom.xml).
# log4j-api, log4j-core and log4j-jul must be on the JVM class path as well: the JDK loads the
# class named by java.util.logging.manager with the system class loader, before Tomcat's own
# class loaders exist.

#
# inkboard-resolver.jar (JEP 418 resolver guard: refuses lookups answering link-local/metadata addresses for the
# whole JVM) must be on the JVM class path too: the JDK loads InetAddressResolverProvider implementations with the
# system class loader. The application logs at startup whether the guard is active.

for inkboard_jar in "$CATALINA_HOME"/lib/log4j-api-*.jar "$CATALINA_HOME"/lib/log4j-core-*.jar "$CATALINA_HOME"/lib/log4j-jul-*.jar "$CATALINA_HOME"/lib/inkboard-resolver.jar; do
  if [ -z "$CLASSPATH" ]; then
    CLASSPATH="$inkboard_jar"
  else
    CLASSPATH="$CLASSPATH:$inkboard_jar"
  fi
done
unset inkboard_jar

# replaces Tomcat's default (org.apache.juli.ClassLoaderLogManager)
LOGGING_MANAGER="-Djava.util.logging.manager=org.apache.logging.log4j.jul.LogManager"
# conf/logging.properties is JULI's configuration; with Log4j2 as log manager it must not be read
CATALINA_LOGGING_CONFIG="-Dnop"

CATALINA_OPTS="$CATALINA_OPTS -Dopenejb.log.factory=log4j2 -Dlog4j2.configurationFile=\"$CATALINA_BASE/conf/log4j2.xml\" -Djava.awt.headless=true -Dlog4j2.julLoggerAdapter=org.apache.logging.log4j.jul.CoreLoggerAdapter"
# After an OutOfMemoryError the JVM (pools, caches, scheduler threads) is undefined: exit, so the container
# restarts cleanly instead of answering half-broken.
CATALINA_OPTS="$CATALINA_OPTS -XX:+ExitOnOutOfMemoryError"
# Heap = half of the container memory limit (JRE default: a quarter). Rendering, a calendar parse at
# its limits and the weather and calendar caches need room; the container should get at least 768 MB.
CATALINA_OPTS="$CATALINA_OPTS -XX:MaxRAMPercentage=50"

# fontconfig (used by the JDK on Linux when it looks up fonts) writes its cache to $XDG_CACHE_HOME/fontconfig, by
# default ~/.cache. In the image the home directory does not exist and the root file system is read-only, which
# logged "Fontconfig error: No writable cache directories" on the first render. Point it at the temp directory
# (a tmpfs owned by the server user in docker-compose.yml) unless the environment sets it.
if [ -z "$XDG_CACHE_HOME" ]; then
  XDG_CACHE_HOME="${CATALINA_TMPDIR:-$CATALINA_BASE/temp}/cache"
  export XDG_CACHE_HOME
fi
mkdir -p "$XDG_CACHE_HOME" 2>/dev/null || true

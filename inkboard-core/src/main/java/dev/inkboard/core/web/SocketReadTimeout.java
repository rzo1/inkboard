package dev.inkboard.core.web;

import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletRequestWrapper;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * The read timeout of the connection a request came in on, so that one blocking read of the body
 * waits at most until the body deadline ({@link RequestGuardFilter#BODY_DEADLINE}) instead of the
 * connector's whole {@code connectionTimeout}. The Servlet API has no per-read timeout; Tomcat keeps
 * it on the socket wrapper ({@code SocketWrapperBase.setReadTimeout}, read again before every
 * blocking read). Reached by reflection: request facade -> Catalina request -> coyote request ->
 * processor -> socket wrapper. If anything on that path is missing (another container, another
 * Tomcat version), this is a no-op ({@link #NONE}) and the connector's {@code connectionTimeout}
 * bounds each read, logged once at INFO. The original value is restored after the body is read.
 */
abstract class SocketReadTimeout {

    private static final Logger LOG = LogManager.getLogger(SocketReadTimeout.class);
    private static final AtomicBoolean WARNED = new AtomicBoolean();

    static final SocketReadTimeout NONE = new SocketReadTimeout() {
        @Override
        void set(long millis) {
        }

        @Override
        void restore() {
        }
    };

    /** Sets the read timeout for the next blocking reads. */
    abstract void set(long millis);

    /** Puts the original timeout back. */
    abstract void restore();

    static SocketReadTimeout of(ServletRequest request) {
        try {
            ServletRequest inner = request;
            while (inner instanceof ServletRequestWrapper wrapper) {
                inner = wrapper.getRequest();
            }
            Object catalina = field(inner, "request");
            Object coyote = catalina.getClass().getMethod("getCoyoteRequest").invoke(catalina);
            Object processor = field(coyote, "hook");
            Object wrapper = field(processor, "socketWrapper");
            Method get = wrapper.getClass().getMethod("getReadTimeout");
            Method set = wrapper.getClass().getMethod("setReadTimeout", long.class);
            long original = (long) get.invoke(wrapper);
            return new SocketReadTimeout() {
                @Override
                void set(long millis) {
                    try {
                        set.invoke(wrapper, millis);
                    } catch (ReflectiveOperationException | RuntimeException e) {
                        LOG.debug("Could not set the read timeout", e);
                    }
                }

                @Override
                void restore() {
                    set(original);
                }
            };
        } catch (ReflectiveOperationException | RuntimeException e) {
            if (WARNED.compareAndSet(false, true)) {
                LOG.info("Per-read body timeout not available ({}); the connector's connectionTimeout bounds each read",
                        e.toString());
            }
            return NONE;
        }
    }

    /** A field of the object's class or a superclass. */
    private static Object field(Object target, String name) throws ReflectiveOperationException {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                Object value = field.get(target);
                if (value == null) {
                    throw new NoSuchFieldException(name + " is null");
                }
                return value;
            } catch (NoSuchFieldException e) {
                // try the superclass
            }
        }
        throw new NoSuchFieldException(name);
    }
}

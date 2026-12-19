import java.net.HttpURLConnection;
import java.net.URI;

/**
 * Docker HEALTHCHECK of the Inkboard image (no curl/wget needed, independent of the base image): exit 0 only on
 * HTTP 200 from the given URL (default {@code http://127.0.0.1:8080/health/ready}). Anything else is unhealthy:
 * 503 (database down, still starting), 404 (an application that did not deploy), a redirect (not followed), a
 * timeout or a refused connection. Compiled in the build stage of the Dockerfile; run by
 * {@code /usr/local/bin/inkboard-healthcheck} with a tiny heap.
 */
public final class HealthProbe {

    private HealthProbe() {
    }

    public static void main(String[] args) {
        String url = args.length > 0 ? args[0] : "http://127.0.0.1:8080/health/ready";
        try {
            HttpURLConnection connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(3_000);
            connection.setReadTimeout(7_000);
            connection.setUseCaches(false);
            int status = connection.getResponseCode();
            System.out.println(url + " -> " + status);
            System.exit(status == 200 ? 0 : 1);
        } catch (Exception e) {
            System.out.println(url + " -> " + e);
            System.exit(1);
        }
    }
}

package dev.inkboard.core.web;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.annotation.WebFilter;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

/**
 * TomEE's MicroProfile flavor publishes a generated OpenAPI document of all REST resources at
 * {@code /openapi} for every web application, without authentication and without a switch to turn
 * it off. Inkboard does not use it, and it would list the admin API to anyone on the network, so
 * the path answers 404.
 */
@WebFilter(filterName = "inkboard-openapi-block", urlPatterns = {"/openapi", "/openapi/*"})
public class OpenApiBlockFilter implements Filter {

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        ((HttpServletResponse) response).sendError(HttpServletResponse.SC_NOT_FOUND);
    }
}

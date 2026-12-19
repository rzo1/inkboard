package dev.inkboard.calendar.caldav;

import dev.inkboard.calendar.http.CalendarFetchException;
import dev.inkboard.calendar.http.CalendarFetchException.Failure;
import dev.inkboard.calendar.model.FeedProblem;
import java.io.IOException;
import java.io.StringReader;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

/**
 * Parses a WebDAV {@code multistatus} (RFC 4918) answer of a CalDAV {@code calendar-query}
 * (RFC 4791). Namespace-aware, so any prefixes work (SOGo, Nextcloud, Radicale, ... all differ).
 * DTDs and external entities are rejected (XXE).
 */
public final class MultistatusParser {

    static final String DAV = "DAV:";
    static final String CALDAV = "urn:ietf:params:xml:ns:caldav";

    private static final Pattern STATUS = Pattern.compile("HTTP/\\d+(?:\\.\\d+)?\\s+(\\d{3})");

    private MultistatusParser() {
    }

    /** Resources with calendar data and the response elements that had none. */
    public record Parsed(List<CalDavResource> resources, List<FeedProblem> skipped) {

        public Parsed {
            resources = List.copyOf(resources);
            skipped = List.copyOf(skipped);
        }
    }

    /**
     * @param base request URI; relative hrefs are resolved against it
     * @throws CalendarFetchException ({@link Failure#INVALID_RESPONSE}) if the text is no multistatus document
     */
    public static Parsed parse(String xml, URI base) {
        Element root = parseXml(xml).getDocumentElement();
        if (!isElement(root, DAV, "multistatus")) {
            throw new CalendarFetchException(Failure.INVALID_RESPONSE,
                    "Expected a DAV:multistatus answer, got <" + root.getNodeName() + ">");
        }
        List<CalDavResource> resources = new ArrayList<>();
        List<FeedProblem> skipped = new ArrayList<>();
        for (Element response : children(root, DAV, "response")) {
            Element hrefElement = firstChild(response, DAV, "href");
            String rawHref = hrefElement == null ? "" : hrefElement.getTextContent().strip();
            if (rawHref.isEmpty()) {
                skipped.add(new FeedProblem(base.toString(), "", "Response without href"));
                continue;
            }
            URI href;
            try {
                href = resolve(base, rawHref);
            } catch (URISyntaxException e) {
                skipped.add(new FeedProblem(base.toString(), "", "Response with an invalid href (" + rawHref.length() + " characters)"));
                continue;
            }
            Element responseStatus = firstChild(response, DAV, "status");
            if (responseStatus != null) {
                int code = statusCode(responseStatus.getTextContent());
                if (code < 200 || code > 299) {
                    skipped.add(new FeedProblem(href.toString(), "", "Status " + code));
                    continue;
                }
            }
            String etag = "";
            String calendarData = null;
            for (Element propstat : children(response, DAV, "propstat")) {
                Element statusElement = firstChild(propstat, DAV, "status");
                int code = statusElement == null ? 200 : statusCode(statusElement.getTextContent());
                if (code < 200 || code > 299) {
                    // e.g. "HTTP/1.1 404 Not Found" for properties the server does not have
                    continue;
                }
                Element prop = firstChild(propstat, DAV, "prop");
                if (prop == null) {
                    continue;
                }
                Element etagElement = firstChild(prop, DAV, "getetag");
                if (etagElement != null && !etagElement.getTextContent().isBlank()) {
                    etag = etagElement.getTextContent().strip();
                }
                Element dataElement = firstChild(prop, CALDAV, "calendar-data");
                if (dataElement != null && !dataElement.getTextContent().isBlank()) {
                    calendarData = dataElement.getTextContent();
                }
            }
            if (calendarData == null) {
                if (!samePath(href, base)) {
                    skipped.add(new FeedProblem(href.toString(), "", "No calendar-data in the answer"));
                }
                continue;
            }
            resources.add(new CalDavResource(href, etag, calendarData));
        }
        return new Parsed(resources, skipped);
    }

    static URI resolve(URI base, String href) throws URISyntaxException {
        URI uri;
        try {
            uri = new URI(href);
        } catch (URISyntaxException e) {
            // servers sometimes send unencoded characters such as spaces or '@' in paths
            uri = new URI(null, null, href, null);
        }
        return base.resolve(uri);
    }

    private static boolean samePath(URI a, URI b) {
        String pa = a.getPath() == null ? "" : a.getPath().replaceAll("/+$", "");
        String pb = b.getPath() == null ? "" : b.getPath().replaceAll("/+$", "");
        return pa.equals(pb);
    }

    static int statusCode(String statusLine) {
        Matcher m = STATUS.matcher(statusLine == null ? "" : statusLine.strip());
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }

    private static Document parseXml(String xml) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            DocumentBuilder builder = factory.newDocumentBuilder();
            builder.setErrorHandler(new org.xml.sax.ErrorHandler() {
                @Override
                public void warning(org.xml.sax.SAXParseException e) {
                    // not relevant for a non-validating parse
                }

                @Override
                public void error(org.xml.sax.SAXParseException e) throws SAXException {
                    throw e;
                }

                @Override
                public void fatalError(org.xml.sax.SAXParseException e) throws SAXException {
                    throw e;
                }
            });
            return builder.parse(new InputSource(new StringReader(xml == null ? "" : xml)));
        } catch (ParserConfigurationException e) {
            throw new IllegalStateException("XML parser cannot be configured securely", e);
        } catch (SAXException | IOException e) {
            throw new CalendarFetchException(Failure.INVALID_RESPONSE,
                    "The CalDAV answer is not well-formed XML (" + e.getMessage() + ")", e);
        }
    }

    private static boolean isElement(Node node, String namespace, String localName) {
        return node instanceof Element
                && namespace.equals(node.getNamespaceURI())
                && localName.equals(node.getLocalName());
    }

    private static List<Element> children(Element parent, String namespace, String localName) {
        List<Element> result = new ArrayList<>();
        for (Node child = parent.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (isElement(child, namespace, localName)) {
                result.add((Element) child);
            }
        }
        return result;
    }

    private static Element firstChild(Element parent, String namespace, String localName) {
        for (Node child = parent.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (isElement(child, namespace, localName)) {
                return (Element) child;
            }
        }
        return null;
    }
}

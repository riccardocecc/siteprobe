package dev.siteprobe.api.crawl;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

import org.springframework.stereotype.Component;

import dev.siteprobe.api.crawl.SitemapObservation.SitemapDocumentKind;
import dev.siteprobe.api.crawl.SitemapObservation.SitemapEntryType;

@Component
final class SitemapParser {

	static final int MAX_UNCOMPRESSED_BYTES = 10 * 1024 * 1024;
	static final int MAX_ENTRIES_PER_FILE = 10_000;
	private static final int MAX_LOCATION_CHARACTERS = 4_096;
	private static final String SITEMAP_NAMESPACE = "http://www.sitemaps.org/schemas/sitemap/0.9";

	ParsedSitemap parse(byte[] body) {
		byte[] xml = isGzip(body) ? decompress(body) : body;
		XMLInputFactory factory = XMLInputFactory.newFactory();
		set(factory, XMLInputFactory.SUPPORT_DTD, false);
		set(factory, "javax.xml.stream.isSupportingExternalEntities", false);
		set(factory, XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, false);
		factory.setXMLResolver((publicId, systemId, baseUri, namespace) -> {
			throw new XMLStreamException("External XML resources are disabled.");
		});

		try (InputStream input = new ByteArrayInputStream(xml)) {
			return read(factory.createXMLStreamReader(input), isGzip(body), xml.length);
		}
		catch (XMLStreamException | IOException exception) {
			throw new SitemapParseException(
					"SITEMAP_XML_INVALID", "The sitemap XML is invalid or unsafe.", exception);
		}
	}

	private ParsedSitemap read(
			XMLStreamReader reader,
			boolean compressed,
			int uncompressedBytes) throws XMLStreamException {
		SitemapDocumentKind kind = null;
		SitemapEntryType currentType = null;
		String location = null;
		String lastModified = null;
		String capture = null;
		StringBuilder text = new StringBuilder();
		int depth = 0;
		List<ParsedEntry> entries = new ArrayList<>();

		try {
			while (reader.hasNext()) {
				int event = reader.next();
				if (event == XMLStreamConstants.DTD || event == XMLStreamConstants.ENTITY_REFERENCE) {
					throw new SitemapParseException(
							"SITEMAP_XML_ENTITY_FORBIDDEN",
							"DTD and entity expansion are not allowed in sitemaps.");
				}
				if (event == XMLStreamConstants.START_ELEMENT) {
					depth++;
					String localName = reader.getLocalName();
					if (depth == 1) {
						kind = rootKind(localName, reader.getNamespaceURI());
					}
					else if (depth == 2 && kind != null) {
						currentType = entryType(kind, localName, reader.getNamespaceURI());
						location = null;
						lastModified = null;
					}
					else if (depth == 3 && currentType != null
							&& SITEMAP_NAMESPACE.equals(reader.getNamespaceURI())
							&& (localName.equals("loc") || localName.equals("lastmod"))) {
						capture = localName;
						text.setLength(0);
					}
				}
				else if ((event == XMLStreamConstants.CHARACTERS || event == XMLStreamConstants.CDATA)
						&& capture != null) {
					if (text.length() + reader.getTextLength() > MAX_LOCATION_CHARACTERS) {
						throw new SitemapParseException(
								"SITEMAP_VALUE_TOO_LONG", "A sitemap value exceeds the safe length limit.");
					}
					text.append(reader.getText());
				}
				else if (event == XMLStreamConstants.END_ELEMENT) {
					String localName = reader.getLocalName();
					if (depth == 3 && capture != null && localName.equals(capture)) {
						if (capture.equals("loc")) {
							location = text.toString().strip();
						}
						else {
							lastModified = text.toString().strip();
						}
						capture = null;
					}
					else if (depth == 2 && currentType != null) {
						if (location == null || location.isBlank()) {
							throw new SitemapParseException(
									"SITEMAP_LOCATION_MISSING", "A sitemap entry has no loc value.");
						}
						if (entries.size() >= MAX_ENTRIES_PER_FILE) {
							throw new SitemapParseException(
									"SITEMAP_ENTRY_LIMIT", "The sitemap entry limit was reached.");
						}
						entries.add(new ParsedEntry(currentType, location, lastModified));
						currentType = null;
					}
					depth--;
				}
			}
		}
		finally {
			reader.close();
		}
		if (kind == null) {
			throw new SitemapParseException(
					"SITEMAP_ROOT_UNSUPPORTED", "The sitemap root element is unsupported.");
		}
		return new ParsedSitemap(kind, entries, compressed, uncompressedBytes);
	}

	private static SitemapDocumentKind rootKind(String localName, String namespace) {
		if (!SITEMAP_NAMESPACE.equals(namespace)) {
			throw new SitemapParseException(
					"SITEMAP_NAMESPACE_INVALID", "The sitemap namespace is missing or invalid.");
		}
		return switch (localName) {
			case "urlset" -> SitemapDocumentKind.URLSET;
			case "sitemapindex" -> SitemapDocumentKind.INDEX;
			default -> throw new SitemapParseException(
					"SITEMAP_ROOT_UNSUPPORTED", "The sitemap root element is unsupported.");
		};
	}

	private static SitemapEntryType entryType(
			SitemapDocumentKind kind,
			String localName,
			String namespace) {
		if (!SITEMAP_NAMESPACE.equals(namespace)) {
			return null;
		}
		if (kind == SitemapDocumentKind.URLSET && localName.equals("url")) {
			return SitemapEntryType.URL;
		}
		if (kind == SitemapDocumentKind.INDEX && localName.equals("sitemap")) {
			return SitemapEntryType.SITEMAP;
		}
		return null;
	}

	private static byte[] decompress(byte[] body) {
		try (GZIPInputStream input = new GZIPInputStream(new ByteArrayInputStream(body))) {
			return readBounded(input);
		}
		catch (IOException exception) {
			throw new SitemapParseException(
					"SITEMAP_GZIP_INVALID", "The compressed sitemap is invalid.", exception);
		}
	}

	private static byte[] readBounded(InputStream input) throws IOException {
		ByteArrayOutputStream output = new ByteArrayOutputStream(8_192);
		byte[] buffer = new byte[8_192];
		while (output.size() <= MAX_UNCOMPRESSED_BYTES) {
			int remaining = MAX_UNCOMPRESSED_BYTES + 1 - output.size();
			int read = input.read(buffer, 0, Math.min(buffer.length, remaining));
			if (read < 0) {
				return output.toByteArray();
			}
			output.write(buffer, 0, read);
		}
		throw new SitemapParseException(
				"SITEMAP_UNCOMPRESSED_LIMIT", "The uncompressed sitemap exceeds the safe byte limit.");
	}

	private static boolean isGzip(byte[] body) {
		return body.length >= 2 && (body[0] & 0xff) == 0x1f && (body[1] & 0xff) == 0x8b;
	}

	private static void set(XMLInputFactory factory, String property, Object value) {
		try {
			factory.setProperty(property, value);
		}
		catch (IllegalArgumentException exception) {
			throw new IllegalStateException("The XML parser does not support a required security property.", exception);
		}
	}

	record ParsedSitemap(
			SitemapDocumentKind kind,
			List<ParsedEntry> entries,
			boolean compressed,
			int uncompressedBytes) {

		ParsedSitemap {
			entries = List.copyOf(entries);
		}
	}

	record ParsedEntry(SitemapEntryType type, String location, String lastModified) {
	}

	static final class SitemapParseException extends RuntimeException {
		private final String errorCode;

		SitemapParseException(String errorCode, String message) {
			super(message);
			this.errorCode = errorCode;
		}

		SitemapParseException(String errorCode, String message, Throwable cause) {
			super(message, cause);
			this.errorCode = errorCode;
		}

		String errorCode() {
			return errorCode;
		}
	}
}

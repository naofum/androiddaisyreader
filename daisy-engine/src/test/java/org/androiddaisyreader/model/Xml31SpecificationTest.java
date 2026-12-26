package org.androiddaisyreader.model;

import junit.framework.TestCase;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

public class Xml31SpecificationTest extends TestCase {
	private static final String PATH_EBOOK_31 = "./sdcard/files-used-for-testing/testfiles/miniepub31";
	private static final String XHTML_NAME = "valentinhauy11.html";

	protected void setUp() throws Exception {
		super.setUp();
	}

	@SuppressWarnings("deprecation")
	public void testReadFromPath() throws IOException {
		BookContext bookContext = openBook();
		InputStream contents = bookContext.getResource(XHTML_NAME);
		List<XmlModel> listModel = Xml31Specification.readFromStream(contents);
		assertEquals(9, listModel.size());
	}

	public void testNestedSpan() throws IOException {
		String xhtml = "<html><body>"
				+ "<h1>見出し(IDなし)</h1>"
				+ "<div class=\"article-body\">"
				+ "<span id=\"s001_0001\"><p>本文A <span>入れ子</span></p></span>"
				+ "</div>"
				+ "</body></html>";
		List<XmlModel> models = Xml31Specification.readFromStream(
				new ByteArrayInputStream(xhtml.getBytes(StandardCharsets.UTF_8)));
		assertEquals(1, models.size());
		assertEquals("s001_0001", models.get(0).getId());
		assertTrue(models.get(0).getText().contains("本文A"));
		assertTrue(models.get(0).getText().contains("入れ子"));
	}

	public void testHeadingIdAndBodySpan() throws IOException {
		String xhtml = "<html><body>"
				+ "<h1 id=\"title_0001\">見出し</h1>"
				+ "<div class=\"article-body\">"
				+ "<span id=\"s001_0001\">"
				+ "<p>本文A</p><p>本文B</p>"
				+ "</span></div>"
				+ "</body></html>";
		List<XmlModel> models = Xml31Specification.readFromStream(
				new ByteArrayInputStream(xhtml.getBytes(StandardCharsets.UTF_8)));
		assertEquals(2, models.size());
		assertEquals("title_0001", models.get(0).getId());
		assertEquals("見出し", models.get(0).getText());
		assertEquals("s001_0001", models.get(1).getId());
		assertTrue(models.get(1).getText().contains("本文A"));
		assertTrue(models.get(1).getText().contains("本文B"));
	}
	
	private BookContext openBook(){
		BookContext bookContext;
		File directory = new File(PATH_EBOOK_31 + File.separator + XHTML_NAME);
		boolean isDirectory = directory.isDirectory();
		if (isDirectory) {
			bookContext = new FileSystemContext(PATH_EBOOK_31);
		} else {
			bookContext = new FileSystemContext(directory.getParent());
		}
		return bookContext;
	}

}

package us.bringardner.parley.mail.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Properties;


import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import us.bringardner.parley.files.FileSource;
import us.bringardner.parley.logging.testing.ErrorsExpected;

/**
 * How a server finds a mail store, on any file system, the same way for every mail server:
 * <ol>
 * <li>parley.mail.dataStore (a path or a filesource: URL) is where the server's data is, and parley.mail.root is a path
 * inside it;</li>
 * <li>with no root, the data store itself is the root;</li>
 * <li>a root that is a filesource: URL says it all, and the data store isn't used;</li>
 * <li>with no data store, a root is a path on the default file system.</li>
 * </ol>
 * A server's own root (parley.mail.a.root) wins over the suite's. A root that can't be opened stops the start, saying
 * why, without the URL's settings. No socket is opened: only the server's preparation to start runs.
 */
@ErrorsExpected
public class TestMaildropRoot {

	/** The system properties a test set with setSystem, cleared after it */
	private static final java.util.Set<String> SET_HERE = new java.util.HashSet<>();

	private static void setSystem(java.util.Properties settings) {
		for (String n : settings.stringPropertyNames()) {
			System.setProperty(n, settings.getProperty(n));
			SET_HERE.add(n);
		}
	}

	public void clearSystem() {
		for (String n : SET_HERE) {
			System.clearProperty(n);
		}
		SET_HERE.clear();
	}

	@AfterEach
	public void close() {
		RecordingFileSourceFactory.last = null;
		clearSystem();
	}

	/** A server with these settings, prepared to start (its store claim may fail: only the root matters here) */
	private TestSharedSettings.Plain prepared(String... settings) throws Exception {
		Properties c = new Properties();
		for (int i = 0; i < settings.length; i += 2) {
			c.setProperty(settings[i], settings[i + 1]);
		}
		setSystem(c);
		TestSharedSettings.Plain p = new TestSharedSettings.Plain("parley.mail.a");
		try {
			p.prepareToStart();
		} finally {
			p.stop();
		}
		return p;
	}

	@Test
	public void theRootIsAPathInsideTheDataStore() throws Exception {
		TestSharedSettings.Plain p = prepared(
				"parley.mail.dataStore", "filesource:/?sourcetype=recording&host=db1.example.test",
				AbstractMailServer.MAIL_ROOT_PROP, "/mail");
		FileSource root = p.getMaildropRoot();
		assertEquals(RecordingFileSourceFactory.ID, root.getFileSourceFactory().getTypeId());
		assertEquals("/mail", root.getAbsolutePath());
		assertTrue(RecordingFileSourceFactory.last.url.getQuery().contains("host=db1.example.test"));
	}

	@Test
	public void withNoRootTheDataStoreIsTheRoot() throws Exception {
		TestSharedSettings.Plain p = prepared("parley.mail.dataStore", "filesource:/store?sourcetype=recording");
		assertSame(p.getDataStore(), p.getMaildropRoot());
		assertEquals("/store", p.getMaildropRoot().getAbsolutePath());
	}

	@Test
	public void aFilesourceUrlRootSaysItAll() throws Exception {
		TestSharedSettings.Plain p = prepared(AbstractMailServer.MAIL_ROOT_PROP, "filesource:/mail?sourcetype=recording&host=db2.example.test");
		FileSource root = p.getMaildropRoot();
		assertEquals(RecordingFileSourceFactory.ID, root.getFileSourceFactory().getTypeId());
		assertEquals("/mail", root.getAbsolutePath());
		assertTrue(RecordingFileSourceFactory.last.url.getQuery().contains("host=db2.example.test"));
	}

	@Test
	public void withNoDataStoreTheRootIsOnTheDefaultFileSystem() throws Exception {
		java.io.File dir = java.nio.file.Files.createTempDirectory("maildrop").toFile();
		try {
			TestSharedSettings.Plain p = prepared(AbstractMailServer.MAIL_ROOT_PROP, dir.getPath());
			assertNull(p.getDataStore());
			assertEquals(dir.getCanonicalPath(), p.getMaildropRoot().getCanonicalFile().getAbsolutePath());
		} finally {
			try (java.util.stream.Stream<java.nio.file.Path> all = java.nio.file.Files.list(dir.toPath())) {
				for (java.nio.file.Path leftover : (Iterable<java.nio.file.Path>) all::iterator) {
					java.nio.file.Files.deleteIfExists(leftover);
				}
			}
			java.nio.file.Files.deleteIfExists(dir.toPath());
		}
	}

	@Test
	public void aServersOwnRootWinsOverTheSuites() throws Exception {
		TestSharedSettings.Plain p = prepared(
				"parley.mail.dataStore", "filesource:/?sourcetype=recording",
				AbstractMailServer.MAIL_ROOT_PROP, "/suite",
				"parley.mail.a.root", "/own");
		assertEquals("/own", p.getMaildropRoot().getAbsolutePath());
	}

	@Test
	public void aRootGivenByCodeIsNotReplaced() throws Exception {
		setSystem(propsOf("parley.mail.dataStore", "filesource:/store?sourcetype=recording", AbstractMailServer.MAIL_ROOT_PROP, "/suite"));
		TestSharedSettings.Plain p = new TestSharedSettings.Plain("parley.mail.a");
		FileSource mine = us.bringardner.parley.files.memory.MemoryFileSourceFactory.class.getDeclaredConstructor().newInstance().createFileSource("/mine");
		p.setMaildropRoot(mine);
		try {
			p.prepareToStart();
		} finally {
			p.stop();
		}
		assertSame(mine, p.getMaildropRoot());
	}

	@Test
	public void noRootAndNoDataStoreStopsTheStartSayingSo() throws Exception {
		TestSharedSettings.Plain p = new TestSharedSettings.Plain("parley.mail.a");
		Throwable problem = p.prepareToStart();
		assertNotNull(problem);
		assertTrue(problem.getMessage().contains("The maildrop root is not configured"), problem.getMessage());
		assertTrue(problem.getMessage().contains(AbstractMailServer.MAIL_PREFIX + "." + AbstractMailServer.PROPERTY_DATA_STORE), problem.getMessage());
	}

	@Test
	public void aUrlThatCantBeOpenedIsReportedWithoutItsSettings() throws Exception {
		setSystem(propsOf(AbstractMailServer.MAIL_ROOT_PROP, "filesource:/mail?sourcetype=nosuch&password=hunter2"));
		TestSharedSettings.Plain p = new TestSharedSettings.Plain("parley.mail.a");
		Throwable problem = p.prepareToStart();
		assertNotNull(problem);
		assertTrue(problem.getMessage().startsWith("Can't open the maildrop root filesource:/mail?..."), problem.getMessage());
		assertFalse(problem.getMessage().contains("hunter2"), problem.getMessage());
		java.io.IOException e = org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class, p::getMaildropRoot);
		assertFalse(e.getMessage().contains("hunter2"), e.getMessage());
	}

	private static Properties propsOf(String... settings) {
		Properties c = new Properties();
		for (int i = 0; i < settings.length; i += 2) {
			c.setProperty(settings[i], settings[i + 1]);
		}
		return c;
	}
}

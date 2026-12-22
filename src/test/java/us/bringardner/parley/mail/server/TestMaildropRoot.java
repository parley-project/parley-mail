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
 * How a server finds its mail store, on any file system, the same way for every mail server: the store is the data
 * store ({@code <prefix>.dataStore}, else {@code parley.mail.dataStore}; a path or a filesource: URL), unless the
 * application gave one. A store that can't be opened stops the start, saying why, without the URL's settings. No
 * socket is opened: only the server's preparation to start runs.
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
	public void theStoreIsTheDataStore() throws Exception {
		TestSharedSettings.Plain p = prepared("parley.mail.dataStore", "filesource:/store?sourcetype=recording&host=db1.example.test");
		FileSource root = p.getMaildropRoot();
		assertSame(p.getDataStore(), root);
		assertEquals(RecordingFileSourceFactory.ID, root.getFileSourceFactory().getTypeId());
		assertEquals("/store", root.getAbsolutePath());
		assertTrue(RecordingFileSourceFactory.last.url.getQuery().contains("host=db1.example.test"));
	}

	@Test
	public void aServersOwnStoreWinsOverTheSuites() throws Exception {
		TestSharedSettings.Plain p = prepared(
				"parley.mail.dataStore", "filesource:/suite?sourcetype=recording",
				"parley.mail.a.dataStore", "filesource:/own?sourcetype=recording");
		assertEquals("/own", p.getMaildropRoot().getAbsolutePath());
	}

	@Test
	public void aStoreGivenByCodeIsNotReplaced() throws Exception {
		setSystem(propsOf("parley.mail.dataStore", "filesource:/store?sourcetype=recording"));
		TestSharedSettings.Plain p = new TestSharedSettings.Plain("parley.mail.a");
		FileSource mine = us.bringardner.parley.files.memory.MemoryFileSourceFactory.class.getDeclaredConstructor().newInstance().createFileSource("/mine");
		p.setMaildropRoot(mine);
		try {
			assertNull(p.prepareToStart());
		} finally {
			p.stop();
		}
		assertSame(mine, p.getMaildropRoot());
	}

	@Test
	public void noStoreStopsTheStartSayingSo() throws Exception {
		TestSharedSettings.Plain p = new TestSharedSettings.Plain("parley.mail.a");
		Throwable problem = p.prepareToStart();
		assertNotNull(problem);
		assertTrue(problem.getMessage().contains("The mail store is not configured"), problem.getMessage());
		assertTrue(problem.getMessage().contains("parley.mail.a.dataStore"), problem.getMessage());
	}

	@Test
	public void aUrlThatCantBeOpenedIsReportedWithoutItsSettings() throws Exception {
		setSystem(propsOf("parley.mail.dataStore", "filesource:/mail?sourcetype=nosuch&password=hunter2"));
		TestSharedSettings.Plain p = new TestSharedSettings.Plain("parley.mail.a");
		java.io.IOException e = org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class, p::getMaildropRoot);
		assertFalse(e.getMessage().contains("hunter2"), e.getMessage());
		Throwable problem = p.prepareToStart();
		assertNotNull(problem);
		assertTrue(problem.getMessage().startsWith("Can't open the data store filesource:/mail?..."), problem.getMessage());
		assertFalse(problem.getMessage().contains("hunter2"), problem.getMessage());
	}

	private static Properties propsOf(String... settings) {
		Properties c = new Properties();
		for (int i = 0; i < settings.length; i += 2) {
			c.setProperty(settings[i], settings[i + 1]);
		}
		return c;
	}
}

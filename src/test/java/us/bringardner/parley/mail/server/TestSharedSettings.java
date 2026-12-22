package us.bringardner.parley.mail.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import us.bringardner.parley.files.FileSource;
import us.bringardner.parley.net.lock.Sharing;
import us.bringardner.parley.net.lock.StoreClaimException;
import us.bringardner.parley.iam.UserRegistry;
import us.bringardner.parley.net.server.FileUserRegistry;
import us.bringardner.parley.logging.testing.ErrorsExpected;

/**
 * The settings the mail servers share: each server reads the users file into a registry of its own (an
 * application may give servers one registry instead), a server with its own registry (for its prefix, also
 * after the prefix changes), and the settings that fall back to parley.mail, and what a refused store claim says.
 */
@ErrorsExpected
public class TestSharedSettings {

	/** A mail server that is only made, never started */
	static class Plain extends AbstractMailServer {
		Plain(String prefix) {
			super(0, "Plain", prefix, false);
			// nobody connects: the factory is only there so the server can run (Server.run needs one)
			setProcessorFactory(() -> {
				throw new UnsupportedOperationException("no sessions in this test");
			});
		}

		/** Wait for the server's thread to be accepting, so a test never races it */
		void awaitRunning() throws InterruptedException {
			long end = System.currentTimeMillis() + 10000;
			while( !isRunning() && System.currentTimeMillis() < end ) {
				Thread.sleep(10);
			}
			org.junit.jupiter.api.Assertions.assertTrue(isRunning(), "the server did not start");
		}

		void prefix(String prefix) {
			setPropertyPrefix(prefix);
		}
	}

	@TempDir
	File dir;

	@AfterEach
	public void clear() {
		for (String p : new String[] { UserRegistry.PROPERTY_REGISTRY, FileUserRegistry.PROPERTY_REGISTRY_FILE,
				"parley.mail.own.authenticationProvider", "parley.mail.own.file", "parley.mail.sharedStore",
				"parley.mail.hostname", "parley.mail.a.hostname", "parley.mail.maxIdleTime", "parley.mail.keyStoreName",
				"parley.mail.keyStoreType", "parley.mail.keyStorePassword" }) {
			System.clearProperty(p);
		}
	}

	private File file(String name, String text) throws IOException {
		File f = new File(dir, name);
		Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
		return f;
	}

	@Test
	public void eachServerMakesTheSharedRegistryAndCanBeGivenAList() throws Exception {
		File users = file("users.txt", "tony,secret,READ|WRITE\n");
		System.setProperty(UserRegistry.PROPERTY_REGISTRY, FileUserRegistry.class.getName());
		System.setProperty(FileUserRegistry.PROPERTY_REGISTRY_FILE, users.getPath());
		Plain a = new Plain("parley.mail.a");
		Plain b = new Plain("parley.mail.b");
		UserRegistry acl = a.getUserRegistry();
		assertNotNull(acl);
		assertNotNull(acl.findPrincipal("tony"));
		assertNotSame(acl, b.getUserRegistry(), "a registry of its own");

		// an application running both gives them one registry
		b.setUserRegistry(acl);
		assertSame(acl, b.getUserRegistry());
	}

	/** A registry the application gave is final: the registry the settings name doesn't replace it */
	@Test
	public void aRegistryTheApplicationGaveIsNotReplacedByTheSettings() throws Exception {
		File users = file("users.txt", "tony,secret,READ|WRITE\n");
		FileUserRegistry given = new FileUserRegistry();
		given.initialize(FileSource.of(file("given.txt", "jose,other,READ\n").getCanonicalFile()));
		try {
			Plain a = new Plain("parley.mail.a");
			a.setUserRegistry(given);
			System.setProperty(UserRegistry.PROPERTY_REGISTRY, FileUserRegistry.class.getName());
			System.setProperty(FileUserRegistry.PROPERTY_REGISTRY_FILE, users.getPath());
			a.prefix("parley.mail.b"); // the shared settings are chosen again
			assertSame(given, a.getUserRegistry(), "a new prefix doesn't replace it");
			a.settingsRead(true); // the start has read the settings file
			assertSame(given, a.getUserRegistry(), "the users setting doesn't replace it");
		} finally {
			given.close();
		}
	}

	@Test
	public void aServerWithItsOwnUsersKeepsThemAlsoAfterItsPrefixChanges() throws Exception {
		System.setProperty(UserRegistry.PROPERTY_REGISTRY, FileUserRegistry.class.getName());
		System.setProperty(FileUserRegistry.PROPERTY_REGISTRY_FILE, file("users.txt", "tony,secret,READ\n").getPath());
		System.setProperty("parley.mail.own.authenticationProvider", FileUserRegistry.class.getName());
		System.setProperty("parley.mail.own.file", file("own.txt", "jose,other,READ\n").getPath());
		Plain shared = new Plain("parley.mail.a");
		Plain s = new Plain("parley.mail.a");
		s.prefix("parley.mail.own"); // as a submission server's prefix is set after it's made
		UserRegistry acl = s.getUserRegistry();
		assertNotSame(shared.getUserRegistry(), acl);
		assertNotNull(acl.findPrincipal("jose"));
		assertNull(acl.findPrincipal("tony"));
	}

	@Test
	public void theSharedNamesFallBackToTheMailServers() {
		System.setProperty("parley.mail.hostname", "mx.example.test");
		System.setProperty("parley.mail.maxIdleTime", "1s");
		System.setProperty("parley.mail.keyStoreName", "/keys/mail.p12");
		System.setProperty("parley.mail.keyStorePassword", "secret");
		System.setProperty("parley.mail.keyStoreType", "JKS");
		Plain a = new Plain("parley.mail.a");
		assertEquals("mx.example.test", a.setting("hostname"));
		assertNull(a.setting("maxIdleTime"), "not a shared name");
		assertEquals("/keys/mail.p12", a.getKeyStoreFileName());
		assertEquals("secret", a.getKeyStorePassword());
		assertEquals("JKS", a.getKeyStoreType());
		System.setProperty("parley.mail.a.hostname", "own.example.test");
		assertEquals("own.example.test", a.setting("hostname"), "its own wins");
	}

	@Test
	public void aServerWithoutAMailStoreDoesntStart() {
		Plain p = new Plain("parley.mail.a");
		IOException e = org.junit.jupiter.api.Assertions.assertThrows(IOException.class, () -> p.startAndWait(10000));
		assertTrue(e.getMessage().contains("parley.mail.a.dataStore"), e.getMessage());
	}

	/** A refused start gives back what it took: the store's lock domain and claim. */
	@Test
	public void aRefusedStartLeavesNothingBehind() throws Exception {
		us.bringardner.parley.files.FileSource root = us.bringardner.parley.files.FileSourceFactory.getDefaultFactory()
				.createFileSource(new File(dir, "store").getPath());
		Plain first = new Plain("parley.mail.a");
		first.setMaildropRoot(root);
		first.setStoreSharing(Sharing.OFF); // the application tells it
		Plain second = new Plain("parley.mail.b");
		second.setMaildropRoot(root);
		second.setStoreSharing(Sharing.OFF);
		first.startAndWait(10000);
		try {
			IOException e = org.junit.jupiter.api.Assertions.assertThrows(IOException.class, () -> second.startAndWait(10000),
					"sharing off: one server at a time, in this JVM too");
			assertTrue(e.getMessage().contains("in use by another server"), e.getMessage());
			assertTrue(e.getMessage().contains("sharedStore"), e.getMessage());
		} finally {
			first.stop();
		}
		root.getChild("tony").mkdirs();
		assertNull(us.bringardner.parley.mail.store.MailboxRegistry.get().domainOf(root.getChild("tony")),
				"the refused server let go of the store's lock domain too");
		second.startAndWait(10000); // and the store is free
		second.stop();
	}

	/** A port that can't be opened is found after start() returns: the store is given up then too */
	@Test
	public void aBusyPortGivesTheStoreBack() throws Exception {
		us.bringardner.parley.files.FileSource root = us.bringardner.parley.files.FileSourceFactory.getDefaultFactory()
				.createFileSource(new File(dir, "store").getPath());
		try (java.net.ServerSocket busy = new java.net.ServerSocket(0)) {
			Plain a = new Plain("parley.mail.a");
			a.setPort(busy.getLocalPort());
			a.setMaildropRoot(root);
			a.setStoreSharing(Sharing.OFF);
			org.junit.jupiter.api.Assertions.assertThrows(IOException.class, () -> a.startAndWait(10000));
			a.join(10000);
			assertNull(a.getStoreAdmin());
			Plain b = new Plain("parley.mail.b");
			b.setMaildropRoot(root);
			b.setStoreSharing(Sharing.OFF);
			b.startAndWait(10000); // the store is free
			b.stop();
		}
	}
}

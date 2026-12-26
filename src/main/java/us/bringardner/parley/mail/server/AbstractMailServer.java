package us.bringardner.parley.mail.server;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;

import us.bringardner.parley.core.setting.SettingDescriptor;
import us.bringardner.parley.core.util.Durations;
import us.bringardner.parley.files.FileSource;
import us.bringardner.parley.files.FileSourceFactory;
import us.bringardner.parley.iam.ParleyPrincipal;
import us.bringardner.parley.iam.UserRegistry;
import us.bringardner.parley.iam.UserRegistryUnavailableException;
import us.bringardner.parley.mail.store.MailStoreAdmin;
import us.bringardner.parley.mail.store.MailStoreLocks;
import us.bringardner.parley.mail.store.MailboxRegistry;
import us.bringardner.parley.net.lock.LockDomain;
import us.bringardner.parley.net.lock.Sharing;
import us.bringardner.parley.net.lock.StoreClaim;
import us.bringardner.parley.net.lock.StoreClaimException;
import us.bringardner.parley.net.lock.StoreLocks;
import us.bringardner.parley.net.server.ParleyServer;

/**
 * Base for the mail servers (POP3, SMTP, IMAP): the mail store and its claim, the shared settings and the
 * common start and stop.
 * <p>
 * The mail store is the server's data store ({@value #PROPERTY_DATA_STORE}). The names in
 * {@link #SHARED_SETTINGS} fall back to {@code parley.mail.<name>} when the server's own prefix has none, so one
 * line reaches every mail server; a server's own value wins.
 */
public abstract class AbstractMailServer extends ParleyServer {

	/** The prefix of the settings every mail server shares (a server's own prefix, {@code parley.mail.pop3}, is tried first) */
	public static final String MAIL_PREFIX = "parley.mail";
	/** The settings that fall back to {@value #MAIL_PREFIX} when a server has none of its own */
	public static final Set<String> SHARED_SETTINGS = Set.of(PROPERTY_DATA_STORE, PROPERTY_SHARED_STORE,
			"hostname", PROPERTY_KEY_STORE_NAME, PROPERTY_PASS_PHRASE, PROPERTY_KEY_STORE_TYPE);
	/** The settings file every mail server reads before its own */
	public static final String SHARED_SETTINGS_FILE = "parley-mail.properties";

	/** How long stop() waits for the connections to close before the store is given up */
	private static final long STOP_WAIT_MILLIS = 30_000;

	/** The mail store: the data store, unless the application gave one */
	private volatile FileSource maildropRoot;
	/** True when the application gave the store ({@link #setMaildropRoot}): the settings don't replace it */
	private volatile boolean rootGiven;
	private volatile FileSourceFactory factory = FileSourceFactory.getDefaultFactory();
	/** The data store's location among applied settings: the DataStore itself is only made at the start */
	private volatile String givenDataStore;
	/** This server's lock domain and claim on the mail store, while it runs */
	private LockDomain lockDomain;
	private StoreClaim storeClaim;
	/** True once the store is claimed and {@link #storeClaimed()} ran, until it is given up again */
	private volatile boolean prepared;
	/** The administration of this server's store while it runs ({@link #getStoreAdmin()}), or null */
	private volatile MailStoreAdmin storeAdmin;
	/** True once a key store type was given to this server: it wins over the settings */
	private volatile boolean keyStoreTypeGiven;
	/** The values given to the setting descriptors ({@link #applySettings}): they win over the properties */
	private final Map<String, String> givenSettings = new java.util.concurrent.ConcurrentHashMap<>();

	/**
	 * @param propertyPrefix the prefix of this server's properties, e.g. "parley.mail.pop3"
	 */
	protected AbstractMailServer(int port, String name, String propertyPrefix, boolean secure) {
		super(port, name);
		setPropertyPrefix(propertyPrefix);
		setSecure(secure);
		setDaemon(false);
	}

	// ------------------------------------------------------------------ settings

	/** The suite's shared settings, read before the server's own file */
	@Override
	protected String getSharedSettingsFileName() {
		return SHARED_SETTINGS_FILE;
	}

	/** This server's own setting, else, for the names in {@link #SHARED_SETTINGS}, the mail servers' */
	@Override
	public String getInheritedProperty(String name, String defaultValue) {
		String ret = super.getInheritedProperty(name, null);
		if (ret == null && SHARED_SETTINGS.contains(name)) {
			ret = getProperty(MAIL_PREFIX + "." + name);
		}
		return ret == null ? defaultValue : ret;
	}

	@Override
	public String getKeyStoreFileName() {
		String ret = super.getKeyStoreFileName();
		return ret != null ? ret : getProperty(MAIL_PREFIX + "." + PROPERTY_KEY_STORE_NAME);
	}

	@Override
	public String getKeyStorePassword() {
		String ret = super.getKeyStorePassword();
		return ret != null ? ret : getProperty(MAIL_PREFIX + "." + PROPERTY_PASS_PHRASE);
	}

	@Override
	public synchronized void setKeyStoreType(String keyStoreType) {
		keyStoreTypeGiven = keyStoreType != null;
		super.setKeyStoreType(keyStoreType);
	}

	/** The key store's type has a default, so the shared one is looked for before the default is used */
	@Override
	public String getKeyStoreType() {
		if (!keyStoreTypeGiven && getProperty(propertyName(PROPERTY_KEY_STORE_TYPE)) == null) {
			String shared = getProperty(MAIL_PREFIX + "." + PROPERTY_KEY_STORE_TYPE);
			if (shared != null) {
				return shared;
			}
		}
		return super.getKeyStoreType();
	}

	/** A setting of this server (after its prefix), or null */
	protected String setting(String name) {
		String v = givenSettings.get(name);
		if (v == null) {
			v = getInheritedProperty(name);
		}
		return v == null || v.trim().isEmpty() ? null : v.trim();
	}

	protected boolean setting(String name, boolean defaultValue) {
		String v = setting(name);
		return v == null ? defaultValue : Boolean.parseBoolean(v);
	}

	protected long setting(String name, long defaultValue) {
		String v = setting(name);
		return v == null ? defaultValue : Long.parseLong(v);
	}

	protected int setting(String name, int defaultValue) {
		String v = setting(name);
		return v == null ? defaultValue : Integer.parseInt(v);
	}

	/** A duration setting of this server ({@code 30s}, {@code 5m}; a bare number is ms), in ms */
	protected long durationSetting(String name, long defaultMillis) {
		String v = givenSettings.get(name);
		return v == null ? getDuration(propertyName(name), defaultMillis) : Durations.parse(v);
	}

	/** A value from a setting's descriptor: an empty one takes an earlier one back */
	protected void give(String name, String value) {
		if (value == null || value.isBlank()) {
			givenSettings.remove(name);
		} else {
			givenSettings.put(name, value.trim());
		}
	}

	/**
	 * Read this server's own settings: called when the start has read its file and when values are applied. A
	 * subclass calls it when it is made. The default does nothing.
	 */
	protected void readServerSettings() {
	}

	@Override
	protected void settingsRead(boolean fromFile) throws IOException {
		super.settingsRead(fromFile);
		if (fromFile) {
			readServerSettings(); // the file the start has just read
		}
	}

	@Override
	public synchronized void applySettings(Map<String, String> values) {
		super.applySettings(values);
		String store = values.get(propertyName(PROPERTY_DATA_STORE));
		if (store != null && !store.isBlank()) {
			givenDataStore = store.trim();
			if (!rootGiven && !prepared) {
				maildropRoot = null;
				factory = FileSourceFactory.getDefaultFactory();
			}
		}
		readServerSettings();
		String requireTls = values.get(propertyName(PROPERTY_REQUIRE_TLS));
		if (requireTls != null && !requireTls.isBlank()) {
			setRequireTls(Boolean.parseBoolean(requireTls.trim())); // over a property that says otherwise
		}
	}

	@Override
	public List<SettingDescriptor> getSettingDescriptors() {
		List<SettingDescriptor> ret = super.getSettingDescriptors();
		ret.addAll(storeSharingDescriptors());
		return ret;
	}

	/** A server with implicit TLS needs a key store */
	@Override
	protected void checkSettings(List<String> problems) {
		super.checkSettings(problems);
		if (isSecure()) {
			String keyStore = getKeyStoreFileName();
			if (keyStore == null || keyStore.trim().isEmpty()) {
				problems.add("implicit TLS needs a key store: set " + propertyName(PROPERTY_KEY_STORE_NAME));
			}
		}
	}

	// ------------------------------------------------------------------ users

	/**
	 * Say so when no one can log in: the server has no user registry (neither
	 * {@code <prefix>.authenticationProvider}, {@value UserRegistry#PROPERTY_REGISTRY} nor {@link #setUserRegistry}).
	 * A login then fails with an error naming the setting (parley-net: no registry is a mistake in
	 * the configuration, not a refused login).
	 */
	protected void warnIfNoAccessControl() {
		UserRegistry registry = getUserRegistry();
		if (registry == null) {
			String setting = getPropertyPrefix() == null ? AUTHENTICATION_PROVIDER_PROPERTY : propertyName(AUTHENTICATION_PROVIDER_PROPERTY);
			logInfo("No user registry is configured for " + getName() + " (" + setting + " or " + UserRegistry.PROPERTY_REGISTRY + "); no one can log in");
		}
	}

	/**
	 * The names of a user's groups in the server's user registry ({@link UserRegistry#findGroups},
	 * directly or through other groups), for the {@code $group} entries of a mailbox ACL (RFC 4314;
	 * group names carry their domain, {@code sales@bringardner.us}).
	 *
	 * @param principal the user; null gives no groups
	 * @return the group names, in the registry's order; empty when there is no registry or the user is in no group
	 * @throws UserRegistryUnavailableException when the user registry can't answer now
	 * @since 2.0.0
	 */
	public java.util.Set<String> findGroupNames(ParleyPrincipal principal) throws UserRegistryUnavailableException {
		java.util.Set<String> ret = new java.util.LinkedHashSet<>();
		UserRegistry registry = getUserRegistry();
		if (registry == null || principal == null) {
			return ret;
		}
		for (ParleyPrincipal group : registry.findGroups(principal)) {
			ret.add(group.getName());
		}
		return ret;
	}

	// ------------------------------------------------------------------ the mail store

	/**
	 * The mail store: the root of the mailboxes. It is the server's data store
	 * ({@value #PROPERTY_DATA_STORE}), unless the application gave another.
	 *
	 * @throws IOException if there is none, or it can't be opened
	 */
	public synchronized FileSource getMaildropRoot() throws IOException {
		if (maildropRoot == null) {
			openMaildropRoot();
		}
		if (!maildropRoot.exists()) {
			maildropRoot.mkdirs();
		}
		return maildropRoot;
	}

	/** Give the mail store in code, in place of the data store. */
	public synchronized void setMaildropRoot(FileSource root) throws IOException {
		if (!root.exists()) {
			if (!root.mkdirs()) {
				throw new IOException("Can't create the mail store " + root);
			}
		} else if (!root.isDirectory()) {
			throw new IOException("The mail store is not a directory: " + root);
		}
		this.maildropRoot = root;
		this.rootGiven = true;
		this.factory = root.getFileSourceFactory();
	}

	/** The file system the mail store is on */
	public FileSourceFactory getFileSourceFactory() {
		return factory;
	}

	private void openMaildropRoot() throws IOException {
		FileSource root = getDataStore();
		String text = null;
		if (root == null) {
			text = givenDataStore != null ? givenDataStore : getInheritedProperty(PROPERTY_DATA_STORE);
		}
		if (text != null && !text.trim().isEmpty()) {
			// asked for before the start (the queue, say): the server makes its data store when it starts
			text = text.trim();
			try {
				root = FileSource.of(text);
			} catch (IOException | RuntimeException e) {
				// a file system's message may repeat the URL, and its query holds the connection settings
				String safe = FileSourceFactory.safe(text);
				String why = e.getMessage() == null ? e.toString() : e.getMessage().replace(text, safe);
				throw new IOException("Can't open the mail store " + safe + " (" + propertyName(PROPERTY_DATA_STORE) + "): " + why);
			}
		}
		if (root == null) {
			String why = getDataStoreError();
			throw new IOException(why != null ? why : "The mail store is not configured (set " + propertyName(PROPERTY_DATA_STORE) + ")");
		}
		if (!root.exists()) {
			root.mkdirs();
		}
		if (!root.isDirectory()) {
			throw new IOException("The mail store is not a directory: " + FileSourceFactory.safe(root.getAbsolutePath()));
		}
		maildropRoot = root;
		factory = root.getFileSourceFactory();
	}

	/**
	 * Claim the mail store: with its sharing off, a second server on it is refused (in this JVM or
	 * another); shared, servers that share it are let in.
	 */
	private void claimStore() throws IOException {
		if (storeClaim != null) {
			return;
		}
		Sharing sharing = getStoreSharing();
		try {
			lockDomain = MailStoreLocks.acquire(getMaildropRoot(), sharing);
			String id = getServerId();
			if (getPort() <= 0 && id.equals(StoreLocks.serverIdOf(null, getName(), getPort()))) {
				// a server on a port the system picks (0) has no port yet: its default id is its own
				id = StoreLocks.serverIdOf(null, getName() + "-" + Integer.toHexString(System.identityHashCode(this)), 0);
			}
			storeClaim = lockDomain.claimStore(id);
		} catch (StoreClaimException e) {
			throw new IOException(e.getMessage() + (sharing == Sharing.OFF
					? "; its sharing is off: one server at a time. For servers to share it, set " + propertyName(PROPERTY_SHARED_STORE) + " to host, or cluster for several hosts"
					: e.getMessage() != null && e.getMessage().contains("has the id") ? "; give each server sharing the store its own " + propertyName(PROPERTY_SERVER_ID) : ""), e);
		}
	}

	/** Not told, the mail servers on one machine share the store: {@code host}. */
	@Override
	protected Sharing getDefaultStoreSharing() {
		return Sharing.HOST;
	}

	// ------------------------------------------------------------------ life cycle

	/**
	 * After the settings checks: the store is claimed, then {@link #storeClaimed()} runs, all before the ports
	 * open. A step that fails gives up what was taken, and is the server's startup error.
	 */
	@Override
	protected synchronized Throwable prepareToStart() {
		Throwable ret = super.prepareToStart();
		if (ret != null) {
			return ret;
		}
		warnIfNoAccessControl(); // the registry is made at the start, not when the server is
		try {
			if (!rootGiven) {
				maildropRoot = null; // the data store setting may have changed since the last start
			}
			getMaildropRoot();
			claimStore();
			storeClaimed();
			prepared = true;
			makeStoreAdmin();
		} catch (IOException | RuntimeException e) {
			releaseStore();
			logError("Can't start " + getName() + ": " + e.getMessage(), e);
			return e;
		}
		return null;
	}

	/** The store is given up when the server has stopped, and when a port can't be opened. */
	@Override
	public void run() {
		try {
			super.run();
		} finally {
			releaseStore();
		}
	}

	/** Stop: the ports and connections close, then {@link #releasingStore()}, then the store claim is given up. */
	@Override
	public void stop() {
		storeAdmin = null;
		super.stop();
		try {
			join(STOP_WAIT_MILLIS);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		releaseStore();
	}

	private synchronized void releaseStore() {
		storeAdmin = null;
		if (prepared) {
			prepared = false;
			releasingStore();
		}
		if (storeClaim != null) {
			storeClaim.close();
			storeClaim = null;
		}
		if (lockDomain != null) {
			MailStoreLocks.release(lockDomain);
			lockDomain = null;
		}
	}

	/**
	 * Called once the store is claimed and before connections are accepted: work on the store (the SMTP queue,
	 * say) starts here, so it never runs on a store this server hasn't claimed. A failure stops the start. The
	 * default does nothing.
	 *
	 * @throws IOException if the work can't start
	 */
	protected void storeClaimed() throws IOException {
	}

	/**
	 * Called after connections stopped and before the store claim is given up, when {@link #storeClaimed()} had
	 * run. The default does nothing.
	 */
	protected void releasingStore() {
	}

	/**
	 * The administration of this server's store, the mailbox ACLs (RFC 4314) through this server's
	 * locks, while it runs: whoever runs the server registers it as a management bean if it wants
	 * ({@link us.bringardner.parley.mail.store.MailStoreAdminMXBean}; see
	 * {@link MailServerMain#service(AbstractMailServer, String, String)}).
	 *
	 * @return the administration, or null when the server isn't running
	 * @since 2.0.0
	 */
	public MailStoreAdmin getStoreAdmin() {
		return storeAdmin;
	}

	private synchronized void makeStoreAdmin() {
		if (storeAdmin == null && maildropRoot != null) {
			String where = FileSourceFactory.safe(maildropRoot.getAbsolutePath());
			if (factory != FileSourceFactory.getDefaultFactory()) {
				where = where + " on " + factory.getTypeId();
			}
			storeAdmin = new MailStoreAdmin(maildropRoot, where, MailboxRegistry.get());
		}
	}
}

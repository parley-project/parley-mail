# Changelog

## parley-mail 2.0.0 (unreleased)

### Changed (2026-12-26: the user registry is made when the server starts)

- Making a mail server no longer makes its user registry, so a program that only asks a server for its settings
  doesn't open the registry. A registry that can't be made is now the server's startup error.

### Added (2026-12-22: Require TLS per port)

- **A login needs TLS when the port the client came in on requires it** (`isLoginBlockedUntilTls` asks the session, not the server). Needs the parley-net that has `IProcessor.isRequireTls()`.

### Changed (2026-12-22: the mail servers run on ParleyServer)

- **`AbstractMailServer` extends `ParleyServer`** (parley-net, one hub) instead of `BlockingServer`, and now holds what every mail server shares: the shared settings, the setting descriptors for store sharing, the store claim and the start and stop. `start()` no longer throws: use `startAndWait()` or `getStartupError()`.
- **The mail store is the data store.** `root`, `parley.mail.root`, `PROPERTY_ROOT`, `MAIL_ROOT_PROP` and `getRootProperty()` are removed: set `parley.mail.dataStore` (or `<prefix>.dataStore`) to the folder that holds the mailboxes. A configuration that had both joins them into the data store.
- **The shared settings** are `dataStore`, `sharedStore`, `hostname`, `keyStoreName`, `keyStorePassword` and `keyStoreType`, each `<prefix>.<name>`, else `parley.mail.<name>`. No other setting falls back. `parley.mail.tls.*` is no longer read, with `MAIL_TLS_KEY_STORE*_PROP`.
- `FtpArea` reads the store from `parley.mail.dataStore` only; `FtpArea.ROOT` is removed.
- New `MailStoreLocks`: the lock domains of the stores the servers use.

### Fixed (2026-12-12: the settings list names the FTP area's settings)

- `META-INF/parley/settings.list` now lists `parley.mail.ftp.primaryRoot`, `parley.mail.ftp.domainRoot` and `parley.mail.ftp.loginPermission`, the names `FtpArea` reads. `TestKnownSettings.everyConstantIsListed` failed without them.

### Changed (2026-12-10: the users come from parley.iam.registry)

- **`parley.mail.users` is removed**, with `AbstractMailServer.MAIL_USERS_PROP` and `getUsersFile()`: a mail server makes its user registry the way every parley-net server does, from `<prefix>.authenticationProvider`, else `parley.iam.registry` (a class with a no-argument constructor, initialized with the server's prefix). For a user file set `parley.iam.registry=us.bringardner.parley.net.server.FileUserRegistry` and `parley.iam.registry.file=<the file that was parley.mail.users>` (or `<prefix>.file` for one server). The TLS key store is still shared.

### Changed (2026-12-02: the DataStore is the mail suite's file system)

- **The application tells the mail servers how the store is shared** (`setStoreSharing()` or `parley.mail.sharedStore`, with `serverId`; per server or suite-wide); not told, the sharing is `host`. The store's `.parley-store.properties` no longer gives the sharing: `MailLocks.acquire(root, sharing)` takes it from the server, and the file's other settings (`lockDomain`, `lockProvider`, `allowUnsafe`) are read only if it is there. `MailLocks.acquire(root)`, `sharing(root)` and `writeStoreSettings()` stay for the admin, which keeps its own use of the file to tell the servers.
- **The maildrop root is a path inside the DataStore** (`parley.mail.dataStore`, a path or a `filesource:` URL; or `parley.mail.<server>.dataStore`). `parley.mail.root` is a path inside it, or a `filesource:` URL; with no root the DataStore itself is the root. The root is opened when the server starts (or on first use), not in the constructor, and a root that can't be opened stops the start.
- **`parley.mail.fileSource` and its `.url`, `.user` and `.password` settings are removed**, with `AbstractMailServer.initMaildropRoot()` and `MAIL_FILE_SOURCE_PROP`: put the connection in one `filesource:` URL as the DataStore. `setMaildropRoot()` still wins over every setting.

### Changed (2026-12-02: the idle time is parley-net's maxIdleTime)

- **`AbstractMailServer.initAutologout`, `getAutologout`, `setAutologout` and `onAutologoutChanged` are removed, and the `autologout` setting
  with them**: `maxIdleTime` (parley-net, described for every server) is the one idle time, and each protocol gives its own default
  (`getDefaultMaxIdleTime()`). Before, a server's `autologout` default replaced a `maxIdleTime` that was set.

### Changed (2026-11-10: logging through System.Logger, To-Do 19.5)

- **Logging through `System.Logger`** (parley-core): levels are set per object with `setLogLevel`.
  `AbstractMailServer.finishInit()`, which set INFO on the server, is removed: the mail servers follow
  `parley.log.level` or the installed `System.Logger` (java.util.logging shows INFO and up by default).

### Changed (2026-11-08: logging through ILogger, To-Do 19.1 and 19.2)

- **Logging goes through parley-core's ILogger**: `MailStore` is a `BaseObject` now and no longer logs
  through System.Logger.

### Changed (2026-11-06: users and logins come from parley-iam)

- **parley-mail uses parley-iam and the new parley-net**: the mail servers' user registry (a parley-iam
  `UserRegistry`) checks logins. `parley.mail.users` is read into a parley-net `FileUserRegistry` (same file format)
  set with `setUserRegistry`; an application running several servers on one file gives them one registry with
  `setUserRegistry` (it was `setAccessControl`). `warnIfNoAccessControl()` keeps its name and warns when there is
  no user registry.
- **`AbstractMailProcessor` logs in through the session's `authenticate(Credential)`** and every login helper
  returns an `AuthenticationResult` (AUTHENTICATED, REFUSED, UNAVAILABLE), so a protocol can tell a wrong password
  from a registry that can't answer:
  - `IPrincipal authenticate(String, String)` and `IPrincipal checkLogin(String, String) throws
    AccessControlUnavailableException` are now one method, `AuthenticationResult authenticate(String user, String
    password)` (SASLprep'd; the session is logged in when it is AUTHENTICATED).
  - `IPrincipal verifiedPrincipal(String)` and `ScramCredentials getScramCredentials(String, String)` are replaced
    by `MailSaslAuthenticator newSaslAuthenticator()`: parley-net's `ServerSaslAuthenticator(server, session)`
    with SASLprep'd names; after SCRAM succeeds its `verified(user)` logs the session in, and
    `exchangeFailed(reason)` counts a failed exchange no login check saw (a wrong SCRAM proof).
  - `supportsScram(String hash)` asks the registry (`supports(ProofCredential.class, <SCRAM type>)`).
  - Added `AuthenticationResult refuse(String reason)`: a login refused before it reached the registry, counted
    like any other.
- **Failed logins are counted by parley-net** (`LoginFailures`: the delay before the reply, the close after
  `maxLoginAttempts`). Removed: `AbstractMailProcessor.tooManyLoginFailures()` (use the framework's
  `isTooManyLoginFailures()` and override `replyTooManyLoginFailures()` for a goodbye).
- **Tests**: `MailTestSupport.scramAcl()` and `downAcl()` keep their names and return a `UserRegistry` (for
  `setUserRegistry`).
- **Added `AbstractMailServer.findGroupNames(ParleyPrincipal)`**: the names of a user's groups, for `$group`
  entries in mailbox ACLs (IMAP, POP3's INBOX), from the user registry's `findGroups` (parley-iam's `UserRegistry`,
  directly or through other groups); no registry gives no groups. A registry that can't answer throws
  `UserRegistryUnavailableException`. `MailTestSupport.downAcl()` throws it from `findGroups` and `findMembers` too.


### Changed (2026-11-03: what's left of deployment leaves the framework, To-Do 15.1-15.3)

- **`StoreSetup` moved to parley-mail-admin** (`us.bringardner.parley.mail.admin.server.StoreSetup`): making a
  store's settings at install time is the application's. `settings.list` no longer lists `parley.mail.admin.**`.
- **A mail server shares nothing by itself**: `AbstractMailServer.makeIn`, `sharedUsers`, `SHARED_USERS_KEY` and
  `getServerContext` are gone, with parley-net's `ServerContext`. Each server reads `parley.mail.users` into a list
  of its own; `getUsersFile()` says which file, so an application running several servers can give them one list
  with `setAccessControl` before they start. Make a server from its configuration with parley-core's
  `BaseObject.makeWith`.
- **The store bean is registered by whoever runs the server**: `getStoreAdmin()` is the store's administration
  while the server runs (the server no longer registers it). `MailServerMain.service(server, name, beanName)` runs
  a server for a `main` with it as `us.bringardner.parley:type=MailStore,name=<beanName>` on the platform MBean
  server, so a server on its own can have its mailbox ACLs managed too.

### Changed (2026-11-03: the suite's deployment pieces moved to parley-mail-admin)

- **`MailServerProvider` and the suite's FTP servers (`us.bringardner.parley.mail.ftp`: `FtpProviders`, `FtpAcl`,
  `SuiteAcl`, `StoreDomains`) moved to parley-mail-admin** (`us.bringardner.parley.mail.admin.server`), with the
  launcher, so parley-mail is framework only: messages, the mailbox store and the mail servers' base classes.
  parley-mail no longer depends on parley-ftp and registers no server providers. The FTP settings
  (`parley.mail.ftp.*`, `parley.mail.ftps.*`) are listed by parley-mail-admin now.

### Added (2026-11-03: FtpAcl, who logs in to the suite's FTP and where their root is)

- **`FtpAcl`** (the suite's FTP servers' access control, over `SuiteAcl`), set with each server's settings:
  `loginPermission` (only users with this permission log in, ADMIN say), `primaryRoot` (the root of the primary
  domain's users, `parley.mail.admin.primaryDomain`) and `domainRoot` (the other domains' users' root, with
  `{domain}` and `{name}`), both folders on the server's own disk, made at a user's first login. Without them every
  user of a local domain logs in to their folder in the store, as before; one root without the other doesn't start.
- With `primaryRoot` and `domainRoot`, the FTP server's own root is the deepest folder they share (`/data/home` for
  `/data/home` and `/data/home/{domain}`), where it keeps its lock folder; it was `/`, which a server running as a
  service account can't write, so it didn't start.

### Added (2026-11-03: the suite's FTP servers, moved from parley-ftp)

- **`us.bringardner.parley.mail.ftp`**: the launcher's `ftp` and `ftps` servers (`FtpProviders`), their access
  control list over the suite's users and local domains (`SuiteAcl`, `StoreDomains`), moved here from parley-ftp so
  the FTP framework knows nothing of the mail suite. Same provider ids, settings (`parley.mail.ftp.*`,
  `parley.mail.ftps.*`, `parley-mail-ftp.properties`, now in this module's settings list) and behavior.
- parley-ftp is an **optional** dependency: the providers are always found, but only `SuiteFtp`, which makes a server,
  uses parley-ftp, so a JVM that doesn't run `ftp` or `ftps` (and parley-smtp, -imap and -pop3, which don't inherit the
  dependency) needs no parley-ftp. Running one without it gives a clear error.

### Changed (2026-11-02: To-Do 3.6)

- **`Mailbox.copyTo(target, list, keepFlag)` and `moveTo(target, list, source, keepFlag)`**: the copies are made with
  only the flags the filter allows (IMAP's COPY and MOVE, by the rights on the target).
- **The mail store's management bean is named by the server's id in the launcher**
  (`us.bringardner.parley:type=MailStore,name=imaps`, as its `Server` bean), from parley-net's
  `ServerContext.getServerIdBeingMade()`; by the server's name when it was made without a launcher. It was named by the
  server's class (`name=ImapServer`, `instance=2` for imaps).

### Added (2026-11-02: mailbox ACLs, To-Do 3.4)

- **Per-mailbox access control lists (RFC 4314)** in a `.imap-acl` file in each mailbox's folder: `MailboxAcl` (the
  file format, rights and their calculation) and `MailStore.getAcl`, `getEffectiveAcl`, `setRights`, `deleteRights`,
  `rightsOf`. `new MailStore(inbox, registry, owner)` names the owner, whose mailboxes without a file give the owner
  every right. `MailStore.create(name, specialUse, creator)` copies the parent's ACL and gives the creator every right;
  RENAME moves an ACL with its mailbox (renaming INBOX copies INBOX's), DELETE removes it.
- **`MailStoreAdminMXBean`** (`MailStoreAdmin`): a mail store's ACLs for an administrator (parley-mail-admin):
  a user's mailboxes, their ACLs, SETACL and DELETEACL, and `forgetUser` for a deleted user. Every mail server
  made in a launcher registers one as `us.bringardner.parley:type=MailStore,name=<server>` while it runs, so
  changes take that server's locks on the store. `MailStore.removeIdentifier` and `ShareIndex.remove` behind it.
- **`ShareIndex`**: the maildrop root's `.imap-shares` (owner TAB identifier), which owners have shared mailboxes with
  which users, groups or anyone, kept up to date by `MailStore` (`setShareIndex`) for IMAP's Other Users namespace.

### Changed (2026-11-02: parley-net's IPrincipal split, To-Do 3.2)

- **`SaslPrep` moved to parley-net** (`us.bringardner.parley.net.sasl.SaslPrep`).

### Changed (2026-11-02: durations, To-Do 2.19)

- **`<prefix>.autologout` is a duration** (`10m`, `30m`, `90s`; a bare number is still milliseconds), read with
  parley-core's `getDuration`. A value of 0 or less gives the server's default.
- The shared user list's reload setting is parley-net's `parley.net.acl.reloadInterval` (a duration; was
  `reloadSeconds`), so servers whose reload interval differs get lists of their own, as before.

### Changed (2026-11-01: parley.servers says which servers run, To-Do 2.12)

- **A port is only a port**: `MailServerProvider` (new constructor with the server's prefix, standard port and whether
  it has implicit TLS) gives every server its standard port when `<prefix>.port` isn't set, so `submissions`, `imaps`,
  `pop3s` and parley-ftp's `ftps` are on 465, 993, 995 and 990 (they were off, port 0, unless set). Which servers run is
  what `parley.servers` lists. Port 0 no longer turns a server off: it is skipped with a warning to leave it out of
  `parley.servers`.
- **A server with implicit TLS and no key store is skipped with a warning** (`unavailable`: neither
  `parley.mail.tls.keyStore` nor `<prefix>.keyStoreName`), so the packaged list can name the TLS servers before a key
  store is set. `MailServerProvider.hasKeyStore`, `obsoleteSettings()` (warnings for settings 2.0.0 doesn't read).

### Changed (2026-10-26: each server alone, shared assets carry their own settings)

- **Each mail server reads only its own configuration** (`AbstractMailServer.makeIn(context, configuration, make)`),
  never the system properties when it has one, and nothing changes when servers share a process.
- **The store carries its own settings**: `.parley-store.properties` in the maildrop root (`sharing`: off, host or
  cluster; `lockDomain`), read by every server that uses it. It replaces the settings `parley.mail.sharedStore`
  and `parley.mail.lockDomain`, which are no longer read. A store without it isn't used (`MailLocks.writeStoreSettings`).
  Servers in one process count as several servers: the mail suite's servers on one root need `sharing=host`.
- **`parley.mail.root` is required**: the default `/pop3` (`C:/pop3`) is gone, and a server without one doesn't start.
- **A server's store id** is its own `<prefix>.serverId` (was the JVM-wide `parley.mail.serverId`).

### Added

- **The settings this module reads are listed** in `META-INF/parley/settings.list`, so a Parley server's
  start-up check (parley-net's `KnownSettings`, To-Do 2.16) knows them and warns only about a setting
  nothing reads (and parley-mail-admin's `parley.mail.admin.*`, which share `parley-mail.properties`). A test
  checks the list has every name the code here reads.
- **Settings the suite shares**, used by every mail server that has none of its own: `parley.mail.users`
  (the user file, read again when it changes; one `FileBasedAcl` per file for the servers of one launcher,
  in its `ServerContext`, made through `AbstractMailServer.makeIn` and found with
  `AbstractMailServer.sharedUsers(ServerContext, File)`) and `parley.mail.tls.keyStore`, `.keyStorePassword`, `.keyStoreType`.
- `MailServerProvider`: the base of the mail servers' parley-net `ServerProvider`s; they read
  `parley-mail.properties` before their own settings file, and are off when their port is 0.
- A server refused the store because another server has it (`parley.mail.sharedStore=off`) says to set
  `parley.mail.sharedStore=host` for servers in separate processes on one host.
  With sharing on here, a refusal says the server that has the store must share it too.

### Changed (needs a configuration change)

- **The maildrop root every mail server shares** is `parley.mail.root` (with `parley.mail.fileSource`):
  `AbstractMailServer.MAIL_ROOT_PROP` and `MAIL_FILE_SOURCE_PROP`. It replaces `JPop3.root`, `JImap.root` and
  `JSmtp.root` (Parley 2.0.0; the old names are no longer read).

## parley-mail 1.1.0 (unreleased)

### Added

- `MailStore.deliver(content, junk)`: the one way new mail gets into a store (SMTP's local delivery, or code putting
  mail into a user's mailbox): to INBOX or the Junk mailbox through `Mailbox.append`, with CRLF line ends and an
  index entry. `MailStore.junkMailbox()` (was in parley-smtp's LocalDelivery).
- **Several servers on one store** (`parley.mail.sharedStore` = `off`, `host` or `cluster`; default `off`), on
  parley-net 1.1.0's locks: the servers of a JVM share one lock domain per maildrop root (`MailLocks`); a server
  claims the store when it starts (`AbstractMailServer.start()`), alone or shared, and is refused if another's
  claim doesn't allow it. Mailbox changes, MOVE, CREATE/DELETE/RENAME and subscriptions run under locks that reach
  the other servers; a mailbox catches up with the index another server saved before it changes it.
- `AbstractMailServer.storeClaimed()` and `releasingStore()`: hooks for work on the store (the SMTP queue, say)
  that must start after the claim and stop before it is given up.
- `Mailbox.expunge(uids, view, uidValidity)`: removes nothing if the mailbox was recreated since the UIDs were read
  (the two-argument form uses the UIDVALIDITY when called).
- `MailboxView.Updates.uidValidityChanged`: another server deleted and made the mailbox again; the session must
  close it.

- SCRAM logins for the mail servers: `AbstractMailProcessor.supportsScram(hash)`, `getScramCredentials(user, hash)`
  and `verifiedPrincipal(user)`, on parley-net 1.1.0's access control list (user names prepared with SASLprep).
- A tests jar (`parley-mail-<version>-tests.jar`) with what the mail protocols' tests share, so they never copy it
  or depend on each other: `MailTestSupport` (the test user file `MailTestAcl.txt`, access control lists for
  SCRAM and for a store that is down, `deleteAll`, `scratchFile`).
- `AbstractMailProcessor.checkLogin(user, password)`: like `authenticate`, but throws
  `AccessControlUnavailableException` when the access control list can't answer (its database is down), so a
  server can say "try again later" instead of "wrong password".

### Changed (no code change needed)

- A MOVE that can't rename a file into the target writes the copy as `append` does (one place writes every new
  message file); the whole move is still saved, or undone, at once.
- The index has a `VERSION` line (a save count and a random save id). Earlier versions ignore it.
- UIDNEXT never goes down, so a UID is never given twice, even after a save that failed.
- A new UIDVALIDITY is always above the last one given in the store (kept in `.mail-uidvalidity`), so a mailbox
  deleted and made again by another server in the same second is still seen as new.
- An APPEND whose index save fails takes its message back out (a retry used to get it twice).
- Temporary files (index, CRLF rewrites, surrogates, subscriptions) have names of their own, so two writers
  never write into one; the index and other files are replaced in one step where the store can.

## parley-mail 1.0.0 (2026-10-16)

The message model and mailbox store of BjlEmail (`us.bringardner:bjl_email` 1.0.0-SNAPSHOT, never
released) are now **parley-mail**, part of the Parley library family. The SMTP, IMAP and POP3
code moves to `parley-smtp`, `parley-imap` and `parley-pop3`, which build on this module.

### Changed (needs a code change)

- Packages: `us.bringardner.net.email` is now `us.bringardner.parley.mail`, and
  `us.bringardner.net.imap.server.store` is now `us.bringardner.parley.mail.store`.
- The store's constants moved from `us.bringardner.net.imap.IMAP` to
  `us.bringardner.parley.mail.store.MailboxConstants` (`DELIMITER`, `INBOX`, `SENT`, `DRAFTS`,
  `TRASH`, `JUNK`, `ARCHIVE` and the `CODE_*` response codes), with the same values, so the store
  no longer depends on IMAP.
- Module name (`Automatic-Module-Name`): `us.bringardner.parley.mail`.
- Dependencies: only `parley-files` (and through it `parley-core` and `parley-io`); no DNS or
  network framework.

### Unchanged

- Mailboxes on disk: same directory layout, name encoding and `.imap-index` format
  (header `BJLIMAP 1`), so existing mail stores keep working.

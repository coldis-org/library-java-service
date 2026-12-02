# Data installer: lock, versions and installation events

## Lock

Instances of a service starting together would install the same data sets at the same time. With
the persistence library and its lock service (`LockServiceComponent`) available, each data set is
installed holding database advisory locks (namespace `org.coldis.library.service.installer`, keys
made of the application name (`spring.application.name`), the data set file name and, for the
default behaviour, the hash of its resolved content).

| `lockBehavior` | What an instance does when another one holds the lock |
|---|---|
| `SKIP_SAME_CONTENT` (default) | Skips when the other is installing the **same content** of the data set (installing it again changes nothing); **waits** when it is installing **different content**, then installs it. A new release's data set is not dropped while an old release installs its own (rolling deploys). |
| `SKIP` | Skips, whatever content the other is installing. |
| `WAIT` | Waits for the lock, then installs the data set. |
| `NONE` | No lock: installs it anyway (the behaviour before the lock existed). |

- Default for every data set: `org.coldis.configuration.data-installer-lock` (`SKIP_SAME_CONTENT`).
- Per data set: `"lockBehavior": "WAIT"` (or another value) in its metadata.
- Without the persistence lock service, data sets are installed without a lock, as before.
- The lock only keeps installations from overlapping. An instance that starts after another one
  finished installs the data set again.
- **Nothing waits on the startup thread or a request.** Startup installation (synchronous data
  sets) and the installation endpoints only try the locks: the same content being installed
  elsewhere is skipped, and a data set busy with other content is handed to the installer's pool
  (`org.coldis.library.spring.data-installer.thread.pool.*`), which waits for it and publishes its
  event later. Uncontended synchronous data sets are installed before startup ends, as before.
  Asynchronous data sets already run on that pool, and wait there. So, with the lock on, a
  synchronous data set is no longer guaranteed to be installed before the instance is ready (`WAIT`
  also waits in the background): a data set whose content the code needs before serving its first
  request should use `"lockBehavior": "NONE"`.
- **Trade-off of skipping the same content:** an instance that skipped does not retry if the other
  one fails some objects (a downstream service not ready yet, for example); the data set stays as
  that instance left it until the next installation. For data sets whose content customers depend
  on, consider `WAIT`, and watch `SKIPPED_LOCKED` against `FAILED` events of the same content hash.

**Cost.** The locks are held by a transaction of its own for the whole installation of the data
set, including the REST calls it makes, so each data set being installed holds one database
connection, and so does each installation waiting for a lock (on the installer's pool, so at most
its size). Size the connection pool for the data sets installed at the same time (the installer
pool plus the startup thread). Skip locks are advisory locks keyed by a 32-bit hash: two keys
colliding while both are held would skip a data set (a risk accepted for its tiny probability).

**Timeout.** The lock transaction has its own timeout,
`org.coldis.configuration.data-installer-lock-timeout` (seconds, one hour by default), instead of
the default transaction timeout (5 seconds): the REST calls made while it is open stop at its
deadline, so it must cover the whole data set. The wait for a lock itself is not bounded by it
(the lock is taken by a plain statement); it only happens on the installer's pool.

If committing the lock transaction fails after the data set was installed, the event keeps the
objects' outcomes and says the lock could not be released.

## Versions

`"versionProperty": "<property>"` in a data set's metadata names the property holding each
object's version (a decimal number, or a string holding one). Every object of the data set must
have a valid version, or it fails (`FAILED`) before anything is done with it. An existing object is
then:

| Data set version vs existing | Outcome |
|---|---|
| newer, or the existing object has no version | `UPDATED` (the object is updated) |
| equal | `UNCHANGED` (kept) |
| older | `OUTDATED` (kept, reported) |

Versions are compared as decimal numbers (`10` is newer than `9`), not as dotted versions: `1.10` equals `1.1` and is older than `1.9`. Use whole numbers (a revision counter) unless decimals are meant. A create-only data set keeps existing
objects (`UNCHANGED`) without comparing versions. The service the data is installed through should
enforce the same rule: the installer's check saves the update call, but does not make a stale update
impossible.

## Installation events

After each data set, the installer publishes a `DataSetInstallationEvent` (Spring application
event) with:

- `status`: `INSTALLED`, `SKIPPED_LOCKED` (another instance held the lock) or `FAILED` (the data set
  as a whole: its content, placeholders, includes, metadata, search operation or lock could not be
  resolved, so nothing was installed; the other data sets are still installed);
- `contentHash`: the SHA-256 of the data set's resolved content (`null` when it could not be read);
- `objectResults`: for an installed data set, each object's outcome (`CREATED`, `UPDATED`,
  `UNCHANGED`, `OUTDATED`, `FAILED`), the object, the object that existed before and a message when
  it failed or was kept.

The objects have only credential-like properties masked (`password`, `secret`, `token`, ...).
Personal and business data is not masked: report chosen properties (identifiers, names, versions)
instead of forwarding objects as they are to chat, e-mail or external logs.

Listeners run in the installing thread (for asynchronous data sets, the installer's thread pool). A
listener that throws is logged and does not affect the installation.

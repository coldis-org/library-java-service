# Data installer: lock, versions and installation events

## Lock

Instances of a service starting together would install the same data sets at the same time. With
the persistence library and its lock service available, each data set is installed holding a
database advisory lock (namespace `org.coldis.library.service.installer`, key: the data set file
name), in a transaction of its own that lasts the whole installation of the data set (one
connection per data set being installed).

| Behaviour | What an instance does when another holds the lock |
|---|---|
| `SKIP` (default) | Skips the data set: the other instance is installing it. |
| `WAIT` | Waits for the lock, then installs the data set. |
| `NONE` | No lock: installs it anyway (the behaviour before the lock existed). |

- Default for every data set: `org.coldis.configuration.data-installer-lock` (`SKIP`).
- Per data set: `"lock": "WAIT"` (or `SKIP`, `NONE`) in its metadata.
- Without the persistence lock service (no persistence dependency, or no `LockServiceComponent`
  bean), data sets are installed without a lock, as before.
- The lock transaction has its own timeout, `org.coldis.configuration.data-installer-lock-timeout`
  (seconds, one hour by default), instead of the default transaction timeout (5 seconds): the REST
  calls made while it is open stop at its deadline, so it must cover the whole data set.
- The lock only keeps installations from overlapping. An instance that starts after another one
  finished installs the data set again.

## Versions

`"versionProperty": "<property>"` in a data set's metadata names the property holding each
object's version (a number, or a string holding one). An existing object is then:

| Data set version vs existing | Outcome |
|---|---|
| newer, or the existing object has no version | `UPDATED` (the object is updated) |
| equal | `UNCHANGED` (kept) |
| older | `OUTDATED` (kept, reported) |

An object of the data set without a version fails (`FAILED`), whether it exists or not. Without a
version property, existing objects are updated as before (unless the data set is `createOnly`,
which keeps them: `UNCHANGED`).

The service the data is installed through should enforce the same rule: the installer's check
saves the update call, but does not make a stale update impossible.

## Installation events

After each data set, the installer publishes a `DataSetInstallationEvent` (Spring application
event) with:

- `status`: `INSTALLED`, `SKIPPED_LOCKED` (another instance held the lock) or `FAILED` (the data set
  as a whole: content, includes or search operation could not be resolved, so nothing was
  installed);
- `objectResults`: for an installed data set, each object's outcome (`CREATED`, `UPDATED`,
  `UNCHANGED`, `OUTDATED`, `FAILED`), the object, the object that existed before (both with
  credentials masked) and a message when it failed or was kept.

Listeners run in the installing thread (for asynchronous data sets, the installer's thread
pool). A listener that throws is logged and does not affect the installation. Typical use:
notify which objects were created or updated, and summarize the rest.

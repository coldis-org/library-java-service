# CPU source

The CPU count that limits expressed per CPU (threads or permits per CPU) multiply. It is
`org.coldis.library.thread.CpuLimits` in the core library (plain Java); this library only pins it from
its configuration.

## CPU count

First match:

1. `org.coldis.library.service.cpus` (a decimal): pins the count. Pinned once at startup by
   `CpuEnvironmentPostProcessor`, before any bean exists, so set it in Spring Boot config data
   (`application.properties`, profiles) or an environment variable, not in a `@PropertySource` file;
2. the cgroup v2 quota (`/sys/fs/cgroup/cpu.max`: quota / period);
3. the cgroup v1 quota (`cpu.cfs_quota_us / cpu.cfs_period_us`);
4. `Runtime.availableProcessors()`.

A quota is capped at `availableProcessors()`. The JVM rounds a fractional quota up (a quota of 2.08
CPUs reports 3 processors), which is why the quota itself is read. The count is read once and logged.

## Limits

`CpuLimits.getDefault().resolve(multiplier)` gives CPUs × multiplier, rounded up, at least 1.
`resolve(absolute, ratio, defaultRatio)` resolves, first match: the explicit absolute value, the
explicit ratio, the default ratio; a ratio of 0 means no limit.

Used by: the [listener bulkhead](jms-listener-bulkhead.md) (`max-in-flight-cpu-multiplier` and the
dynamic limit's `dynamic.*-in-flight-cpu-multiplier`) and the
Artemis remoting threads ([JMS threads](jms-threads.md)). Follow-up: the bounded listener pool, the
Artemis global executors (`DynamicThreadPoolFactory` multipliers) and the HTTP threads could use it;
they still multiply `availableProcessors()`.

## Throttling

`CpuThrottlingReader` (`service/cpu`) reads the cgroup's cumulative CPU quota counters (Linux CFS bandwidth control) (`nr_periods`,
`nr_throttled` from `cpu.stat`: v2 at the root, else v1 under `cpu` or `cpu,cpuacct`); the share of
throttled periods of a window is the ratio of their increases. Used by the listener bulkhead's
[dynamic limit](jms-listener-bulkhead.md#dynamic-limit). Without a quota the counters do not grow and
there is no signal.

Follow-up: the reader repeats `CpuLimits`' cgroup layout (root, then `cpu`, then `cpu,cpuacct`). Move it
to core beside `CpuLimits`, sharing one list of cgroup directories, on the next core release, so the
quota and the throttling are always read from the same cgroup.

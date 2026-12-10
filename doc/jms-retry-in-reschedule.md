# JMS retry in reschedule

A JMS handler that fails with a retry in (`RetriableIn.getRetryIn()`, e.g. a `BusinessException`
built from a downstream 429 with `Retry-After`) used to be rolled back to the broker redelivery.
The broker redelivery is short: with the shared `broker.xml` (`redelivery-delay` 3 s,
`redelivery-delay-multiplier` 5, `max-redelivery-delay` 30 min, `max-delivery-attempts` 13) a
message is dead-lettered about 4.1 hours after its first attempt (3 s + 15 s + 75 s + 375 s +
8 × 30 min). A retry in of hours (a provider quota answered with `Retry-After` ≈ 23 h) therefore
ended in the dead letter queue after spending all its attempts against a throttled provider.

The listener adapter (`ExtendedMessagingMessageListenerAdapter`) now reschedules such messages
instead. Nothing waits for the retry in: no thread sleeps, and the bulkhead permit is released when
the handler throws, as for any failure.

## How it works

When the handler fails with a retriable exception whose retry in is **above** `threshold`:

1. A copy of the message (body, properties, correlation id, reply-to, type, delivery mode,
   priority and expiration) is sent, in the listener session, to the queue the listener consumes,
   with a scheduled delivery after the smaller of the retry in and `maximum-delay`, and the
   `retryInRescheduleCount` property one higher (absent on the original: 0).
2. The adapter returns normally, so the container acknowledges (or commits) the original.

The copy is a new message: its `JMSXDeliveryCount` starts at 1, so the broker redelivery attempts
are available again to it. A message with a stale filter key keeps when it was posted
(`staleFilterPostedAt` is set from the original when absent), so the scheduled delivery does not
make it look newer than it is. The duplicate detection id (`_AMQ_DUPL_ID`) is not copied: the
broker would drop the copy as a duplicate of the original. The async hop is copied as is.

The message follows the broker redelivery as before (the adapter rethrows) when:

- the retry in is at or below `threshold` (the core default retry in, 30 s, with the default
  threshold), or absent;
- the message was already rescheduled `maximum-reschedules` times (a missing or negative
  `retryInRescheduleCount` counts as none);
- the message has a last-value key (`_AMQ_LVQ_NAME`, e.g. batch resumes): a delayed copy would
  replace a newer same-key message still pending when it arrives, losing the newer one;
- the listener consumes a topic subscription (sending to the topic would reach every
  subscription);
- the copy cannot be sent (the failure is added to the listener exception as suppressed and
  logged). The original is never acknowledged without a copy sent.

Non-retriable failures (dropped) are unchanged.

### Bounds

Each copy is a new message with the full broker redelivery budget, and `maximum-reschedules` counts
reschedules only. So a message runs its handler at most `(maximum-reschedules + 1) ×
max-delivery-attempts` times (31 × 13 = 403 with the defaults) and lives at most
`maximum-reschedules × maximum-delay` plus one broker budget per copy (about 6.5 days) when long
and short failures alternate; about 31 runs over 30 hours (plus one broker budget) when every
failure is a long retry in. A copy can therefore be handled hours after newer messages: give
state-replacing messages a stale filter key (the copy keeps the original posted-at). A service
whose handler makes a billable or customer-visible call before failing with a long retry in, or
applies order-sensitive state without a stale filter key, should set `enabled=false` or a lower
`maximum-reschedules`.

Rescheduling stops the dead-lettering, not the calls: a 23-hour `Retry-After` still runs the
handler once per `maximum-delay` (about 23 times at the default). The service client's
Retry-After gate, which fails such calls without sending them, is what avoids them.

### Sessions

- **Transacted** (the library default for listener containers): the copy and the
  acknowledgement are one commit. A rollback (the commit fails, the process stops) discards the
  copy and the broker redelivers the original.
- **Non-transacted** (`AUTO_ACKNOWLEDGE`, `CLIENT_ACKNOWLEDGE`, `DUPS_OK_ACKNOWLEDGE`): the copy
  is sent before the container acknowledges the original. A crash between the two delivers the
  message twice (the original redelivered and the copy), never zero times.

## Properties

Prefix `org.coldis.library.service.jms.retry-in-reschedule`. Read on every failure.

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | `false`: every retriable failure follows the broker redelivery, as before. |
| `threshold` | `30s` | Retry in above which a message is rescheduled. |
| `maximum-delay` | `1h` | Longest delay of one reschedule: the copy is delivered after `min(retry in, maximum-delay)`. Not positive: nothing is rescheduled. |
| `maximum-reschedules` | `30` | Reschedules of a message (30 hours at the default delay) after which it follows the broker redelivery (and its attempts) again. `0`: nothing is rescheduled. |

## Metrics and logs

| Metric | Type | Tags | Meaning |
|---|---|---|---|
| `jms.listener.retry.in.rescheduled` | counter | `destination` | Copies sent with a scheduled delivery, counted once sent (in a transacted session, before the commit). |
| `jms.listener.retry.in.reschedule.skipped` | counter | `destination`, `reason` = `maximum-reschedules`, `last-value`, `not-a-queue` or `failed` | Failures with a retry in above the threshold that followed the broker redelivery instead. |

`destination` is the address of the received message, as in `jms.listener.messages.dropped`.
Reschedules log one INFO line, and skipped reschedules one WARN line, at most once a minute per
destination and outcome; every reschedule is logged at DEBUG. A growing `failed` or
`maximum-reschedules` count means messages are again heading for the dead letter queue.

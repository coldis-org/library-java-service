# JMS async hops

A message sent while handling a JMS message carries an async hop one higher than the message being
handled, so a chain of listeners that keep sending to each other (a loop) is stopped after a bounded
number of hops.

## How it works

- The hop travels in the `asyncHop` message property
  (`ExtendedMessagingMessageListenerAdapter.CURRENT_ASYNC_HOP_PARAMETER`); a message without it is
  at hop 0.
- On receipt, the converter (`EnhancedJmsMessageConverter`) adds 1 to the received hop and keeps it
  in the thread context; messages sent from the handler carry that value (1 when there is none,
  e.g. outside a listener).
- On destinations in `org.coldis.library.service.jms.maximum-async-hops-ignored-for.<destination>`
  (`/` replaced by `-`), the hop of messages sent from the handler restarts at 0 instead. Defaults:
  `batch-delete` and `batch-resume`.
- The listener adapter (`ExtendedMessagingMessageListenerAdapter`) compares the received hop with
  `org.coldis.library.service.jms.maximum-async-hops` (default `50`; `0` or less disables the
  check). A message over it is not handled: a copy goes to the `async-hops/exceeded` queue with its
  hop reset to 0 and its original address and queue set, so the broker retry operation (the
  console "Retry") moves it back, and a WARN is logged.

## Metrics

Micrometer metrics, in the same registry as the other JMS listener metrics. `destination` is the
address of the received message, as in `jms.listener.messages.dropped` and `jms.stale.filter.*`.

| Metric | Type | Tags | Meaning |
|---|---|---|---|
| `jms.async.hops` | distribution summary | `destination` | Hop of each delivery that reaches the async hops check, as read from the message (`asyncHop`, 0 when absent), recorded before the check, so messages over the limit are included. Messages dropped by the [stale message filter](stale-message-filter.md) before the check are not recorded. Count, sum and max only (no histogram buckets or percentiles): 3 series per destination. A redelivered message is recorded again. |
| `jms.async.hops.exceeded` | counter | `destination` | Deliveries over the limit moved to `async-hops/exceeded`, counted once the copy was sent: in a transacted session that is before the commit, so a delivery rolled back afterwards is counted again when redelivered. |

`max` of `jms.async.hops` close to `maximum-async-hops` shows chains about to be stopped; a
growing `jms.async.hops.exceeded` shows chains that were. No metric is recorded without a meter
registry.

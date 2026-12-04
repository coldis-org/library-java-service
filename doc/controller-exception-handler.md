# Controller exception handler

`ControllerExceptionHandler` (`service/serialization`) turns exceptions thrown by controllers into
`SimpleMessage[]` responses with a `Retry-After` header. It handles every `Throwable`, so Spring
MVC's own request errors (unreadable or mismatched JSON bodies, unsupported media types, argument
type mismatches, unknown methods) reach it too and are answered by the unexpected error handler,
except a request nothing serves (no handler, or a missing static file), which is a 404.

| Exception | Status | Message |
|-----------|--------|---------|
| `ConstraintViolationException` | 400 | One message per violation, field-level, localized by code |
| `BusinessException` | the exception's | The exception's messages, localized by code |
| `IntegrationException` | the exception's | The exception's internal message, localized by code |
| `NoResourceFoundException`, `NoHandlerFoundException` | 404 | Code `error.not-found`, logged at debug. A missing hashed bundle during a rolling deploy shows up only in 404 counts |
| any other `Throwable` | 500 | Code `error.unexpected`, the exception message as content |

## Hiding exception details

`org.coldis.library.service.exception.expose-details` (default `true`) controls whether unexpected
and integration errors return their internal text. The default keeps the behaviour above.

Set it to `false` in services that clients outside your network call. Their unexpected errors then
return exception text such as class cast or JSON parser messages, and their integration errors
return text from upstream services or providers, none of which is meant for those clients. With
`false`:

- Unexpected errors, request parsing errors included, return code `error.unexpected` with a generic
  content and a reference (a random UUID), also passed as the message's only parameter.
- Integration errors whose code has a localized message (one the message service resolves) keep it:
  that message was written for clients. Any other integration error returns the same generic
  message as unexpected errors. `error.unexpected` itself never counts as localized, so a generic
  message relayed from a called service gets a reference of this service.
- The full exception (message and stack trace) is logged at `error` with the same reference, so a
  client quoting it leads to the log line.
- A kept localized integration message is returned with its parameters, as before: put only values
  that are safe to show to clients in the parameters of localized messages.
- Status codes and `Retry-After` headers don't change.
- Business and validation messages are returned as before: they are written for clients.

The generic content is the message service's `error.unexpected` message, with the reference as its
`{0}` argument. Without one, it is `An unexpected error occurred. Reference: <reference>.`

### Hiding details on some paths only

`org.coldis.library.service.exception.hide-details-paths` (default empty) hides details on some
request paths only, for services that keep `expose-details=true` for their internal callers but
expose a few paths to outside clients (partner webhooks, short links). It is a comma-separated list
of Spring `PathPattern` patterns, such as `/integration/**` or `/webhook/*/receive`. When the
request path matches any of them, unexpected and integration errors behave exactly as with
`expose-details=false`. With `expose-details=false`, details stay hidden on every path.

- The request path is the request URI without the context path (the servlet path included), the
  path Spring MVC matches request mappings against: patterns are written like the controllers'
  mappings, from the first slash after the context path.
- The handler matches against the path Spring MVC parsed for the request when there is one, so both
  see the same path (path parameters such as `;x=1` dropped, segments decoded).
- Matching follows `PathPattern`: case-sensitive, `*` matches one path segment, `**` any number of
  trailing segments, `{name}` one segment, and no optional trailing slash. A service that makes its
  own request mappings case-insensitive or trailing-slash tolerant must write patterns that cover
  those variants (`/webhook/**` covers `/webhook/partner/receive/`).
- Hiding is opt-in per path: an outside-facing endpoint left off the list exposes details. Prefer
  prefix patterns that cover a whole family of endpoints (`/webhook/**`) over single endpoints, and
  prefer `expose-details=false` when most paths face outside clients.
- Each pattern must start with `/`, or the startup fails: a pattern without it would never match.
  A pattern that does not parse fails the startup too. Blank entries are ignored.
- The patterns are parsed once, when the handler is created. Matching costs nothing on requests
  that don't fail, and nothing on any request when the list is empty.
- Only errors that reach this handler are covered (see the last section): errors raised in servlet
  filters on those paths are not.

`ControllerExceptionHandler.setExposeDetails` changes the setting at runtime, for every request at
once. It exists for tests: configure services through the property.

Services that call a service with `false` through the generated clients receive the generic message
in the `IntegrationException` they get, so their own logs show the reference, not the detail: find
the detail in the called service's log.

Errors raised outside controllers (in servlet filters, for instance) don't reach this handler: they
go to Spring Boot's error controller, which leaves the message out unless `server.error.include-message`
says otherwise.

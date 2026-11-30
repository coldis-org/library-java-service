# Controller exception handler

`ControllerExceptionHandler` (`service/serialization`) turns exceptions thrown by controllers into
`SimpleMessage[]` responses with a `Retry-After` header. It handles every `Throwable`, so Spring
MVC's own request errors (unreadable or mismatched JSON bodies, unsupported media types, argument
type mismatches, unknown methods) reach it too and are answered by the unexpected error handler.

| Exception | Status | Message |
|-----------|--------|---------|
| `ConstraintViolationException` | 400 | One message per violation, field-level, localized by code |
| `BusinessException` | the exception's | The exception's messages, localized by code |
| `IntegrationException` | the exception's | The exception's internal message, localized by code |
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

`ControllerExceptionHandler.setExposeDetails` changes the setting at runtime, for every request at
once. It exists for tests: configure services through the property.

Services that call a service with `false` through the generated clients receive the generic message
in the `IntegrationException` they get, so their own logs show the reference, not the detail: find
the detail in the called service's log.

Errors raised outside controllers (in servlet filters, for instance) don't reach this handler: they
go to Spring Boot's error controller, which leaves the message out unless `server.error.include-message`
says otherwise.

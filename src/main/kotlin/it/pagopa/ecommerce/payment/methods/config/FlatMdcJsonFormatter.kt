package it.pagopa.ecommerce.payment.methods.config

import io.quarkus.logging.json.runtime.JsonFormatter
import io.quarkus.runtime.StartupEvent
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import java.util.logging.Handler
import java.util.logging.LogManager
import org.jboss.logmanager.ExtLogRecord

/**
 * Quarkus JSON formatter that writes the MDC entries (e.g. `ctx_*`) as top level fields of the JSON
 * document instead of nesting them under the `mdc` object.
 *
 * The `mdc` key itself must be excluded from the output through
 * `quarkus.log.console.json.excluded-keys`, otherwise the same entries would be logged twice.
 */
class FlatMdcJsonFormatter(keyOverrides: String?) : JsonFormatter(keyOverrides) {

    override fun after(
        generator: org.jboss.logmanager.formatters.StructuredFormatter.Generator,
        record: ExtLogRecord,
    ) {
        super.after(generator, record)
        record.mdcCopy.forEach { (key, value) ->
            if (key != null && value != null) {
                generator.add(key, value)
            }
        }
    }
}

/**
 * Replaces, at startup, the formatter installed by `quarkus-logging-json` on the log handlers with
 * [FlatMdcJsonFormatter], copying over the configuration already applied by Quarkus. Quarkus 3.26
 * has no native option to flatten the MDC.
 */
@ApplicationScoped
class FlatMdcJsonFormatterInstaller {

    fun onStart(@Observes event: StartupEvent) {
        install(LogManager.getLogManager().getLogger("")?.handlers.orEmpty().toList())
    }

    private fun install(handlers: List<Handler>) {
        handlers.forEach { handler ->
            if (handler is org.jboss.logmanager.ExtHandler) {
                install(handler.handlers.toList())
            }
            val formatter = handler.formatter
            if (formatter is JsonFormatter && formatter !is FlatMdcJsonFormatter) {
                handler.formatter = flatten(formatter)
            }
        }
    }

    private fun flatten(source: JsonFormatter): FlatMdcJsonFormatter =
        FlatMdcJsonFormatter(source.keyOverrides).apply {
            excludedKeys = source.excludedKeys
            additionalFields = source.additionalFields
            isPrettyPrint = source.isPrettyPrint
            recordDelimiter = source.recordDelimiter
            isPrintDetails = source.isPrintDetails
            exceptionOutputType = source.exceptionOutputType
            setZoneId(source.zoneId.id)
        }
}

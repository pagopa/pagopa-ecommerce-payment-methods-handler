package it.pagopa.ecommerce.payment.methods.config

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import io.quarkus.logging.json.runtime.JsonFormatter
import io.quarkus.test.junit.QuarkusTest
import java.util.logging.Formatter
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogManager
import org.jboss.logmanager.ExtHandler
import org.jboss.logmanager.ExtLogRecord
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Verifies that the console JSON formatter configured via application.properties writes MDC entries
 * (e.g. `ctx_*`) at the root of the JSON document (`quarkus.log.console.json.mdc.flat-fields`).
 */
@QuarkusTest
class JsonLoggingConfigTest {

    private val mapper = ObjectMapper()

    @Test
    fun `mdc entries are written at the root of the json document`() {
        val formatter = findConsoleJsonFormatter()
        assertNotNull(formatter, "console JSON formatter not found")

        val record = ExtLogRecord(Level.INFO, "hello", JsonLoggingConfigTest::class.java.name)
        record.putMdc("ctx_transaction_id", "tx-1")
        record.putMdc("ctx_details", "{\"a\":\"b\"}")
        val json: JsonNode = mapper.readTree(formatter!!.format(record))

        assertEquals("tx-1", json["ctx_transaction_id"].asText())
        assertEquals("{\"a\":\"b\"}", json["ctx_details"].asText())
        assertFalse(json.has("mdc"))
        assertFalse(json.has("loggerClassName"))
        assertTrue(json.has("service.name"))
        assertEquals("hello", json["message"].asText())
    }

    private fun findConsoleJsonFormatter(): Formatter? {
        fun walk(handler: Handler): Formatter? {
            if (handler.formatter is JsonFormatter) return handler.formatter
            if (handler is ExtHandler) {
                for (child in handler.handlers) walk(child)?.let {
                    return it
                }
            }
            return null
        }
        for (handler in LogManager.getLogManager().getLogger("").handlers) {
            walk(handler)?.let {
                return it
            }
        }
        return null
    }
}

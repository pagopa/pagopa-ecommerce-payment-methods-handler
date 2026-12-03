package it.pagopa.ecommerce.payment.methods.config

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import io.quarkus.logging.json.runtime.AdditionalField
import io.quarkus.logging.json.runtime.JsonLogConfig.AdditionalFieldConfig.Type
import io.quarkus.test.junit.QuarkusTest
import java.util.logging.Level
import java.util.logging.LogManager
import org.jboss.logmanager.ExtHandler
import org.jboss.logmanager.ExtLogRecord
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@QuarkusTest
class FlatMdcJsonFormatterTest {

    private val mapper = ObjectMapper()

    private fun format(formatter: FlatMdcJsonFormatter, mdc: Map<String, String>): JsonNode {
        val record = ExtLogRecord(Level.INFO, "hello", FlatMdcJsonFormatterTest::class.java.name)
        mdc.forEach { (k, v) -> record.putMdc(k, v) }
        return mapper.readTree(formatter.format(record))
    }

    @Test
    fun `ctx fields are written in the root of the json document`() {
        val formatter = FlatMdcJsonFormatter(null).apply { excludedKeys = setOf("mdc") }

        val json =
            format(
                formatter,
                mapOf(
                    "ctx_transaction_id" to "tx-1",
                    "ctx_details" to "{\"a\":\"b\"}",
                    "ctx_event_code" to "EVT",
                ),
            )

        assertEquals("tx-1", json["ctx_transaction_id"].asText())
        assertEquals("{\"a\":\"b\"}", json["ctx_details"].asText())
        assertEquals("EVT", json["ctx_event_code"].asText())
        assertFalse(json.has("mdc"))
    }

    @Test
    fun `standard fields and additional fields are preserved`() {
        val formatter =
            FlatMdcJsonFormatter(null).apply {
                excludedKeys = setOf("mdc")
                additionalFields = mapOf("service.name" to AdditionalField("svc", Type.STRING))
            }

        val json = format(formatter, mapOf("ctx_user_id" to "u1"))

        assertEquals("hello", json["message"].asText())
        assertEquals("INFO", json["level"].asText())
        assertEquals("svc", json["service.name"].asText())
        assertEquals("u1", json["ctx_user_id"].asText())
    }

    @Test
    fun `without mdc exclusion entries are duplicated, so exclusion is required`() {
        val formatter = FlatMdcJsonFormatter(null)

        val json = format(formatter, mapOf("ctx_user_id" to "u1"))

        assertEquals("u1", json["ctx_user_id"].asText())
        assertEquals("u1", json["mdc"]["ctx_user_id"].asText())
    }

    @Test
    fun `empty mdc produces no extra fields`() {
        val formatter = FlatMdcJsonFormatter(null).apply { excludedKeys = setOf("mdc") }

        val json = format(formatter, emptyMap())

        assertFalse(json.fieldNames().asSequence().any { it.startsWith("ctx_") })
        assertFalse(json.has("mdc"))
    }

    @Test
    fun `installer replaces the console json formatter at startup`() {
        val console = findConsoleFormatter()

        assertTrue(console is FlatMdcJsonFormatter, "console formatter was $console")
        val json = format(console as FlatMdcJsonFormatter, mapOf("ctx_order_id" to "o1"))
        assertEquals("o1", json["ctx_order_id"].asText())
        // configuration from application.properties is carried over
        assertFalse(json.has("mdc"))
        assertFalse(json.has("loggerClassName"))
        assertTrue(json.has("service.name"))
    }

    private fun findConsoleFormatter(): java.util.logging.Formatter? {
        fun walk(handler: java.util.logging.Handler): java.util.logging.Formatter? {
            if (handler.formatter is FlatMdcJsonFormatter) return handler.formatter
            if (handler is ExtHandler) {
                handler.handlers.forEach {
                    walk(it)?.let { f ->
                        return f
                    }
                }
            }
            return null
        }
        LogManager.getLogManager().getLogger("").handlers.forEach {
            walk(it)?.let { f ->
                return f
            }
        }
        return null
    }
}

package com.lperezmo.voicerelay

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class DishNamerTest {

    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 1, 2, 3)

    @Test fun `the request sends the photo as a jpeg image block, then the question, to Haiku`() {
        val body = DishNamer.body(jpeg, "low")
        assertEquals("claude-haiku-5-5", body.getString("model"))
        assertEquals(DishNamer.SYSTEM, body.getString("system"))
        val messages = body.getJSONArray("messages")
        assertEquals(1, messages.length())
        val content = messages.getJSONObject(0).getJSONArray("content")
        assertEquals("user", messages.getJSONObject(0).getString("role"))
        val image = content.getJSONObject(0)
        assertEquals("image", image.getString("type"))
        val source = image.getJSONObject("source")
        assertEquals("base64", source.getString("type"))
        assertEquals("image/jpeg", source.getString("media_type"))
        assertEquals(Base64.getEncoder().encodeToString(jpeg), source.getString("data"))
        assertEquals("text", content.getJSONObject(1).getString("type"))
        assertEquals(DishNamer.ASK, content.getJSONObject(1).getString("text"))
    }

    @Test fun `the answer is held to a schema of food, dish and kind, with low effort unless left out`() {
        val config = DishNamer.body(jpeg, "low").getJSONObject("output_config")
        assertEquals("low", config.getString("effort"))
        val format = config.getJSONObject("format")
        assertEquals("json_schema", format.getString("type"))
        val schema = format.getJSONObject("schema")
        assertEquals("object", schema.getString("type"))
        assertFalse(schema.getBoolean("additionalProperties"))
        val required = schema.getJSONArray("required")
        assertEquals(setOf("food", "dish", "kind"), (0 until required.length()).map { required.getString(it) }.toSet())
        val kind = schema.getJSONObject("properties").getJSONObject("kind")
        assertEquals("string", kind.getString("type"))
        assertEquals(listOf("food", "opened"), (0 until 2).map { kind.getJSONArray("enum").getString(it) })
        assertEquals("boolean", schema.getJSONObject("properties").getJSONObject("food").getString("type"))
        assertEquals("string", schema.getJSONObject("properties").getJSONObject("dish").getString("type"))
        val plain = DishNamer.body(jpeg, null).getJSONObject("output_config")
        assertFalse(plain.has("effort"))
        assertTrue(plain.has("format"))
    }

    @Test fun `the prompt prefers the plainer name for cheese and cheesecake`() {
        assertTrue(DishNamer.SYSTEM.contains(DishNamer.LITERAL_RULE))
        assertTrue(DishNamer.LITERAL_RULE.contains("cheesecake"))
        assertTrue(DishNamer.LITERAL_RULE.contains("tofu"))
        assertTrue(DishNamer.LITERAL_RULE.contains("plainer, more literal name"))
        for (cue in listOf("packaging", "wrapper", "rind", "crust", "plating", "cutlery")) {
            assertTrue(cue, DishNamer.LITERAL_RULE.contains(cue))
        }
    }

    @Test fun `notes go in their own labelled block before the question, only when there are some`() {
        assertEquals(2, DishNamer.body(jpeg, "low", notes = null).getJSONArray("messages").getJSONObject(0).getJSONArray("content").length())
        assertEquals(2, DishNamer.body(jpeg, "low", notes = "   ").getJSONArray("messages").getJSONObject(0).getJSONArray("content").length())
        val body = DishNamer.body(jpeg, "low", notes = "I never buy cheesecake.\nThe white tub is always Greek yogurt.")
        assertEquals(DishNamer.SYSTEM, body.getString("system"))
        assertFalse(body.getString("system").contains("cheesecake."))
        val content = body.getJSONArray("messages").getJSONObject(0).getJSONArray("content")
        assertEquals(3, content.length())
        assertEquals("image", content.getJSONObject(0).getString("type"))
        assertEquals(
            FoodNotes.LEAD + "\n<kitchen_notes>\nI never buy cheesecake.\nThe white tub is always Greek yogurt.\n</kitchen_notes>",
            content.getJSONObject(1).getString("text"),
        )
        assertEquals(DishNamer.ASK, content.getJSONObject(2).getString("text"))
        // The answer's shape stays forced, whatever the notes say.
        assertEquals("json_schema", body.getJSONObject("output_config").getJSONObject("format").getString("type"))
    }

    @Test fun `a named dish is read and tidied`() {
        assertEquals(DishNamer.Named("Chicken Tortilla Soup", opened = false), DishNamer.parse("""{"food": true, "dish": "Chicken Tortilla Soup", "kind": "food"}"""))
        assertEquals(DishNamer.Named("Chicken Tortilla Soup", opened = false), DishNamer.parse("""{"food":true,"dish":"  chicken tortilla soup. ","kind":"food"}"""))
    }

    @Test fun `a packaged product just opened is read as opened, and a missing or odd kind as food`() {
        assertEquals(DishNamer.Named("Sriracha", opened = true), DishNamer.parse("""{"food": true, "dish": "sriracha", "kind": "opened"}"""))
        assertEquals(DishNamer.Named("Pad Thai", opened = false), DishNamer.parse("""{"food": true, "dish": "Pad Thai"}"""))
        assertEquals(DishNamer.Named("Pad Thai", opened = false), DishNamer.parse("""{"food": true, "dish": "Pad Thai", "kind": "jar"}"""))
    }

    @Test fun `the prompt tells the two kinds apart`() {
        assertTrue(DishNamer.SYSTEM.contains("\"opened\""))
        assertTrue(DishNamer.SYSTEM.contains("condiment"))
        assertTrue(DishNamer.SYSTEM.contains("\"food\" for anything cooked or prepared"))
    }

    @Test fun `no food, no name or no JSON prints nothing`() {
        assertNull(DishNamer.parse("""{"food": false, "dish": ""}"""))
        assertNull(DishNamer.parse("""{"food": false, "dish": "A Wooden Table"}"""))
        assertNull(DishNamer.parse("""{"food": true, "dish": "   "}"""))
        assertNull(DishNamer.parse("""{"food": true, "dish": "\"\""}"""))
        assertNull(DishNamer.parse("Chicken soup"))
        assertNull(DishNamer.parse(""))
        assertNull(DishNamer.parse(null))
    }

    @Test fun `clean makes one Title Case line and keeps small words and capitals as they should be`() {
        assertEquals("Rice with Black Beans", DishNamer.clean("rice WITH black beans"))
        assertEquals("BBQ Pulled Pork", DishNamer.clean("BBQ pulled pork"))
        assertEquals("Pad Thai", DishNamer.clean("\"Pad\nThai\""))
        assertEquals("Mac and Cheese", DishNamer.clean("“mac and cheese”!"))
        assertEquals("The Soup", DishNamer.clean("the soup"))
        assertNull(DishNamer.clean(" .. "))
    }

    @Test fun `a long name is cut to 40 characters at a word`() {
        val long = DishNamer.clean("slow cooked beef and vegetable stew with potatoes and carrots")!!
        assertTrue(long, long.length <= DishNamer.MAX_CHARS)
        assertEquals("Slow Cooked Beef and Vegetable Stew", long)
        val word = DishNamer.clean("a".repeat(60))!!
        assertEquals(DishNamer.MAX_CHARS, word.length)
    }

    @Test fun `nameDish posts the request and retries a 400 about effort once without it`() {
        val server = MockWebServer().apply { start() }
        try {
            val client = AnthropicClient("sk-ant-test", server.url("/v1").toString().trimEnd('/'), OkHttpClient())
            server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"effort is not supported on this model"}}"""))
            server.enqueue(
                MockResponse().setBody(
                    """{"content":[{"type":"text","text":"{\"food\":true,\"dish\":\"Pad Thai\"}"}],""" +
                        """"stop_reason":"end_turn","usage":{"input_tokens":900,"output_tokens":12}}""",
                ),
            )
            val r = client.nameDish(jpeg, "I never buy cheesecake.")
            assertEquals("Pad Thai", DishNamer.parse(r.text)?.name)
            assertEquals(900, r.inputTokens)
            val first = JSONObject(server.takeRequest().body.readUtf8())
            assertEquals("low", first.getJSONObject("output_config").getString("effort"))
            val second = server.takeRequest()
            assertEquals(AnthropicClient.API_VERSION, second.getHeader("anthropic-version"))
            val retry = JSONObject(second.body.readUtf8())
            assertFalse(retry.getJSONObject("output_config").has("effort"))
            assertTrue(retry.getJSONObject("output_config").has("format"))
            for (sent in listOf(first, retry)) {
                val content = sent.getJSONArray("messages").getJSONObject(0).getJSONArray("content")
                assertTrue(content.getJSONObject(1).getString("text").contains("I never buy cheesecake."))
            }
        } finally {
            server.shutdown()
        }
    }

    @Test fun `nameDish does not retry other errors`() {
        val server = MockWebServer().apply { start() }
        try {
            val client = AnthropicClient("sk-ant-test", server.url("/v1").toString().trimEnd('/'), OkHttpClient())
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"invalid x-api-key"}}"""))
            val r = client.nameDish(jpeg)
            assertNull(r.text)
            assertEquals(401, r.httpCode)
            assertEquals("invalid x-api-key", r.error)
            assertEquals(1, server.requestCount)
        } finally {
            server.shutdown()
        }
    }
}

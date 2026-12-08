package com.muri.carlog.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAiTest {
    @Test
    fun buildsResponsesRequestWithImageAndPdf() {
        val body = OpenAiBackend.requestBody(
            model = "gpt-5.5", system = "SYS",
            pages = listOf(Attachment(byteArrayOf(1, 2), "image/jpeg"), Attachment(byteArrayOf(3), "application/pdf")),
            prompt = "Read it", webSearches = 3, maxTokens = 8000,
        )
        val root = Json.parseToJsonElement(body).jsonObject
        assertEquals("gpt-5.5", root["model"]!!.jsonPrimitive.content)
        assertEquals("SYS", root["instructions"]!!.jsonPrimitive.content)
        val content = root["input"]!!.jsonArray[0].jsonObject["content"]!!.jsonArray
        assertEquals("input_image", content[0].jsonObject["type"]!!.jsonPrimitive.content)
        assertTrue(content[0].jsonObject["image_url"]!!.jsonPrimitive.content.startsWith("data:image/jpeg;base64,AQI="))
        assertEquals("input_file", content[1].jsonObject["type"]!!.jsonPrimitive.content)
        assertTrue(content[1].jsonObject["file_data"]!!.jsonPrimitive.content.startsWith("data:application/pdf;base64,"))
        assertEquals("input_text", content[2].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("web_search", (root["tools"] as JsonArray)[0].jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun noToolsWithoutSearch() {
        val body = OpenAiBackend.requestBody("m", "s", emptyList(), "p", 0, 100)
        assertTrue((Json.parseToJsonElement(body) as JsonObject)["tools"] == null)
    }

    @Test
    fun readsOutputTextSkippingSearchCalls() {
        val response = """{"id":"resp_1","status":"completed","output":[
            {"type":"web_search_call","id":"ws_1","status":"completed"},
            {"type":"reasoning","id":"rs_1","summary":[]},
            {"type":"message","role":"assistant","content":[{"type":"output_text","text":"{\"make\":\"Ford\"}","annotations":[]}]}]}"""
        assertEquals("{\"make\":\"Ford\"}", OpenAiBackend.outputText(response))
        assertEquals("Ford", CarAi.parseVehicle(OpenAiBackend.outputText(response)).make)
    }

    @Test
    fun readsErrorMessage() {
        assertEquals("Incorrect API key provided", OpenAiBackend.errorMessage("""{"error":{"message":"Incorrect API key provided","type":"invalid_request_error"}}"""))
    }
}

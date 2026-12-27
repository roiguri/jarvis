package com.jarvis.app.data.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LiveProtocolTest {
    @Test
    fun buildLiveWsUrlCarriesTheCallIdWhenGiven() {
        assertEquals(
            "wss://hub.example.ts.net/v1/live?voice=Charon&call_id=c_0f9a8b7c6d5e4f30",
            LiveSessionClient.buildLiveWsUrl("https://hub.example.ts.net", "Charon", "c_0f9a8b7c6d5e4f30"),
        )
    }

    @Test
    fun buildLiveWsUrlCarriesModeWhenGiven() {
        assertEquals(
            "wss://hub.example.ts.net/v1/live?voice=Charon&call_id=c_0f9a8b7c6d5e4f30&mode=pipeline",
            LiveSessionClient.buildLiveWsUrl(
                "https://hub.example.ts.net",
                "Charon",
                "c_0f9a8b7c6d5e4f30",
                "pipeline",
            ),
        )
        assertEquals(
            "wss://hub.example.ts.net/v1/live?voice=Charon&mode=gemini_live",
            LiveSessionClient.buildLiveWsUrl(
                "https://hub.example.ts.net",
                "Charon",
                mode = "gemini_live",
            ),
        )
    }

    @Test
    fun buildLiveWsUrlConvertsSchemesAndEncodesVoice() {
        assertEquals(
            "wss://hub.example.ts.net/v1/live?voice=Charon",
            LiveSessionClient.buildLiveWsUrl("https://hub.example.ts.net/", "Charon"),
        )
        assertEquals(
            "ws://127.0.0.1:8000/v1/live?voice=Orus",
            LiveSessionClient.buildLiveWsUrl("http://127.0.0.1:8000", "Orus"),
        )
    }

    @Test
    fun parseControlEventHandlesAllKnownTypes() {
        assertEquals(
            LiveControlEvent.Ready(voice = "Charon", model = "gemini-4-live"),
            LiveSessionClient.parseControlEvent("""{"type":"ready","voice":"Charon","model":"gemini-4-live"}"""),
        )
        assertEquals(
            LiveControlEvent.Transcript(role = "assistant", text = "Hi Roi"),
            LiveSessionClient.parseControlEvent("""{"type":"transcript","role":"assistant","text":"Hi Roi"}"""),
        )
        assertEquals(
            LiveControlEvent.Interrupted,
            LiveSessionClient.parseControlEvent("""{"type":"interrupted"}"""),
        )
        assertEquals(
            LiveControlEvent.TurnComplete,
            LiveSessionClient.parseControlEvent("""{"type":"turn_complete"}"""),
        )
        assertEquals(
            LiveControlEvent.ToolStatus(state = "running", name = "ask_jarvis"),
            LiveSessionClient.parseControlEvent("""{"type":"tool_status","state":"running","name":"ask_jarvis"}"""),
        )
        assertEquals(
            LiveControlEvent.Mood(LiveMood.CONCERNED),
            LiveSessionClient.parseControlEvent("""{"type":"mood","mood":"concerned"}"""),
        )
        assertEquals(
            LiveControlEvent.Mood(LiveMood.NEUTRAL),
            LiveSessionClient.parseControlEvent("""{"type":"mood","mood":"a_later_mood"}"""),
        )
        assertEquals(
            LiveControlEvent.Unknown("future_event"),
            LiveSessionClient.parseControlEvent("""{"type":"future_event"}"""),
        )
        assertNull(LiveSessionClient.parseControlEvent("not-json"))
    }

    @Test
    fun appendTranscriptChunkInsertsSpaceAfterSentencePunctuationOnly() {
        assertEquals(
            "Done. Here it is.",
            LiveSessionController.appendTranscriptChunk("Done.", "Here it is."),
        )
        assertEquals(
            "שלום! מה נשמע?",
            LiveSessionController.appendTranscriptChunk("שלום!", "מה נשמע?"),
        )
        // Mid-word subword chunks are never split
        assertEquals(
            "working",
            LiveSessionController.appendTranscriptChunk("work", "ing"),
        )
        // Existing space is not doubled
        assertEquals(
            "Done. Next",
            LiveSessionController.appendTranscriptChunk("Done.", " Next"),
        )
    }
}

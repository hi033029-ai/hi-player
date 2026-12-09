package com.example.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SongRecognizerParseTest {
    @Test fun picksTheBestScoredRecordingClosestInLength() {
        val reply = """{"status":"ok","results":[
            {"id":"a","score":0.42,"recordings":[{"title":"Wrong","artists":[{"name":"Nobody"}]}]},
            {"id":"b","score":0.97,"recordings":[
                {"title":"Warriors (Live)","duration":260,"artists":[{"name":"Imagine Dragons"}]},
                {"title":"Warriors","duration":170,"artists":[{"name":"Imagine Dragons"}]}]}]}"""
        assertEquals(SongRecognizer.Song("Warriors", "Imagine Dragons"), SongRecognizer.parse(reply, 171))
    }

    @Test fun noConfidentMatchIsNull() {
        assertNull(SongRecognizer.parse("""{"status":"ok","results":[]}""", 100))
        assertNull(SongRecognizer.parse("""{"status":"ok","results":[{"id":"a","score":0.2,"recordings":[{"title":"X"}]}]}""", 100))
    }

    @Test fun invalidKeyIsASetupProblem() {
        try {
            SongRecognizer.parse("""{"status":"error","error":{"code":4,"message":"invalid API key"}}""", 100)
            fail("expected an error")
        } catch (e: SongRecognizer.RecognitionException) {
            assertEquals(SongRecognizer.Problem.NOT_SET_UP, e.problem)
        }
    }
}

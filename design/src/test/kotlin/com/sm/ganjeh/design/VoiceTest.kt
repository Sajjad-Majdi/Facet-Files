package com.sm.ganjeh.design

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceTest {
    private class Run(val local: Boolean, val to: Heard) : Ears {
        var finished = false
        var closed = false
        override fun start() {}
        override fun finish() { finished = true }
        override fun close() { closed = true }
    }

    private val runs = ArrayList<Run>()
    private var timer: Pair<Long, () -> Unit>? = null
    private val written = ArrayList<String>()
    private val told = ArrayList<Miss>()
    private val voice = Voice(
        ears = { local, to -> Run(local, to).also { runs.add(it) } },
        later = { ms, task -> val t = ms to task; timer = t; { if (timer === t) timer = null } },
        write = { written.add(it) }, changed = {}, loud = {}, tell = { told.add(it) },
    )

    private val run get() = runs.last()
    private fun timeOut() = timer!!.also { timer = null }.second()

    @Test
    fun wordsAreAddedAfterWhatWasTyped() {
        assertEquals("cat" to 3, joined("", " cat ", ""))
        assertEquals("my cat" to 6, joined("my", "cat", ""))
        assertEquals("my cat" to 6, joined("my ", "cat", ""))
        assertEquals("a cat dog" to 5, joined("a", "cat", "dog"))
        assertEquals("کیک" to 3, joined("", "كيك", ""))
    }

    @Test
    fun languageFollowsTheApp() {
        assertEquals("fa-IR", voiceTag(true))
        assertEquals("en-US", voiceTag(false))
        assertEquals(true, sameLanguage("fa", "fa-IR"))
        assertEquals(false, sameLanguage("en-GB", "fa-IR"))
    }

    @Test
    fun partialAndFinalWordsThenNothingMore() {
        voice.start(onDevice = false, normal = true)
        val to = run.to
        to.ready()
        assertEquals(Hearing.LISTENING, voice.state)
        to.words("cat", false)
        to.words("cats", true)
        to.failed(Miss.OTHER)
        to.words("again", true)
        assertEquals(listOf("cat", "cats"), written)
        assertEquals(Hearing.IDLE, voice.state)
        assertEquals(true, run.closed)
        assertEquals(null, timer)
        assertEquals(emptyList<Miss>(), told)
    }

    @Test
    fun missingLanguageOnThePhoneGoesToTheUsualOne() {
        voice.start(onDevice = true, normal = true)
        run.to.failed(Miss.LANGUAGE)
        assertEquals(listOf(true, false), runs.map { it.local })
        assertEquals(Hearing.STARTING, voice.state)
        run.to.failed(Miss.LANGUAGE)
        assertEquals(listOf(Miss.LANGUAGE), told)
        assertEquals(Hearing.IDLE, voice.state)
    }

    @Test
    fun busyIsTriedOnceMore() {
        voice.start(onDevice = false, normal = true)
        run.to.failed(Miss.BUSY)
        assertEquals(Voice.RETRY, timer!!.first)
        timeOut()
        assertEquals(2, runs.size)
        run.to.failed(Miss.BUSY)
        assertEquals(listOf(Miss.BUSY), told)
    }

    @Test
    fun silentRecogniserIsGivenUp() {
        voice.start(onDevice = false, normal = true)
        run.to.ready()
        timeOut()
        assertEquals(true, run.finished)
        assertEquals(Hearing.ENDING, voice.state)
        timeOut()
        assertEquals(Hearing.IDLE, voice.state)
        assertEquals(listOf(Miss.NOTHING), told)
    }

    @Test
    fun noErrorAfterWordsWhenNothingMoreIsHeard() {
        voice.start(onDevice = false, normal = true)
        run.to.words("cat", false)
        run.to.ended()
        run.to.failed(Miss.NOTHING)
        assertEquals(emptyList<Miss>(), told)
        assertEquals(listOf("cat"), written)
    }

    @Test
    fun secondTapWaitsForTheLastWords() {
        voice.start(onDevice = false, normal = true)
        run.to.ready()
        run.to.words("my cat", false)
        voice.end()
        assertEquals(true, run.finished)
        run.to.ended()
        assertEquals(Voice.LAST, timer!!.first)
        run.to.words("cat black", true)
        assertEquals("my cat black", written.last())
        assertEquals(Hearing.IDLE, voice.state)
        assertEquals(emptyList<Miss>(), told)
    }

    @Test
    fun stopIsAtOnce() {
        voice.start(onDevice = false, normal = true)
        val to = run.to
        voice.stop()
        to.words("late", true)
        assertEquals(true, run.closed)
        assertEquals(emptyList<String>(), written)
        assertEquals(emptyList<Miss>(), told)
    }
}

package com.backewatsch.mp3player

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.backewatsch.mp3player.model.Track
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** „Als Nächstes abspielen“ mit dem echten Player-Dienst: Titel kommt direkt nach dem laufenden – auch bei Zufall. */
@RunWith(AndroidJUnit4::class)
class QueueTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.app
    private lateinit var a: Track
    private lateinit var b: Track
    private lateinit var c: Track
    private lateinit var d: Track
    private lateinit var x: Track
    private lateinit var y: Track

    @Before fun setUp() {
        instrumentation.runOnMainSync { app.player.stop(); app.library.resetForTests() }
        fun add(name: String): Track {
            val dir = File(instrumentation.targetContext.cacheDir, "queue-test").apply { mkdirs() }
            val file = File(dir, "$name.mp3")
            instrumentation.context.assets.open("untagged.mp3").use { input -> file.outputStream().use { input.copyTo(it) } }
            return runBlocking { app.library.import(file, move = true) }
        }
        a = add("A"); b = add("B"); c = add("C"); d = add("D"); x = add("X"); y = add("Y")
    }

    @After fun tearDown() {
        instrumentation.runOnMainSync { app.player.stop() }
    }

    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)

    private fun queue() = app.player.state.value.queueIds
    private fun currentId() = app.player.state.value.currentId

    private fun waitFor(message: String, timeoutMs: Long = 30_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            var ok = false
            main { ok = condition() }
            if (ok) return
            Thread.sleep(100)
        }
        var ok = false
        main { ok = condition() }
        assertTrue("$message – Wiedergabeliste: ${queue().map(::name)}, läuft: ${currentId()?.let(::name)}", ok)
    }

    private fun name(id: String) = listOf(a, b, c, d, x, y).firstOrNull { it.id == id }?.fileName?.substringBefore('.') ?: id

    @Test fun playNextComesRightAfterCurrentInChosenOrder() {
        main { app.player.play(listOf(a, b, c), 0); app.player.setRepeatMode(androidx.media3.common.Player.REPEAT_MODE_ONE) }
        waitFor("Wiedergabe startet") { queue().size == 3 && currentId() == a.id }

        main { app.player.playNext(x); app.player.playNext(y) }
        waitFor("X und Y direkt nach A, in gewählter Reihenfolge") {
            queue() == listOf(a.id, x.id, y.id, b.id, c.id)
        }

        main { app.player.next() }
        waitFor("als Nächstes kommt X") { currentId() == x.id }
        main { app.player.next() }
        waitFor("danach Y") { currentId() == y.id }
        main { app.player.next() }
        waitFor("dann geht es mit B weiter") { currentId() == b.id }

        // Neues „Als Nächstes“ während B läuft → direkt nach B
        main { app.player.playNext(d) }
        main { app.player.next() }
        waitFor("D kommt direkt nach B") { currentId() == d.id }
    }

    @Test fun playNextAlsoWorksWithShuffle() {
        main { app.player.play(listOf(a, b, c, d), 0, shuffle = true); app.player.setRepeatMode(androidx.media3.common.Player.REPEAT_MODE_ONE) }
        waitFor("Zufallswiedergabe startet mit A") { queue().size == 4 && currentId() == a.id && app.player.state.value.shuffle }

        main { app.player.playNext(x) }
        main { app.player.next() }
        waitFor("trotz Zufall kommt X als Nächstes") { currentId() == x.id }
    }

    @Test fun shuffleOffRestoresOrderAndKeepsPlaying() {
        main { app.player.play(listOf(a, b, c, d), 0); app.player.setRepeatMode(androidx.media3.common.Player.REPEAT_MODE_ONE) }
        waitFor("Start") { queue() == listOf(a.id, b.id, c.id, d.id) }
        main { app.player.toggleShuffle() }
        waitFor("Zufall an, A läuft weiter") { app.player.state.value.shuffle && currentId() == a.id && queue().first() == a.id }
        main { app.player.toggleShuffle() }
        waitFor("Zufall aus → ursprüngliche Reihenfolge") { !app.player.state.value.shuffle && queue() == listOf(a.id, b.id, c.id, d.id) }
        assertEquals(a.id, currentId())
    }

    @Test fun shuffleKeepsEverySongAndThePlayingOne() {
        val all = listOf(a, b, c, d, x, y)
        main { app.player.play(all, 2); app.player.setRepeatMode(androidx.media3.common.Player.REPEAT_MODE_ONE) }
        waitFor("Start bei C") { queue() == all.map { it.id } && currentId() == c.id }
        main { app.player.toggleShuffle() }
        waitFor("Zufall an: bis zum laufenden Lied unverändert, dahinter dieselben Lieder") {
            app.player.state.value.shuffle && currentId() == c.id && queue().take(3) == listOf(a.id, b.id, c.id) &&
                queue().size == 6 && queue().drop(3).toSet() == setOf(d.id, x.id, y.id)
        }
        main { app.player.toggleShuffle() }
        waitFor("Zufall aus → ursprüngliche Reihenfolge, C läuft weiter") {
            !app.player.state.value.shuffle && queue() == all.map { it.id } && currentId() == c.id
        }
    }

    @Test fun bigButtonPausesInsteadOfStartingOver() {
        val list = listOf(a, b, c)
        main { app.player.play(list, 1); app.player.setRepeatMode(androidx.media3.common.Player.REPEAT_MODE_ONE) }
        // Das Testgerät braucht manchmal länger, bis der Ton wirklich läuft
        waitFor("B läuft", 30_000) { currentId() == b.id && app.player.state.value.isPlaying }
        main { app.player.playOrPause(list) }
        waitFor("Pause – B bleibt an der Reihe") { !app.player.state.value.isPlaying && currentId() == b.id && queue().size == 3 }
        main { app.player.playOrPause(list) }
        waitFor("weiter bei B, nicht von vorn", 30_000) { app.player.state.value.isPlaying && currentId() == b.id }
        // Eine andere Sammlung startet von vorn
        main { app.player.playOrPause(listOf(x, y)) }
        waitFor("X startet") { currentId() == x.id && queue() == listOf(x.id, y.id) }
    }

    @Test fun brokenSongIsSkipped() {
        app.library.fileOf(b).writeText("kein Lied")
        main { app.player.play(listOf(b, c), 0); app.player.setRepeatMode(androidx.media3.common.Player.REPEAT_MODE_ONE) }
        waitFor("das kaputte Lied wird übersprungen, C spielt") { currentId() == c.id && app.player.state.value.isPlaying }
    }

    @Test fun addToQueueGoesToTheEnd() {
        main { app.player.play(listOf(a, b), 0); app.player.setRepeatMode(androidx.media3.common.Player.REPEAT_MODE_ONE) }
        waitFor("Start") { queue().size == 2 }
        main { app.player.addToQueue(x); app.player.playNext(y) }
        waitFor("Y als Nächstes, X ans Ende") { queue() == listOf(a.id, y.id, b.id, x.id) }
    }
}

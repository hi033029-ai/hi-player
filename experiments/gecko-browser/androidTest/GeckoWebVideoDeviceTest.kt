package com.example.browser.gecko

import android.content.Context
import android.os.SystemClock
import android.util.Base64
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.ui.WebVideoHandoff
import com.example.ui.screens.HiBrowserFilterEngine
import java.util.zip.GZIPInputStream
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.GeckoView

/** A page whose player shows a 3-second ad and then the 60-second video. Plain blue VP8, made with ffmpeg. */
internal object WebVideoFixture {
    const val PAGE = "<!doctype html><meta name=viewport content='width=device-width'><title>Website video</title>" +
        "<style>body{margin:0}video{width:100vw;height:56vw;display:block}</style><video id=v src=/spot.webm></video>" +
        "<script>v.onclick=()=>v.play();v.onended=()=>{if(v.src.endsWith('/spot.webm')){v.src='/longer.webm';v.play()}}</script>"
    fun spot() = unpack(SPOT)
    fun longer() = unpack(LONGER)
    private fun unpack(text: String) = GZIPInputStream(Base64.decode(text, Base64.DEFAULT).inputStream()).use { it.readBytes() }
    private const val SPOT = "H4sIAAAAAAAC/5Nyvb94vlNbI6PTdyD+1Mji9LmRw6mppTw1KdepvZHJqbWRSSK4IZ2RAQSYZgj6zi7Z5bu7O3h1i6jnyrTgNY0LITyxkHXZQN4N3909QJ5Q" +
        "yOH04DVNjHIQrkzwbqBkE1PTG4g5DJEMtAIgV23Sur6xmd/Jwbeh1yexLM3MQM/QTM/QwCDcEZXv0tnhsLwArA3k/IProK6zuN7IWHy0I6Lg/85q5azSOY0M" +
        "SlvnNJfmpXQ0MrS1hsWHBVg0NzIqP25ukT2byvCgc0Pjgl2NUbMamUDe/lNcvCD5QEP6iVmui9td/Zz9XVyDXNpRLS4uvpZ8oDsZYUX6iYXIqqcAVScDVRsb" +
        "AlUbKeRkJpUVVIDVdLiEBjmGePr7ubRPNjCwAiFjPQMYYJB33lbqcPd5I8Pia40MDA0fWBnmMmotYIhiYHDnaG3taG3pYGJiKl3F/IOJbZbwg7ZVk2OPWK3y" +
        "LRd4tdL0jvOqJdcL+UBCEgz/fhmf/t/J/VGxTkX/j0f83932686/3vxvHcPiGY2MXxgEmRgYBQQYJBgkIvS/MHA0AO0CyTC/wCXDegeXDPsFXDKcR7DKgNLS" +
        "xN39mxsZtncB0+zHJsb5HxqZAbpq3IXIAgAA"
    private const val LONGER = "H4sIAAAAAAAC/5Nyvb94vlNbI6PTdyD+1Mji9LmRw6mppTw1KdepvZHJqbWRSSK4IZ2RAQT4WgV9Z5fs8t3dHby6RdRzZVrwmsaFEJ5YyLpsIO+G7+4eIE8o" +
        "5HB68JomRjkIVyZ4N1CyiS//DcQchkgGWgGQqzZpXd/YzO/k4NvQ65NYlmZmoGdopmdoYBDuiMp36exweOsD1gZy/sF1UNdZXG9kLD7acdntemTJoaV5cxoZ" +
        "lLbOaS7NS+loZGhrDYsPC7BobmRUftzcIns2leFB54bGBbsao2Y1MoG8/ae4eEHygYb0E7NcF7e7+jn7u7gGubSjWlxcfC35QHcywor0EwuRVU8Bqk4GqjY2" +
        "BKo2UsjJTCorqACr6XAJDXIM8fT3c2mfbGBgZWBoZWCgZwADDPLO20od4543Miy+1sjA0PCBlWEuo9YChigGBneO1taO1pYOJiam0lXMP5jYZgk/aFs1OfaI" +
        "1SrfcoFXK03vOK9acr2QDyQkwfDvl/Hp/53cHxXrVPT/eMT/3W2/7vzrzf/WMSye0cj4hUGQiYFRQIBBgkEiQv8LA0cD0C6QDPMLXDKsd3DJsF/AJcN5BJcM" +
        "9w7sMtMbedcwfGQEyYgkMCQm7L/AoMTEAtbCvwCXYYJTcMkId2CVAYex4vMm0RqgGiAfh+7RYIIEk9aP0WAiIpgcSkaDiYhgCv0wGkxEBFN2zmgwERFMDS9G" +
        "g4mIYJqWMhpMRATT6gejwUREMB2MGQ0mQsHE/rzp2o3RYGIAdRwn7u7f3MiwvQvYQf3YxDj/QyMzAOgdbRu1DgAA"
}

@RunWith(AndroidJUnit4::class)
class GeckoWebVideoDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    private fun <T> main(read: () -> T): T {
        var value: Result<T>? = null
        instrumentation.runOnMainSync { value = runCatching(read) }
        return checkNotNull(value).getOrThrow()
    }

    private fun await(description: String, seconds: Int, test: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + seconds * 1000L
        while (SystemClock.elapsedRealtime() < end) { if (main(test)) return; SystemClock.sleep(100) }
        fail(description)
    }

    private fun page(view: View): GeckoView? = when (view) {
        is GeckoView -> view
        is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { page(view.getChildAt(it)) }
        else -> null
    }

    /** A real touch on the video, which fills the page's width at its top. */
    private fun tapVideo(activity: GeckoChromeTestActivity) {
        val (x, y) = main {
            val view = checkNotNull(page(activity.window.decorView)) { "The page is not on screen" }
            val corner = IntArray(2).also(view::getLocationOnScreen)
            corner[0] + view.width / 2f to corner[1] + view.width * .28f
        }
        val down = SystemClock.uptimeMillis()
        for ((action, time) in listOf(MotionEvent.ACTION_DOWN to down, MotionEvent.ACTION_UP to down + 60)) {
            val event = MotionEvent.obtain(down, time, action, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
            assertTrue(instrumentation.uiAutomation.injectInputEvent(event, true))
            event.recycle()
        }
    }

    @Test(timeout = 180_000) fun aTappedVideoOpensInHiOneAndItsAdStaysOnThePage() {
        val context = instrumentation.targetContext
        context.getSharedPreferences("hibrowser", Context.MODE_PRIVATE).edit().clear().commit()
        context.filesDir.resolve("hibrowser-filters.txt").writeText("/adserver/\n")
        HiBrowserFilterEngine.refreshPlayFilters(context)
        FixtureServer(context).use { server -> ActivityScenario.launch(GeckoChromeTestActivity::class.java).use { scenario ->
            lateinit var activity: GeckoChromeTestActivity
            scenario.onActivity { activity = it }
            await("The browser engine did not start", 40) { activity.owner.started }
            val coordinator = main { checkNotNull(activity.owner.acquire()).coordinator }
            main { coordinator.load(server.root + "/watch") }
            await("The page did not load", 60) { coordinator.activeSnapshot.title == "Website video" && !coordinator.activeSnapshot.loading }

            tapVideo(activity)
            await("The ad did not play on the page", 20) { coordinator.activeSnapshot.videoPlaying }
            assertNull("The ad left the page", activity.playedUrl)
            await("The video did not open in HiOne", 30) { activity.playedUrl != null }
            assertEquals(server.root + "/longer.webm", activity.playedUrl)
            await("The page kept playing the video too", 10) { !coordinator.activeSnapshot.videoPlaying }

            // As if HiOne could not play it: the page carries on.
            main {
                WebVideoHandoff.refused()
                val tab = coordinator.controller.activeSession() as GeckoManagedTab
                assertTrue(GeckoFeatureBridge.mediaCommand(tab.engine.session, "video-return"))
            }
            await("The page did not carry on with the video", 10) { coordinator.activeSnapshot.videoPlaying }
        } }
    }
}

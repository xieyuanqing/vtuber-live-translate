package com.xyq.livetranslate

import android.os.Handler
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SubtitleStabilizerTest {
    @Test
    fun incrementalProtocolPreservesRepeatsAndCommitsUnpunctuatedTail() {
        val renders = mutableListOf<Pair<String, String>>()
        val stabilizer = SubtitleStabilizer(Handler(Looper.getMainLooper()), incremental = true,
            onRender = { confirmed, current -> renders += confirmed to current })
        stabilizer.onFragment("很久")
        stabilizer.onFragment("很久以前。")
        assertEquals("很久很久以前。", renders.last().first)
        stabilizer.onFragment("生日快乐。")
        val sequence = stabilizer.commitSequence
        stabilizer.onFragment("生日快乐。")
        assertEquals(sequence + 1, stabilizer.commitSequence)
        stabilizer.onFragment("没有标点的尾句")
        stabilizer.finishOutput()
        assertEquals("没有标点的尾句", renders.last().first)
        assertEquals("", renders.last().second)
        val finished = stabilizer.commitSequence
        stabilizer.finishOutput()
        assertEquals(finished, stabilizer.commitSequence)
    }

    @Test
    fun keepsEverySentenceFromOneServerFragment() {
        val renders = mutableListOf<Pair<String, String>>()
        val stabilizer = SubtitleStabilizer(
            handler = Handler(Looper.getMainLooper()),
            onRender = { confirmed, current -> renders += confirmed to current },
        )

        stabilizer.onFragment("第一句。第二句！第三句？")

        assertEquals("第一句。第二句！第三句？", renders.last().first)
        assertEquals("", renders.last().second)
    }
}

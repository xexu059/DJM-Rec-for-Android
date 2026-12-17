package com.audiopro.djmrec.editor

import kotlin.test.Test
import kotlin.test.assertEquals

class SetIssueTest {
    @Test
    fun findsClippingAndMidSetDropoutsOnly() {
        // 0-1 s silence (intro, not a dropout), 1-5 s music, 5-6.5 s silence (dropout),
        // 6.5-10 s music, clipping at 2.0-2.3 s, 10-12 s silence at the end (not a dropout).
        val peaks = FloatArray(120) { hop ->
            when (hop) {
                in 0 until 10 -> 0f
                in 50 until 65 -> 0f
                in 100 until 120 -> 0f
                else -> 0.8f
            }
        }
        val clipped = BooleanArray(120) { it in 20..22 }
        val issues = SetIssue.find(peaks, clipped)
        assertEquals(2, issues.size)
        assertEquals(SetIssue(SetIssue.Kind.CLIPPING, 2_000, 2_300), issues[0])
        assertEquals(SetIssue(SetIssue.Kind.DROPOUT, 5_000, 6_500), issues[1])
    }

    @Test
    fun shortSilenceIsNotADropout() {
        val peaks = FloatArray(40) { if (it in 15 until 20) 0f else 0.5f }
        assertEquals(emptyList<SetIssue>(), SetIssue.find(peaks, BooleanArray(40)))
    }
}

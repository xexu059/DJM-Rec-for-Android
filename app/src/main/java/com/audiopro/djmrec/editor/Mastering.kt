package com.audiopro.djmrec.editor

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Mastering profiles. Each sets a tonal target (band levels relative to the mids, on top of a
 * pink-noise balance), how hard the multiband glue works, the stereo width and the loudness.
 * Band order: sub 20-60 Hz, low 60-200, low-mid 200-800, mid 800-3k, high-mid 3k-8k, air 8k+.
 */
enum class MasterPreset(
    val label: String,
    val hint: String,
    val targetLufs: Double,
    val tonalTarget: DoubleArray,
    /** dB above each band's average level where its compressor starts. Lower = more glue. */
    val glueHeadroomDb: Double,
    val ratio: Double,
    val width: Double
) {
    AUTO("Auto", "Analiza tu set y lo equilibra para sonar como un máster electrónico.",
        -10.0, doubleArrayOf(4.0, 3.0, 0.5, 0.0, -1.0, -2.0), 4.0, 2.0, 1.1),
    TECHNO("Techno", "Sub y bombo al frente, medios secos, agudos controlados.",
        -9.0, doubleArrayOf(5.5, 3.5, 0.0, -0.5, -1.0, -1.5), 3.0, 2.5, 1.05),
    HOUSE("House", "Graves redondos y medios cálidos para voces y teclados.",
        -10.0, doubleArrayOf(4.0, 3.5, 1.0, 0.5, -0.5, -1.5), 3.5, 2.0, 1.1),
    WARM("Cálido", "Suave y redondo, agudos recogidos.",
        -11.0, doubleArrayOf(4.0, 4.0, 1.5, 0.0, -2.0, -3.5), 4.0, 1.8, 1.0),
    BRIGHT("Brillante", "Más aire y definición arriba.",
        -10.0, doubleArrayOf(3.5, 2.5, -0.5, 0.0, 0.5, 1.0), 4.0, 2.0, 1.15),
    CLUB("Club fuerte", "Muy fuerte y compacto para pinchar o subir a redes.",
        -8.0, doubleArrayOf(5.0, 3.5, 0.0, 0.0, -0.5, -1.5), 2.0, 3.0, 1.05),
    STREAMING("Streaming", "Volumen de Spotify, YouTube y SoundCloud (-14 LUFS), con dinámica.",
        -14.0, doubleArrayOf(4.0, 3.0, 0.5, 0.0, -1.0, -2.0), 5.0, 1.8, 1.1);

    companion object {
        fun fromName(name: String?): MasterPreset? = entries.firstOrNull { it.name == name }
    }
}

/** User's fine tuning on top of a profile, in dB (each -4..+4). */
data class MasterTweaks(val bassDb: Double = 0.0, val midDb: Double = 0.0, val trebleDb: Double = 0.0)

/** What the analysis measured about a recording's tone and dynamics. */
class SpectralProfile(
    /** Average level (dB) of each of the six analysis bands. */
    val bandDb: DoubleArray,
    /** Average level (dB) of the three compressor bands: low, mid, high. */
    val compressorBandDb: DoubleArray
) {
    /**
     * Band levels relative to the mids after removing the pink-noise slope (equal energy per
     * octave), so a pink-balanced recording reads 0 dB in every band.
     */
    fun relativeToPink(): DoubleArray {
        val pink = DoubleArray(6) { bandDb[it] - 10.0 * log10(Mastering.BAND_OCTAVES[it]) }
        return DoubleArray(6) { pink[it] - pink[3] }
    }
}

/** A complete mastering setup, designed from the analysis by [Mastering.plan]. */
data class MasterPlan(
    val preset: MasterPreset,
    /** EQ gains (dB) for: sub shelf, low, low-mid, mid, high-mid, air shelf. */
    val eqDb: DoubleArray,
    /** Compressor thresholds (dBFS) for low, mid, high. */
    val thresholdsDb: DoubleArray,
    val tweaks: MasterTweaks
)

object Mastering {
    /** Edges of the six analysis bands (Hz). */
    val BAND_EDGES = doubleArrayOf(20.0, 60.0, 200.0, 800.0, 3000.0, 8000.0, 18000.0)
    val BAND_OCTAVES = DoubleArray(6) { ln(BAND_EDGES[it + 1] / BAND_EDGES[it]) / ln(2.0) }
    const val CROSSOVER_LOW = 120.0
    const val CROSSOVER_HIGH = 2500.0
    /** Below this the sides are removed, so the low end stays mono for club systems. */
    const val MONO_BASS_HZ = 120.0
    /** Share of the measured difference that the automatic EQ corrects, and its limit. */
    private const val CORRECTION = 0.6
    private const val MAX_CORRECTION_DB = 3.0

    /** Designs EQ and compressor thresholds from [profile] for [preset]. */
    fun plan(profile: SpectralProfile, preset: MasterPreset, tweaks: MasterTweaks = MasterTweaks()): MasterPlan {
        val measured = profile.relativeToPink()
        val eq = DoubleArray(6) { band ->
            ((preset.tonalTarget[band] - measured[band]) * CORRECTION).coerceIn(-MAX_CORRECTION_DB, MAX_CORRECTION_DB)
        }
        // The mids are the reference: shift so the EQ keeps them where they are.
        val reference = eq[3]
        for (band in eq.indices) eq[band] -= reference
        val thresholds = DoubleArray(3) { profile.compressorBandDb[it] + preset.glueHeadroomDb }
        return MasterPlan(preset, eq, thresholds, tweaks)
    }

    /**
     * How close the set is to a finished master, before and after [plan], from what can be
     * measured: tonal balance against the profile's target, loudness against its target, and
     * peaks under -1 dBFS. Each scores 0-100; the score is their average.
     */
    fun score(profile: SpectralProfile, plan: MasterPlan, measuredLufs: Double?, samplePeakDb: Double): MasterScore {
        val measured = profile.relativeToPink()
        val target = plan.preset.tonalTarget
        // The tweaks' shelves and bell mostly land on these bands.
        val tweak = doubleArrayOf(plan.tweaks.bassDb, plan.tweaks.bassDb * 0.8, plan.tweaks.midDb * 0.4,
            plan.tweaks.midDb, plan.tweaks.trebleDb * 0.5, plan.tweaks.trebleDb)
        val after = DoubleArray(6) { measured[it] + plan.eqDb[it] + tweak[it] }
        val afterRef = after[3]
        fun tonalError(levels: DoubleArray, reference: Double): Double =
            sqrt((0 until 6).sumOf { (levels[it] - reference - target[it]).pow(2) } / 6.0)
        val tonalBefore = tonalScore(tonalError(measured, measured[3]))
        val tonalAfter = tonalScore(tonalError(after, afterRef))
        val loudnessBefore = measuredLufs?.let { (100.0 - 8.0 * abs(it - plan.preset.targetLufs)).coerceIn(0.0, 100.0) } ?: 0.0
        val peakBefore = if (samplePeakDb <= EditMath.CEILING_DB) 100.0
            else (100.0 - 20.0 * (samplePeakDb - EditMath.CEILING_DB)).coerceIn(0.0, 100.0)
        val before = ((tonalBefore + loudnessBefore + peakBefore) / 3.0).toInt()
        // After mastering the loudness lands on the target and the limiter holds -1 dBFS.
        val afterScore = ((tonalAfter + 100.0 + 100.0) / 3.0).toInt()
        return MasterScore(tonalBefore.toInt(), tonalAfter.toInt(), before, afterScore, measuredLufs,
            plan.preset.targetLufs, samplePeakDb)
    }

    private fun tonalScore(errorDb: Double): Double = (100.0 - 15.0 * errorDb).coerceIn(0.0, 100.0)
}

/** Before/after figures shown next to the master; see [Mastering.score]. */
data class MasterScore(
    val tonalBefore: Int,
    val tonalAfter: Int,
    val before: Int,
    val after: Int,
    val lufsBefore: Double?,
    val lufsAfter: Double,
    val peakBeforeDb: Double
) {
    val improvement: Int get() = after - before
}

/** RBJ biquad in transposed direct form II, one instance per channel. */
internal class MasterBiquad private constructor(
    private val b0: Double, private val b1: Double, private val b2: Double,
    private val a1: Double, private val a2: Double
) {
    private var z1 = 0.0
    private var z2 = 0.0

    fun process(x: Double): Double {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }

    companion object {
        private fun make(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) =
            MasterBiquad(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)

        fun lowPass(rate: Int, f: Double, q: Double = 0.7071067811865476): MasterBiquad {
            val w = 2 * PI * f / rate; val c = cos(w); val alpha = sin(w) / (2 * q)
            return make((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + alpha, -2 * c, 1 - alpha)
        }

        fun highPass(rate: Int, f: Double, q: Double = 0.7071067811865476): MasterBiquad {
            val w = 2 * PI * f / rate; val c = cos(w); val alpha = sin(w) / (2 * q)
            return make((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + alpha, -2 * c, 1 - alpha)
        }

        /** Constant 0 dB peak gain band-pass between [low] and [high] Hz. */
        fun bandPass(rate: Int, low: Double, high: Double): MasterBiquad {
            val f = sqrt(low * high)
            val octaves = ln(high / low) / ln(2.0)
            val w = 2 * PI * f / rate; val s = sin(w); val c = cos(w)
            val alpha = s * kotlin.math.sinh(ln(2.0) / 2 * octaves * w / s)
            return make(alpha, 0.0, -alpha, 1 + alpha, -2 * c, 1 - alpha)
        }

        fun peaking(rate: Int, f: Double, q: Double, gainDb: Double): MasterBiquad {
            val a = 10.0.pow(gainDb / 40); val w = 2 * PI * f / rate; val c = cos(w); val alpha = sin(w) / (2 * q)
            return make(1 + alpha * a, -2 * c, 1 - alpha * a, 1 + alpha / a, -2 * c, 1 - alpha / a)
        }

        fun lowShelf(rate: Int, f: Double, gainDb: Double): MasterBiquad {
            val a = 10.0.pow(gainDb / 40); val w = 2 * PI * f / rate; val c = cos(w)
            val alpha = sin(w) / 2 * sqrt(2.0) // shelf slope 1
            val sa = 2 * sqrt(a) * alpha
            return make(
                a * ((a + 1) - (a - 1) * c + sa), 2 * a * ((a - 1) - (a + 1) * c), a * ((a + 1) - (a - 1) * c - sa),
                (a + 1) + (a - 1) * c + sa, -2 * ((a - 1) + (a + 1) * c), (a + 1) + (a - 1) * c - sa
            )
        }

        fun highShelf(rate: Int, f: Double, gainDb: Double): MasterBiquad {
            val a = 10.0.pow(gainDb / 40); val w = 2 * PI * f / rate; val c = cos(w)
            val alpha = sin(w) / 2 * sqrt(2.0)
            val sa = 2 * sqrt(a) * alpha
            return make(
                a * ((a + 1) + (a - 1) * c + sa), -2 * a * ((a - 1) + (a + 1) * c), a * ((a + 1) + (a - 1) * c - sa),
                (a + 1) - (a - 1) * c + sa, 2 * ((a - 1) - (a + 1) * c), (a + 1) - (a - 1) * c - sa
            )
        }
    }
}

/** 4th-order Linkwitz-Riley filter: two cascaded Butterworth sections. */
internal class LinkwitzRiley(rate: Int, f: Double, lowPass: Boolean) {
    private val first = if (lowPass) MasterBiquad.lowPass(rate, f) else MasterBiquad.highPass(rate, f)
    private val second = if (lowPass) MasterBiquad.lowPass(rate, f) else MasterBiquad.highPass(rate, f)
    fun process(x: Double): Double = second.process(first.process(x))
}

/**
 * Measures the tone of a recording during analysis: six band levels and the three compressor
 * band levels, on the mid (L+R)/2 signal. Filters every 4th block to keep analysis fast; the
 * long-term averages are the same.
 */
class SpectralAnalyzer(private val rate: Int) {
    private val bands = Array(6) { MasterBiquad.bandPass(rate, Mastering.BAND_EDGES[it], min(Mastering.BAND_EDGES[it + 1], rate * 0.45)) }
    private val lowSplit = LinkwitzRiley(rate, Mastering.CROSSOVER_LOW, lowPass = true)
    private val restSplit = LinkwitzRiley(rate, Mastering.CROSSOVER_LOW, lowPass = false)
    private val midSplit = LinkwitzRiley(rate, Mastering.CROSSOVER_HIGH, lowPass = true)
    private val highSplit = LinkwitzRiley(rate, Mastering.CROSSOVER_HIGH, lowPass = false)
    private val bandEnergy = DoubleArray(6)
    private val compressorEnergy = DoubleArray(3)
    private var measured = 0L
    private var block = 0L

    /** Feeds interleaved stereo frames. */
    fun process(stereo: DoubleArray, frames: Int) {
        if (block++ % 4 != 0L) return
        for (frame in 0 until frames) {
            val mid = (stereo[frame * 2] + stereo[frame * 2 + 1]) * 0.5
            for (band in 0 until 6) {
                val y = bands[band].process(mid)
                bandEnergy[band] += y * y
            }
            val low = lowSplit.process(mid)
            val rest = restSplit.process(mid)
            val m = midSplit.process(rest)
            val h = highSplit.process(rest)
            compressorEnergy[0] += low * low
            compressorEnergy[1] += m * m
            compressorEnergy[2] += h * h
        }
        measured += frames
    }

    fun result(): SpectralProfile {
        val n = max(1L, measured).toDouble()
        fun db(energy: Double) = 10.0 * log10(max(energy / n, 1e-12))
        return SpectralProfile(
            DoubleArray(6) { db(bandEnergy[it]) },
            DoubleArray(3) { db(compressorEnergy[it]) }
        )
    }
}

/**
 * Feed-forward, stereo-linked compressor with a soft knee. The detector is RMS over ~20 ms, like
 * the band averages its threshold comes from, so it glues the music instead of clipping peaks.
 * Gain reduction is smoothed in dB with separate attack and release.
 */
internal class BandCompressor(rate: Int, private val thresholdDb: Double, private val ratio: Double,
                              attackMs: Double, releaseMs: Double) {
    private val attack = exp(-1.0 / (rate * attackMs / 1000.0))
    private val release = exp(-1.0 / (rate * releaseMs / 1000.0))
    private val rmsCoefficient = exp(-1.0 / (rate * 0.020))
    private var meanSquare = 0.0
    private var reductionDb = 0.0

    /** Gain (linear) for a frame whose louder channel is [peak]. */
    fun gainFor(peak: Double): Double {
        meanSquare = meanSquare * rmsCoefficient + peak * peak * (1 - rmsCoefficient)
        val levelDb = 10.0 * log10(max(meanSquare, 1e-18))
        val over = levelDb - thresholdDb
        val targetReduction = when {
            over <= -KNEE / 2 -> 0.0
            over >= KNEE / 2 -> over * (1 - 1 / ratio)
            else -> (1 - 1 / ratio) * (over + KNEE / 2).pow(2) / (2 * KNEE)
        }
        val coefficient = if (targetReduction > reductionDb) attack else release
        reductionDb = targetReduction + (reductionDb - targetReduction) * coefficient
        return 10.0.pow(-reductionDb / 20.0)
    }

    private companion object {
        const val KNEE = 6.0
    }
}

/**
 * The mastering chain, in studio order: corrective + profile EQ, the user's tweaks, a three-band
 * compressor (Linkwitz-Riley crossovers at 120 Hz and 2.5 kHz, phase-aligned so the bands add
 * back flat), mono bass below 120 Hz and stereo width. Loudness and the final limiter follow
 * in [EditProcessor]. Processes interleaved stereo in place.
 */
class MasteringChain(rate: Int, plan: MasterPlan) {
    private val eq = Array(2) {
        listOf(
            MasterBiquad.lowShelf(rate, 60.0, plan.eqDb[0]),
            MasterBiquad.peaking(rate, 120.0, 0.9, plan.eqDb[1]),
            MasterBiquad.peaking(rate, 400.0, 0.8, plan.eqDb[2]),
            MasterBiquad.peaking(rate, 1600.0, 0.8, plan.eqDb[3]),
            MasterBiquad.peaking(rate, 5000.0, 0.9, plan.eqDb[4]),
            MasterBiquad.highShelf(rate, 10000.0, plan.eqDb[5]),
            MasterBiquad.lowShelf(rate, 100.0, plan.tweaks.bassDb),
            MasterBiquad.peaking(rate, 1000.0, 0.7, plan.tweaks.midDb),
            MasterBiquad.highShelf(rate, 8000.0, plan.tweaks.trebleDb)
        )
    }
    private val lowLp = Array(2) { LinkwitzRiley(rate, Mastering.CROSSOVER_LOW, true) }
    private val lowHp = Array(2) { LinkwitzRiley(rate, Mastering.CROSSOVER_LOW, false) }
    private val highLp = Array(2) { LinkwitzRiley(rate, Mastering.CROSSOVER_HIGH, true) }
    private val highHp = Array(2) { LinkwitzRiley(rate, Mastering.CROSSOVER_HIGH, false) }
    // Low band passes the 2.5 kHz crossover's all-pass too, so all three bands stay in phase.
    private val alignLp = Array(2) { LinkwitzRiley(rate, Mastering.CROSSOVER_HIGH, true) }
    private val alignHp = Array(2) { LinkwitzRiley(rate, Mastering.CROSSOVER_HIGH, false) }
    private val compressors = arrayOf(
        BandCompressor(rate, plan.thresholdsDb[0], plan.preset.ratio, 30.0, 200.0),
        BandCompressor(rate, plan.thresholdsDb[1], plan.preset.ratio, 15.0, 150.0),
        BandCompressor(rate, plan.thresholdsDb[2], plan.preset.ratio, 8.0, 100.0)
    )
    private val sideHp = LinkwitzRiley(rate, Mastering.MONO_BASS_HZ, false)
    private val width = plan.preset.width
    private val low = DoubleArray(2)
    private val mid = DoubleArray(2)
    private val high = DoubleArray(2)

    fun process(stereo: DoubleArray, frames: Int) {
        for (frame in 0 until frames) {
            val base = frame * 2
            var lowPeak = 0.0
            var midPeak = 0.0
            var highPeak = 0.0
            for (channel in 0 until 2) {
                var x = stereo[base + channel]
                for (filter in eq[channel]) x = filter.process(x)
                val l = lowLp[channel].process(x)
                val rest = lowHp[channel].process(x)
                low[channel] = alignLp[channel].process(l) + alignHp[channel].process(l)
                mid[channel] = highLp[channel].process(rest)
                high[channel] = highHp[channel].process(rest)
                lowPeak = max(lowPeak, abs(low[channel]))
                midPeak = max(midPeak, abs(mid[channel]))
                highPeak = max(highPeak, abs(high[channel]))
            }
            val gLow = compressors[0].gainFor(lowPeak)
            val gMid = compressors[1].gainFor(midPeak)
            val gHigh = compressors[2].gainFor(highPeak)
            val left = low[0] * gLow + mid[0] * gMid + high[0] * gHigh
            val right = low[1] * gLow + mid[1] * gMid + high[1] * gHigh
            val m = (left + right) * 0.5
            val s = sideHp.process((left - right) * 0.5) * width
            stereo[base] = m + s
            stereo[base + 1] = m - s
        }
    }
}

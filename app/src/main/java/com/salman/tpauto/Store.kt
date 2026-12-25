package com.salman.tpauto

import android.content.Context

object Store {
    private const val PREF = "tpauto"
    // seq: winners, e.g. "ABCAB"; pots: "1317,1708,3088;...;" parallel to seq
    fun seq(ctx: Context): String =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("seq", "") ?: ""

    fun pots(ctx: Context): MutableList<IntArray?> {
        val raw = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("pots", "") ?: ""
        if (raw.isEmpty()) return mutableListOf()
        return raw.split(";").map { part ->
            val nums = part.split(",").mapNotNull { it.toIntOrNull() }
            if (nums.size == 3) intArrayOf(nums[0], nums[1], nums[2]) else null
        }.toMutableList()
    }

    fun addRound(ctx: Context, winner: Char, pot: IntArray?) {
        val s = seq(ctx) + winner
        val p = pots(ctx)
        while (p.size < s.length - 1) p.add(null)
        p.add(pot)
        save(ctx, s, p)
    }

    fun clear(ctx: Context) = save(ctx, "", mutableListOf())

    /** Record screen se parhi hui sequence (purana pehle) ko maujooda data se joro,
     *  overlap wala hissa duplicate nahi hoga. Kitne naye rounds jude, wo wapas karo. */
    fun mergeSequence(ctx: Context, record: String): Int {
        if (record.isEmpty()) return 0
        val s = seq(ctx)
        var overlap = 0
        val maxK = minOf(s.length, record.length)
        for (k in maxK downTo 1) {
            if (s.takeLast(k) == record.take(k)) { overlap = k; break }
        }
        val fresh = record.drop(overlap)
        if (fresh.isEmpty()) return 0
        val p = pots(ctx)
        var ns = s
        for (ch in fresh) {
            ns += ch
            while (p.size < ns.length) p.add(null)
        }
        save(ctx, ns, p)
        return fresh.length
    }

    private fun save(ctx: Context, s: String, p: List<IntArray?>) {
        val potStr = p.joinToString(";") { it?.joinToString(",") ?: "" }
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString("seq", s).putString("pots", potStr).apply()
    }
}

object Predictor {
    private val ABC = charArrayOf('A', 'B', 'C')

    private fun smooth(c: IntArray, alpha: Double = 1.0): DoubleArray {
        val t = c.sum() + alpha * 3
        return DoubleArray(3) { (c[it] + alpha) / t }
    }

    private fun freq(s: String): DoubleArray {
        val c = IntArray(3)
        s.forEach { c[ABC.indexOf(it)]++ }
        return smooth(c)
    }

    private fun markov(s: String, order: Int): DoubleArray {
        if (s.length <= order) return freq(s)
        val ctx = s.takeLast(order)
        val c = IntArray(3)
        for (i in order until s.length) {
            if (s.substring(i - order, i) == ctx) c[ABC.indexOf(s[i])]++
        }
        return if (c.sum() == 0) markov(s, order - 1) else smooth(c, 0.5)
    }

    private fun recent(s: String, n: Int): DoubleArray {
        val c = IntArray(3)
        s.takeLast(n).forEach { c[ABC.indexOf(it)]++ }
        return smooth(c, 0.5)
    }

    private fun potMethod(pot: IntArray?, low: Boolean): DoubleArray {
        if (pot == null) return doubleArrayOf(1.0 / 3, 1.0 / 3, 1.0 / 3)
        val total = pot.sum().toDouble()
        if (total <= 0) return doubleArrayOf(1.0 / 3, 1.0 / 3, 1.0 / 3)
        val out = DoubleArray(3)
        for (i in 0..2) {
            val share = pot[i] / total
            out[i] = (if (low) (1 - share) * (1 - share) else share * share) + 0.05
        }
        val t = out.sum()
        for (i in 0..2) out[i] /= t
        return out
    }

    /** Returns calibrated probabilities for A, B, C. */
    fun predict(seq: String, currentPot: IntArray?): DoubleArray {
        val methods = listOf(
            freq(seq) to 1.0,
            markov(seq, 1) to 1.0,
            markov(seq, 2) to 1.0,
            markov(seq, 3) to 0.8,
            recent(seq, 10) to 0.8,
            recent(seq, 20) to 0.8,
            potMethod(currentPot, true) to if (currentPot != null) 1.2 else 0.0,
            potMethod(currentPot, false) to if (currentPot != null) 0.6 else 0.0
        )
        val out = DoubleArray(3)
        var wsum = 0.0
        for ((p, w) in methods) {
            wsum += w
            for (i in 0..2) out[i] += w * p[i]
        }
        for (i in 0..2) out[i] /= wsum
        // calibration: kam data par andaza 33.3% ke qareeb
        var shrink = seq.length.toDouble() / (seq.length + 50)
        if (currentPot != null && shrink < 0.4) shrink = 0.4
        for (i in 0..2) out[i] = 1.0 / 3 + (out[i] - 1.0 / 3) * shrink
        return out
    }

    fun signal(seq: String, pred: DoubleArray): String {
        val sorted = pred.sortedDescending()
        val margin = (sorted[0] - sorted[1]) * 100
        return when {
            seq.length < 50 -> "KAMZOR (data kam hai)"
            margin < 3 || sorted[0] * 100 < 36 -> "KAMZOR"
            margin < 8 -> "DARMIYANA"
            else -> "MAZBOOT"
        }
    }
}
